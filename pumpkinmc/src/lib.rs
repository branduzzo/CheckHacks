use std::{
    collections::{BTreeMap, HashMap},
    path::PathBuf,
    sync::{LazyLock, Mutex, OnceLock},
};

use pumpkin_plugin_api::{
    Context, Plugin, PluginMetadata, Server,
    command::{Arg, ArgumentType, Command, CommandError, CommandNode, CommandSender, ConsumedArgs, StringType},
    commands::CommandHandler,
    events::{EventHandler, EventPriority, EventRef, PacketReceivedEvent, PlayerJoinEvent},
    events_wit::ServerboundPacket as ObservedPacket,
    host::{common::{BlockPos, NamedColor, RgbColor}, player::Player, world::resolve_block_state},
    logging::{LogLevel, log},
    java_packets::{CBlockEntityData, CBlockUpdate, CCloseContainer, COpenSignEditor, ClientboundPacket, ServerboundPacket},
    permission::{Permission, PermissionDefault, PermissionLevel},
    permissions::{FS_READ_DATA, FS_WRITE_DATA},
    register_plugin,
    scheduler::schedule_delayed_task,
    text::TextComponent,
};
use serde_yaml::Value;

const PERMISSION: &str = "checkhacks:check";
const BYPASS: &str = "checkhacks:bypass";
const FORWARD: &str = "key.forward";
const DEFAULT_HACKS: &str = include_str!("../../bukkit/src/main/resources/checkhacks.yml");
const DEFAULT_LANGUAGES: &str = include_str!("../../bukkit/src/main/resources/checklang.yml");

static FOLDER: OnceLock<PathBuf> = OnceLock::new();
static SCANS: LazyLock<Mutex<HashMap<String, Scan>>> = LazyLock::new(|| Mutex::new(HashMap::new()));
static CONFIG: LazyLock<Mutex<Option<Settings>>> = LazyLock::new(|| Mutex::new(None));
static ALERTS: LazyLock<Mutex<HashMap<String, Mode>>> = LazyLock::new(|| Mutex::new(HashMap::new()));
static SERIAL: Mutex<u32> = Mutex::new(0);

#[derive(Clone, Copy, PartialEq, Eq)]
enum Mode { All, OnlyDetected, Off }

#[derive(Clone)]
struct Settings {
    hacks: Value,
    languages: Value,
}

impl Settings {
    fn load() -> Result<Self, String> {
        fn file(name: &str, default: &str) -> Result<Value, String> {
            let path = FOLDER.get().ok_or("CheckHacks has no data directory")?.join(name);
            if !path.exists() {
                std::fs::write(&path, default).map_err(|error| error.to_string())?;
            }
            serde_yaml::from_str(&std::fs::read_to_string(path).map_err(|error| error.to_string())?)
                .map_err(|error| error.to_string())
        }
        Ok(Self {
            hacks: file("checkhacks.yml", DEFAULT_HACKS)?,
            languages: file("checklang.yml", DEFAULT_LANGUAGES)?,
        })
    }

    fn current() -> Result<Self, String> {
        CONFIG.lock().unwrap().clone().ok_or_else(|| "CheckHacks configuration is unavailable".into())
    }

    fn checks(&self, auto: bool) -> Vec<Hack> {
        let ids = if auto { &self.hacks["auto-check-on-join"]["hacks"] } else { &self.hacks["default-check-hacks"] };
        ids.as_sequence().into_iter().flatten().filter_map(|id| {
            let id = id.as_str()?;
            let entry = &self.hacks["hacks"][id];
            Some(Hack {
                id: id.to_owned(),
                name: entry["display-name"].as_str().unwrap_or(id).to_owned(),
                key: entry["key"].as_str()?.to_owned(),
                fallback: format!("⟦NO_{}⟧", id.to_ascii_uppercase().replace('-', "_")),
                mode: entry["mode"].as_str().unwrap_or("TRANSLATE").to_owned(),
            })
        }).collect()
    }
}

struct Hack {
    id: String,
    name: String,
    key: String,
    fallback: String,
    mode: String,
}

struct Scan {
    serial: u32,
    player: String,
    checker: Option<String>,
    position: (i32, i32, i32),
    old_state: i32,
    hacks: Vec<Hack>,
    results: BTreeMap<String, &'static str>,
    index: usize,
    language: bool,
    confirm: bool,
    settings: Settings,
}

fn message(value: &str) -> TextComponent {
    colored_message(value, NamedColor::Gray)
}

fn colored_message(value: &str, color: NamedColor) -> TextComponent {
    let prefix = TextComponent::text("[CheckHacks]").gradient(&[
        RgbColor { r: 255, g: 186, b: 0 },
        RgbColor { r: 3, g: 231, b: 0 },
    ]);
    let body = TextComponent::text(&format!(" {value}")).color_named(color);
    TextComponent::text("").add_child(prefix).add_child(body)
}

async fn publish(server: &Server, checker: Option<&str>, text: &str, color: NamedColor, flagged: bool) {
    log(LogLevel::Info, &format!("[CheckHacks] {text}"));
    for player in server.get_all_players() {
        let name = player.get_name();
        let mode = ALERTS.lock().unwrap().get(&name).copied().unwrap_or(Mode::All);
        if checker == Some(name.as_str()) || (mode == Mode::All || mode == Mode::OnlyDetected && flagged)
            && player.has_permission(PERMISSION.to_string()).await {
            player.send_system_message(colored_message(text, color), false);
        }
    }
}

fn sequence() -> u32 {
    let mut counter = SERIAL.lock().unwrap();
    *counter = counter.wrapping_add(1);
    *counter
}

async fn start(player: Player, checker: Option<String>, language: bool, auto: bool) -> Result<(), String> {
    if player.as_java().is_none() {
        return Err("The check requires a Java player.".into());
    }
    let settings = Settings::current()?;
    let hacks = if language { vec![] } else { settings.checks(auto) };
    if !language && hacks.is_empty() { return Err("No checks configured.".into()); }
    let name = player.get_name();
    let mut scan = Scan {
        serial: sequence(), player: name.clone(), checker, position: (0, 0, 0), old_state: 0,
        hacks, results: BTreeMap::new(), index: 0, language, confirm: false, settings,
    };
    prepare(&player, &mut scan);
    let packets = packets(&scan)?;
    let serial = scan.serial;
    {
        let mut active = SCANS.lock().unwrap();
        if active.contains_key(&name) { return Err(format!("{name} is already being checked.")); }
        active.insert(name.clone(), scan);
    }
    send(&player, packets).await;
    timeout(name, serial);
    Ok(())
}

fn prepare(player: &Player, scan: &mut Scan) {
    let (x, y, z) = player.get_position();
    scan.position = ((x.floor() as i32 & !1) | (scan.serial as i32 & 1), y.floor() as i32 + 8, z.floor() as i32);
    let (x, y, z) = scan.position;
    scan.old_state = i32::from(player.get_world().get_block_state_id(BlockPos { x, y, z }));
}

fn packets(scan: &Scan) -> Result<Vec<ClientboundPacket>, String> {
    let position = scan.position;
    let state = resolve_block_state("minecraft:oak_sign", &[]).ok_or("The server could not resolve the sign block.")?;
    let mut lines = if scan.language {
        vec![vec![("translate", FORWARD), ("fallback", "⟦LANG_UNKNOWN⟧")]]
    } else {
        scan.hacks.iter().skip(scan.index).take(3).map(|h| {
            if h.mode == "KEYBIND" { vec![("keybind", h.key.as_str())] }
            else { vec![("translate", h.key.as_str()), ("fallback", h.fallback.as_str())] }
        }).collect::<Vec<_>>()
    };
    while lines.len() < 3 { lines.push(vec![("text", "")]); }
    lines.push(vec![("keybind", FORWARD)]);
    let sign_type = 7;
    Ok(vec![
        ClientboundPacket::CBlockUpdate(CBlockUpdate { location: position, state_id: i32::from(state) }),
        ClientboundPacket::CBlockEntityData(CBlockEntityData { location: position, r_type: sign_type, nbt_data: sign_nbt(&lines) }),
        ClientboundPacket::COpenSignEditor(COpenSignEditor { location: position, is_front_text: true }),
        ClientboundPacket::CCloseContainer(CCloseContainer { sync_id: 0 }),
    ])
}

fn sign_nbt(lines: &[Vec<(&str, &str)>]) -> Vec<u8> {
    fn write_utf(bytes: &mut Vec<u8>, value: &str) {
        bytes.extend_from_slice(&(value.len() as u16).to_be_bytes());
        bytes.extend_from_slice(value.as_bytes());
    }
    fn side(bytes: &mut Vec<u8>, key: &str, lines: &[Vec<(&str, &str)>]) {
        bytes.push(10);
        write_utf(bytes, key);
        bytes.push(9);
        write_utf(bytes, "messages");
        bytes.push(10);
        bytes.extend_from_slice(&4u32.to_be_bytes());
        for index in 0..4 {
            if let Some(fields) = lines.get(index) {
                for (field, value) in fields {
                    bytes.push(8);
                    write_utf(bytes, field);
                    write_utf(bytes, value);
                }
            } else {
                bytes.push(8);
                write_utf(bytes, "text");
                write_utf(bytes, "");
            }
            bytes.push(0);
        }
        bytes.push(8);
        write_utf(bytes, "color");
        write_utf(bytes, "black");
        bytes.push(0);
    }
    let mut bytes = vec![10];
    side(&mut bytes, "front_text", lines);
    side(&mut bytes, "back_text", &[]);
    bytes.push(0);
    bytes
}

async fn send(player: &Player, packets: Vec<ClientboundPacket>) {
    if let Some(java) = player.as_java() {
        for packet in packets { java.send_packet(packet).await; }
    }
}

async fn restore(player: &Player, scan: &Scan) {
    send(player, vec![ClientboundPacket::CBlockUpdate(CBlockUpdate {
        location: scan.position,
        state_id: scan.old_state,
    })]).await;
}

fn timeout(name: String, serial: u32) {
    schedule_delayed_task(200, move |server| async move {
        let timed_out = {
            let mut active = SCANS.lock().unwrap();
            if active.get(&name).is_some_and(|scan| scan.serial == serial) { active.remove(&name) }
            else { None }
        };
        if let Some(scan) = timed_out {
            if let Some(player) = server.get_player_by_name(&name) { restore(&player, &scan).await; }
            publish(&server, scan.checker.as_deref(), &format!("{name}: INCONCLUSIVE (sign response timed out)"), NamedColor::Yellow, false).await;
        }
    });
}

fn result(hack: &Hack, response: &str, protected: bool) -> &'static str {
    let line = response.trim();
    let matches_key = line.eq_ignore_ascii_case(&hack.key);
    let fallback = line.to_uppercase().starts_with(&hack.fallback);
    if line.is_empty() || line.get(..hack.key.len()).is_some_and(|head| head.eq_ignore_ascii_case(&hack.key))
        && line.get(hack.key.len()..).is_some_and(|tail| tail.chars().count() == 1 && tail.chars().all(char::is_alphabetic)) {
        return "NOT_DETECTED";
    }
    match (hack.mode.as_str(), matches_key, fallback) {
        ("METEOR" | "TRANSLATE", false, true) | ("KEYBIND", true, _) if !protected || fallback => "NOT_DETECTED",
        ("KEYBIND" | "TRANSLATE", true, _) => "PROTECTED",
        _ => "DETECTED",
    }
}

async fn execute_result(server: &Server, scan: &Scan, command: &str, hacks: &str) {
    if command.trim().is_empty() { return; }
    server.execute_command(command.replace("%player%", &scan.player).replace("{player}", &scan.player)
        .replace("%hack%", hacks).replace("{hack}", hacks).replace("&hack&", hacks),
        pumpkin_plugin_api::host::server::CommandSender::Console).await;
}

struct Observe;

impl EventHandler<PacketReceivedEvent> for Observe {
    async fn handle(&self, server: Server, event: EventRef<'_, PacketReceivedEvent>) {
        let Ok(mut data) = event.get() else { return };
        let ObservedPacket::Java(ServerboundPacket::SUpdateSign(packet)) = &data.packet else { return };
        if !packet.is_front_text { return; }
        let name = data.player.get_name();
        let mut scan = {
            let mut active = SCANS.lock().unwrap();
            if !active.get(&name).is_some_and(|s| s.position == packet.location) { return; }
            active.remove(&name).unwrap()
        };
        let lines = [packet.line_1.clone(), packet.line_2.clone(), packet.line_3.clone(), packet.line_4.clone()];
        data.cancelled = true;
        if event.set(data).is_err() { return; }
        let Some(player) = server.get_player_by_name(&name) else { return };
        restore(&player, &scan).await;
        if scan.language {
            let lang = scan.settings.languages["languages"].as_mapping().and_then(|set| {
                set.iter().find(|(_, value)| value.as_str().is_some_and(|value| value.eq_ignore_ascii_case(&lines[0])))
                    .and_then(|(code, _)| code.as_str())
            }).unwrap_or("Unknown");
            publish(&server, scan.checker.as_deref(), &format!("Language of {name}: {lang}"), NamedColor::Aqua, false).await;
            return;
        }
        for (hack, line) in scan.hacks.iter().skip(scan.index).take(3).zip(&lines) {
            scan.results.insert(hack.id.clone(), result(hack, line, lines[3] == FORWARD));
        }
        scan.index += 3;
        if scan.index >= scan.hacks.len() {
            let flagged = scan.results.values().any(|r| *r != "NOT_DETECTED");
            let stage = if scan.confirm { "DoubleCheck" } else { "Check" };
            publish(&server, scan.checker.as_deref(), &format!("{stage} complete for {name}."), NamedColor::Gray, flagged || scan.confirm).await;
            for hack in &scan.hacks {
                let value = scan.results[&hack.id];
                let color = match value {
                    "DETECTED" => NamedColor::Red,
                    "PROTECTED" => NamedColor::Yellow,
                    _ => NamedColor::Green,
                };
                publish(&server, scan.checker.as_deref(), &format!("{}: {value}", hack.name), color, scan.confirm || value != "NOT_DETECTED").await;
            }
            if flagged && !scan.confirm && scan.settings.hacks["doublecheck"].as_bool().unwrap_or(true) {
                scan.hacks.retain(|hack| scan.results.get(&hack.id).is_some_and(|r| *r != "NOT_DETECTED"));
                scan.results.clear();
                scan.index = 0;
                scan.confirm = true;
            } else {
                if !player.has_permission(BYPASS.to_string()).await && (flagged || !scan.confirm) {
                    let action = if scan.results.values().any(|value| *value == "DETECTED") { "command-if-positive" }
                        else if flagged { "command-if-protected" } else { "command-if-clean" };
                    let config = &scan.settings.hacks[action];
                    if config["enabled"].as_bool() == Some(true)
                        && let Some(command) = config["command"].as_str() {
                        let flagged_hacks = scan.hacks.iter().filter(|hack| scan.results[&hack.id] != "NOT_DETECTED")
                            .map(|hack| hack.name.as_str()).collect::<Vec<_>>().join(", ");
                        execute_result(&server, &scan, command, &flagged_hacks).await;
                    }
                    if let Some(rules) = scan.settings.hacks["command-rules"].as_mapping() {
                        for rule in rules.values() {
                            if let (Some(id), Some(result), Some(command)) =
                                (rule["mod"].as_str(), rule["result"].as_str(), rule["command"].as_str())
                                && let Some(hack) = scan.hacks.iter().find(|hack| hack.id == id)
                                && (result.eq_ignore_ascii_case("ANY") || result.eq_ignore_ascii_case(scan.results[id])) {
                                execute_result(&server, &scan, command, &hack.name).await;
                            }
                        }
                    }
                }
                return;
            }
        }
        scan.serial = sequence();
        prepare(&player, &mut scan);
        let Ok(packets) = packets(&scan) else { return };
        let serial = scan.serial;
        SCANS.lock().unwrap().insert(name.clone(), scan);
        send(&player, packets).await;
        timeout(name, serial);
    }
}

struct Join;
impl EventHandler<PlayerJoinEvent> for Join {
    async fn handle(&self, _server: Server, event: EventRef<'_, PlayerJoinEvent>) {
        let Ok(data) = event.get() else { return };
        let name = data.player.get_name();
        schedule_delayed_task(60, move |server| async move {
            let Ok(settings) = Settings::current() else { return };
            let Some(player) = server.get_player_by_name(&name) else { return };
            if player.has_permission(BYPASS.to_string()).await { return; }
            if settings.hacks["auto-check-on-join"]["enabled"].as_bool() == Some(true) {
                let _ = start(player, None, false, true).await;
            } else if settings.languages["auto-check-on-join"]["enabled"].as_bool() == Some(true) {
                let _ = start(player, None, true, true).await;
            }
        });
    }
}

struct Check(bool);
impl CommandHandler for Check {
    async fn handle(&self, sender: CommandSender, server: Server, args: ConsumedArgs) -> Result<i32, CommandError> {
        let Arg::Simple(name) = args.get_value("player".into()) else {
            return Err(CommandError::CommandFailed(message("Specify an online player.")));
        };
        let target = server.get_player_by_name(&name)
            .ok_or_else(|| CommandError::CommandFailed(message("That player is offline.")))?;
        start(target, Some(sender.get_name()), self.0, false).await
            .map_err(|error| CommandError::CommandFailed(message(&error)))?;
        sender.send_message(message(&format!("Checking {name}…")));
        Ok(1)
    }
}

struct Reload;
impl CommandHandler for Reload {
    async fn handle(&self, sender: CommandSender, _server: Server, _args: ConsumedArgs) -> Result<i32, CommandError> {
        let settings = Settings::load().map_err(|error| CommandError::CommandFailed(message(&error)))?;
        *CONFIG.lock().unwrap() = Some(settings);
        sender.send_message(colored_message("Configuration reloaded.", NamedColor::Green));
        Ok(1)
    }
}

struct Alerts;
impl CommandHandler for Alerts {
    async fn handle(&self, sender: CommandSender, _server: Server, args: ConsumedArgs) -> Result<i32, CommandError> {
        let Arg::Simple(mode) = args.get_value("mode".into()) else { return Ok(0) };
        let value = match mode.as_str() {
            "all" => Mode::All,
            "only-detected" => Mode::OnlyDetected,
            "off" => Mode::Off,
            _ => return Err(CommandError::CommandFailed(message("Use all, only-detected or off."))),
        };
        ALERTS.lock().unwrap().insert(sender.get_name(), value);
        sender.send_message(message(&format!("Alerts: {mode}")));
        Ok(1)
    }
}

struct CheckHacks;

impl Plugin for CheckHacks {
    fn new() -> Self { Self }

    fn metadata(&self) -> PluginMetadata {
        PluginMetadata {
            name: "checkhacks".into(), version: env!("CARGO_PKG_VERSION").into(),
            authors: vec!["branduzzo".into()], description: "Server-side client checks for PumpkinMC.".into(),
            dependencies: vec![], permissions: vec![FS_READ_DATA.into(), FS_WRITE_DATA.into()],
        }
    }

    async fn on_load(&self, context: Context) -> Result<(), String> {
        let path = PathBuf::from(context.get_data_folder());
        let _ = FOLDER.set(path);
        *CONFIG.lock().unwrap() = Some(Settings::load()?);
        for (node, default) in [(PERMISSION, PermissionDefault::Op(PermissionLevel::Two)), (BYPASS, PermissionDefault::Deny)] {
            context.register_permission(&Permission {
                node: node.into(), default, description: "CheckHacks permission".into(), children: vec![],
            })?;
        }
        context.register_event_handler(Observe, EventPriority::Normal, true);
        context.register_event_handler(Join, EventPriority::Normal, false);
        for (label, language) in [("checkhacks", false), ("checklang", true)] {
            let command = Command::new(&[label.into()], "Check an online Java player.")
                .then(CommandNode::argument("player", &ArgumentType::String(StringType::SingleWord)).execute(Check(language)));
            context.register_command(command, PERMISSION.into()).await;
        }
        context.register_command(Command::new(&["chreload".into()], "Reload CheckHacks.").execute(Reload), PERMISSION.into()).await;
        let alerts = Command::new(&["chalerts".into()], "Set the alert mode.")
            .then(CommandNode::argument("mode", &ArgumentType::String(StringType::SingleWord)).execute(Alerts));
        context.register_command(alerts, PERMISSION.into()).await;
        Ok(())
    }
}

register_plugin!(CheckHacks);
