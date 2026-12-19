package me.branduzzo.checkhacks.minecraft;

import me.branduzzo.checkHacks.managers.DatabaseManager;
import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.arguments.StringArgumentType;
import me.branduzzo.checkHacks.DetectionMode;
import me.branduzzo.checkHacks.HackResult;
import me.branduzzo.checkHacks.ProbeEvaluator;
import me.branduzzo.checkHacks.utils.LobFileUpload;
import me.branduzzo.checkHacks.utils.WebhookUtil;
import me.branduzzo.checkhacks.update.GitHubUpdates;
import net.minecraft.ChatFormatting;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.common.ClientboundResourcePackPopPacket;
import net.minecraft.network.protocol.common.ClientboundResourcePackPushPacket;
import net.minecraft.network.protocol.common.ServerboundResourcePackPacket;
import net.minecraft.network.protocol.game.ServerboundSignUpdatePacket;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.permissions.Permissions;
import net.minecraft.server.permissions.PermissionCheck;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Properties;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.jar.JarFile;

public final class NativeCheckHacks {
    private static final Logger LOGGER = LoggerFactory.getLogger("CheckHacks");
    private static final String KEY = "key.forward";
    private static final Map<String, Integer> CHAT_COLORS = Map.ofEntries(
            Map.entry("black", 0x000000), Map.entry("dark_blue", 0x0000AA), Map.entry("dark_green", 0x00AA00),
            Map.entry("dark_aqua", 0x00AAAA), Map.entry("dark_red", 0xAA0000), Map.entry("dark_purple", 0xAA00AA),
            Map.entry("gold", 0xFFAA00), Map.entry("gray", 0xAAAAAA), Map.entry("dark_gray", 0x555555),
            Map.entry("blue", 0x5555FF), Map.entry("green", 0x55FF55), Map.entry("aqua", 0x55FFFF),
            Map.entry("red", 0xFF5555), Map.entry("light_purple", 0xFF55FF), Map.entry("yellow", 0xFFFF55),
            Map.entry("white", 0xFFFFFF));
    private static final Pattern STYLE_TAG = Pattern.compile("<([^>]+)>");
    private static final String LANG_FALLBACK = "⟦LANG_UNKNOWN⟧";
    private static final Path DIRECTORY = Path.of("config", "checkhacks");
    private static volatile NativeCheckHacks active;
    private static boolean failedToStart;

    private final MinecraftServer server;
    private final Properties identity;
    private final DatabaseManager database;
    private final ExecutorService history = Executors.newSingleThreadExecutor();
    private NativeEditor editor;
    private final Map<UUID, Scan> scans = new ConcurrentHashMap<>();
    private final Map<UUID, UUID> pendingPackRemoval = new HashMap<>();
    private final Map<UUID, Long> joins = new HashMap<>();
    private final Set<UUID> connected = new HashSet<>();
    private final Set<UUID> firstHack = new HashSet<>();
    private final Set<UUID> firstLang = new HashSet<>();
    private final Map<UUID, String> alerts = new HashMap<>();
    private NativeConfig config, hacks, languages, bypass, messages;
    private Map<String, Hack> definitions = Map.of();
    private Set<String> exempt = Set.of();
    private volatile ProbePack pack;
    private CompletableFuture<String> packUrl;
    private volatile GitHubUpdates.Asset available;
    private volatile boolean staging;
    private Path installedJar;
    private long tick;
    private int serial;

    private NativeCheckHacks(MinecraftServer server) throws IOException {
        this.server = server;
        identity = new Properties();
        try (var input = getClass().getResourceAsStream("/checkhacks-platform.properties")) {
            identity.load(input);
        }
        reload();
        installedJar = findInstalledMod();
        database = new DatabaseManager(DIRECTORY.toFile(), java.util.logging.Logger.getLogger("CheckHacks"));
        if (config.enabled("web-editor.enabled")) {
            try {
                editor = new NativeEditor(this, database,
                        config.text("web-editor.host", "localhost"), config.number("web-editor.port", 8080));
            } catch (IOException error) {
                LOGGER.warn("Could not start the CheckHacks web editor", error);
            }
        }
        CompletableFuture.runAsync(() -> {
            try {
                available = GitHubUpdates.check(GitHubUpdates.Platform.valueOf(identity.getProperty("platform")),
                        identity.getProperty("version"), identity.getProperty("minecraft")).orElse(null);
                if (available != null) LOGGER.info("Update available: {}", available.version());
            } catch (IOException error) {
                LOGGER.info("Update check skipped: {}", error.getMessage());
            } catch (InterruptedException error) {
                Thread.currentThread().interrupt();
            }
        });
    }

    void reload() throws IOException {
        NativeConfig nextConfig = NativeConfig.load(DIRECTORY, "config.yml");
        NativeConfig nextHacks = NativeConfig.load(DIRECTORY, "checkhacks.yml");
        NativeConfig nextLanguages = NativeConfig.load(DIRECTORY, "checklang.yml");
        NativeConfig nextBypass = NativeConfig.load(DIRECTORY, "checkbypass.yml");
        String locale = nextConfig.text("language", "en").toLowerCase(Locale.ROOT);
        String bundle = "/messages/" + locale + ".yml";
        if (!locale.matches("[a-z]+") || NativeCheckHacks.class.getResource(bundle) == null) locale = "en";
        NativeConfig nextMessages = NativeConfig.load(DIRECTORY, "messages/" + locale + ".yml");
        Map<String, Hack> nextDefinitions = new LinkedHashMap<>();
        nextHacks.section("hacks").forEach((id, value) -> {
            if (!(value instanceof Map<?, ?> row) || !(row.get("key") instanceof String key) || key.isBlank()) return;
            String name = row.get("display-name") instanceof String display ? display : id;
            String mode = row.get("mode") instanceof String rule ? rule : "TRANSLATE";
            nextDefinitions.put(id, new Hack(id, name, key, DetectionMode.valueOf(mode.toUpperCase(Locale.ROOT))));
        });
        ProbePack nextPack = null;
        try {
            nextPack = ProbePack.load(DIRECTORY, identity.getProperty("minecraft"));
        } catch (IOException | RuntimeException error) {
            LOGGER.warn("Could not generate the CheckHacks bypass pack", error);
        }
        config = nextConfig;
        hacks = nextHacks;
        languages = nextLanguages;
        bypass = nextBypass;
        messages = nextMessages;
        definitions = nextDefinitions;
        exempt = Set.copyOf(config.list("bypass-players").stream().map(s -> s.toLowerCase(Locale.ROOT)).toList());
        if (nextPack == null) {
            packUrl = CompletableFuture.completedFuture(null);
        } else if (bypass.text("pack.provider", "url").equalsIgnoreCase("lobfile")) {
            String key = bypass.text("pack.lobfile.api-key", "").strip();
            packUrl = key.isEmpty() ? CompletableFuture.completedFuture(null)
                    : LobFileUpload.upload(key, nextPack.contents(), nextPack.hash());
        } else {
            packUrl = CompletableFuture.completedFuture(bypass.text("pack.url", "").strip());
        }
        pack = nextPack;
    }

    byte[] bypassPack() {
        ProbePack current = pack;
        return current == null ? null : current.contents();
    }

    public static void register(CommandDispatcher<CommandSourceStack> dispatcher) {
        command(dispatcher, "checkhacks", Kind.HACK);
        command(dispatcher, "checklang", Kind.LANG);
        command(dispatcher, "checkbypass", Kind.BYPASS);
        dispatcher.register(Commands.literal("chalerts").requires(Commands.hasPermission(new PermissionCheck.Require(Permissions.COMMANDS_GAMEMASTER)))
                .then(Commands.argument("mode", CommandArguments.word()).executes(ctx ->
                        run(ctx.getSource(), engine -> engine.alertMode(ctx.getSource(), StringArgumentType.getString(ctx, "mode"))))));
        dispatcher.register(Commands.literal("chreload").requires(Commands.hasPermission(new PermissionCheck.Require(Permissions.COMMANDS_GAMEMASTER))).executes(ctx ->
                run(ctx.getSource(), engine -> {
                    engine.reload();
                    engine.tell(ctx.getSource(), "reload-done", "Configuration reloaded.");
                })));
        dispatcher.register(Commands.literal("cheditor").requires(Commands.hasPermission(new PermissionCheck.Require(Permissions.COMMANDS_GAMEMASTER))).executes(ctx ->
                run(ctx.getSource(), engine -> {
                    ServerPlayer player = ctx.getSource().getPlayer();
                    if (player == null || engine.editor == null) throw new IllegalStateException("The web editor requires an online player and an enabled web editor.");
                    String token = engine.database.saveToken(player.getUUID().toString(), name(player),
                            engine.config.ticks("web-editor.token-expire-minutes", 10));
                    if (token == null) throw new IllegalStateException("Could not create an editor session.");
                    String url = engine.editor.link(token);
                    ctx.getSource().sendSystemMessage(Component.literal(url).withStyle(style -> style.withClickEvent(
                            new net.minecraft.network.chat.ClickEvent.OpenUrl(java.net.URI.create(url)))));
                })));
        dispatcher.register(Commands.literal("checkhacksupdate").requires(Commands.hasPermission(new PermissionCheck.Require(Permissions.COMMANDS_GAMEMASTER))).executes(ctx ->
                run(ctx.getSource(), engine -> engine.update(ctx.getSource()))));
    }

    private static void command(CommandDispatcher<CommandSourceStack> dispatcher, String label, Kind kind) {
        var player = Commands.argument("player", CommandArguments.word())
                .executes(ctx -> run(ctx.getSource(), engine -> engine.manual(
                        ctx.getSource(), StringArgumentType.getString(ctx, "player"), kind, null)));
        if (kind != Kind.BYPASS) {
            player.then(Commands.argument("selection", CommandArguments.greedy()).executes(ctx ->
                    run(ctx.getSource(), engine -> engine.manual(ctx.getSource(),
                            StringArgumentType.getString(ctx, "player"), kind, StringArgumentType.getString(ctx, "selection")))));
        }
        dispatcher.register(Commands.literal(label).requires(Commands.hasPermission(new PermissionCheck.Require(Permissions.COMMANDS_GAMEMASTER))).then(player));
    }

    private static boolean staff(CommandSourceStack source) {
        return source.permissions().hasPermission(Permissions.COMMANDS_GAMEMASTER);
    }

    private static int run(CommandSourceStack caller, CommandAction action) {
        NativeCheckHacks engine = active;
        if (engine == null) {
            caller.sendFailure(Component.literal("[CheckHacks] CheckHacks is unavailable."));
            return 0;
        }
        try {
            action.run(engine);
            return 1;
        } catch (Exception error) {
            caller.sendFailure(Component.literal("[CheckHacks] " + error.getMessage()));
            return 0;
        }
    }

    public static void tick(MinecraftServer server) {
        if (!server.isDedicatedServer() || failedToStart) return;
        if (active == null) {
            try {
                active = new NativeCheckHacks(server);
            } catch (Exception error) {
                failedToStart = true;
                LOGGER.error("Could not initialize CheckHacks", error);
                return;
            }
        }
        active.step();
    }

    private void step() {
        tick++;
        Set<UUID> online = new HashSet<>();
        for (ServerPlayer player : server.getPlayerList().getPlayers()) {
            UUID id = player.getUUID();
            online.add(id);
            if (connected.add(id)) joins.put(id, tick + 60);
            Long joining = joins.get(id);
            if (joining != null && joining <= tick && !scans.containsKey(id)) {
                joins.remove(id);
                if (!exempt(player)) {
                    try {
                        startJoin(player);
                    } catch (IllegalArgumentException error) {
                        LOGGER.warn("Could not start the CheckHacks join check: {}", error.getMessage());
                    }
                }
            }
            Scan scan = scans.get(id);
            if (scan != null && scan.ready <= tick && scan.position == null && !scan.waitingPack) {
                try {
                    sendProbe(scan);
                } catch (RuntimeException error) {
                    LOGGER.warn("Could not send the CheckHacks sign to {}", name(player), error);
                    if (scan.kind == Kind.HACK) {
                        for (Hack hack : scan.batch()) scan.results.put(hack.id(), HackResult.SKIPPED);
                        advance(scan);
                    } else finish(scan, "INCONCLUSIVE (sign unavailable)", false, null);
                }
                continue;
            }
            if (scan != null && scan.timeout <= tick) {
                if (scan.position != null && scan.kind == Kind.HACK && !scan.retried) {
                    clearSign(scan);
                    scan.retried = true;
                    scan.ready = tick + 2;
                    scan.timeout = Long.MAX_VALUE;
                } else if (scan.kind == Kind.HACK) {
                    for (Hack hack : scan.batch()) scan.results.put(hack.id(), HackResult.PROTECTED);
                    advance(scan);
                } else finish(scan, "INCONCLUSIVE", false, null);
            }
        }
        scans.keySet().retainAll(online);
        pendingPackRemoval.values().retainAll(online);
        joins.keySet().retainAll(online);
        connected.retainAll(online);
        alerts.keySet().retainAll(online);
        if (editor != null && tick % 20 == 0) editor.snapshot(server.getPlayerList().getPlayers().stream()
                .map(player -> Map.of("name", name(player), "uuid", player.getUUID().toString())).toList());
    }

    private void startJoin(ServerPlayer target) {
        UUID id = target.getUUID();
        List<Kind> queue = new ArrayList<>();
        if (hacks.enabled("auto-check-on-join.enabled") &&
                (!hacks.enabled("auto-check-on-join.only-first-join") || firstHack.add(id))) queue.add(Kind.HACK);
        if (languages.enabled("auto-check-on-join.enabled") &&
                (!languages.enabled("auto-check-on-join.only-first-join") || firstLang.add(id))) queue.add(Kind.LANG);
        if (bypass.enabled("auto-check-on-join.enabled")) queue.add(Kind.BYPASS);
        nextJoin(target, queue);
    }

    private void nextJoin(ServerPlayer target, List<Kind> queue) {
        if (queue.isEmpty() || exempt(target) || server.getPlayerList().getPlayer(target.getUUID()) != target) return;
        Kind first = queue.getFirst();
        List<Hack> selected = first == Kind.HACK ? select(hacks.list("auto-check-on-join.hacks")) : List.of();
        if (first == Kind.HACK && selected.isEmpty()) {
            nextJoin(target, queue.subList(1, queue.size()));
        } else {
            launch(new Scan(target, null, first, selected, languages.section("languages"), queue.subList(1, queue.size())));
        }
    }

    private void manual(CommandSourceStack caller, String targetName, Kind kind, String selection) {
        ServerPlayer target = server.getPlayerList().getPlayerByName(targetName);
        if (target == null) throw new IllegalArgumentException("Player " + targetName + " is offline.");
        if (scans.containsKey(target.getUUID())) throw new IllegalArgumentException(name(target) + " is already being checked.");
        List<Hack> selected = List.of();
        Map<String, Object> selectedLanguages = languages.section("languages");
        if (kind == Kind.HACK) {
            selected = select(selection == null ? hacks.list("default-check-hacks") : Arrays.asList(selection.split(",")));
            if (selected.isEmpty()) throw new IllegalArgumentException("No checks configured.");
        } else if (kind == Kind.LANG && selection != null) {
            selectedLanguages.keySet().retainAll(Arrays.asList(selection.toLowerCase(Locale.ROOT).split(",")));
            if (selectedLanguages.isEmpty()) throw new IllegalArgumentException("No matching language is configured.");
        }
        launch(new Scan(target, caller, kind, selected, selectedLanguages, List.of()));
    }

    private List<Hack> select(List<String> ids) {
        List<Hack> found = new ArrayList<>();
        for (String id : ids) {
            Hack hack = definitions.get(id.strip().toLowerCase(Locale.ROOT));
            if (hack == null) throw new IllegalArgumentException("Unknown check: " + id);
            found.add(hack);
        }
        return found;
    }

    private void launch(Scan scan) {
        if (scan.kind == Kind.BYPASS) {
            if (pack == null || !scan.target.clientInformation().language().equalsIgnoreCase("en_us")) {
                if (scan.caller != null) tell(scan.caller, "bypass-client-unsupported", "The bypass check requires a supported client using English (US).");
                return;
            }
            scan.pack = pack;
            scan.waitingPack = true;
            scan.timeout = tick + 1200;
        }
        scans.put(scan.target.getUUID(), scan);
        scan.ready = tick + 1;
        Component started = scan.kind == Kind.BYPASS
                ? message("bypass-started", "Waiting for {player} to load the bypass check pack.", name(scan.target))
                : message(scan.kind == Kind.LANG ? "lang-check-started" : "check-started", "Checking {player}…", name(scan.target));
        if (scan.caller == null) broadcast(scan, started, false);
        else scan.caller.sendSystemMessage(started);
        if (scan.kind == Kind.BYPASS) {
            packUrl.whenComplete((url, error) -> server.execute(() -> {
                if (scans.get(scan.target.getUUID()) != scan) return;
                if (error != null || !ProbePack.validUrl(url)) {
                    finish(scan, "INCONCLUSIVE (pack unavailable)", false, null);
                    return;
                }
                scan.packId = UUID.randomUUID();
                scan.target.connection.send(new ClientboundResourcePackPushPacket(scan.packId, url,
                        scan.pack.sha1(), false, Optional.of(message("bypass-pack-prompt", "Load the temporary bypass check pack.", ""))));
            }));
        }
    }

    public static void packStatus(ServerPlayer player, ServerboundResourcePackPacket packet) {
        NativeCheckHacks engine = active;
        if (engine == null) return;
        engine.server.execute(() -> {
            Scan scan = engine.scans.get(player.getUUID());
            if (scan == null || !packet.id().equals(scan.packId)) {
                if (packet.action() != ServerboundResourcePackPacket.Action.ACCEPTED
                        && packet.action() != ServerboundResourcePackPacket.Action.DOWNLOADED
                        && engine.pendingPackRemoval.remove(packet.id(), player.getUUID())
                        && packet.action() == ServerboundResourcePackPacket.Action.SUCCESSFULLY_LOADED) {
                    player.connection.send(new ClientboundResourcePackPopPacket(Optional.of(packet.id())));
                }
                return;
            }
            switch (packet.action()) {
                case SUCCESSFULLY_LOADED -> {
                    if (scan.waitingPack) {
                        scan.waitingPack = false;
                        scan.ready = engine.tick + 5;
                        scan.timeout = Long.MAX_VALUE;
                    }
                }
                case ACCEPTED, DOWNLOADED -> { }
                default -> engine.finish(scan, "INCONCLUSIVE (pack rejected)", false, null);
            }
        });
    }

    private void sendProbe(Scan scan) {
        List<CompoundTag> lines = switch (scan.kind) {
            case LANG -> List.of(SignProbe.translate(KEY, LANG_FALLBACK));
            case BYPASS -> List.of(SignProbe.text("translate", KEY), SignProbe.text("keybind", KEY),
                    SignProbe.text("text", "CheckHacks"));
            case HACK -> {
                List<CompoundTag> batch = new ArrayList<>();
                for (Hack hack : scan.batch()) batch.add(hack.mode() == DetectionMode.KEYBIND
                        ? SignProbe.text("keybind", hack.key()) : SignProbe.translate(hack.key(), hack.fallback()));
                while (batch.size() < 3) batch.add(SignProbe.text("text", ""));
                batch.add(SignProbe.text("keybind", KEY));
                yield batch;
            }
        };
        scan.position = SignProbe.location(scan.target, serial++);
        scan.timeout = tick + (scan.kind == Kind.LANG ? languages.ticks("timeout-ticks", 100)
                : hacks.ticks("timeout-ticks", 200));
        SignProbe.send(scan.target, scan.position, lines);
    }

    public static boolean signResponse(ServerPlayer target, ServerboundSignUpdatePacket packet) {
        NativeCheckHacks engine = active;
        if (engine == null || !SignVersion.front(packet)) return false;
        Scan scan = engine.scans.get(target.getUUID());
        BlockPos position = SignVersion.position(packet);
        if (scan == null || !position.equals(scan.position)) return false;
        String[] response = SignVersion.lines(packet);
        engine.server.execute(() -> {
            if (engine.scans.get(target.getUUID()) == scan && position.equals(scan.position)) engine.response(scan, response);
        });
        return true;
    }

    private void response(Scan scan, String[] lines) {
        clearSign(scan);
        if (scan.kind == Kind.HACK) {
            List<Hack> batch = scan.batch();
            for (int i = 0; i < batch.size(); i++) {
                Hack hack = batch.get(i);
                scan.results.put(hack.id(), ProbeEvaluator.evaluate(hack.mode(), hack.key(), hack.fallback(),
                        line(lines, i).strip(), KEY.equalsIgnoreCase(line(lines, 3).strip())));
            }
            advance(scan);
        } else if (scan.kind == Kind.LANG) {
            String response = line(lines, 0).strip();
            var lang = scan.languages.entrySet().stream().filter(entry -> response.equalsIgnoreCase(String.valueOf(entry.getValue())))
                    .map(Map.Entry::getKey).findFirst().orElse("Unknown");
            finish(scan, response.isBlank() || response.equals(LANG_FALLBACK) ? "PROTECTED" : lang, false, null);
        } else if (line(lines, 2).equals("CheckHacks") && line(lines, 0).equals(scan.pack.marker())
                && !line(lines, 1).isBlank() && !line(lines, 1).equals(KEY)) {
            boolean detected = line(lines, 1).equals(scan.pack.marker());
            finish(scan, detected ? "DETECTED" : "NOT DETECTED", detected, detected);
        } else if (!scan.retried) {
            scan.retried = true;
            scan.ready = tick + 15;
            scan.timeout = Long.MAX_VALUE;
        } else {
            finish(scan, "INCONCLUSIVE (pack control failed)", false, null);
        }
    }

    private static String line(String[] lines, int number) { return number < lines.length ? lines[number] : ""; }

    private void advance(Scan scan) {
        clearSign(scan);
        scan.index += 3;
        scan.retried = false;
        if (scan.index < scan.hacks.size()) {
            scan.ready = tick + hacks.ticks("between-sign-ticks", 1);
            scan.timeout = Long.MAX_VALUE;
            return;
        }
        boolean flagged = scan.results.values().stream().anyMatch(NativeCheckHacks::flagged);
        broadcast(scan, message("check-complete", "Check complete for {player}", name(scan.target)), flagged || scan.confirm);
        for (Hack hack : scan.hacks) {
            HackResult result = scan.results.get(hack.id());
            broadcast(scan, Component.literal("  " + hack.name() + ": " + result)
                    .withStyle(flagged(result) ? ChatFormatting.YELLOW : ChatFormatting.GREEN), flagged(result) || scan.confirm);
        }
        String player = name(scan.target);
        String uuid = scan.target.getUUID().toString();
        String checker = scan.checker();
        List<Object[]> rows = scan.hacks.stream().map(hack -> new Object[]{
                hack.id(), hack.name(), scan.results.get(hack.id()).name()}).toList();
        String scanReason = scan.confirm ? "DoubleCheck" : "Hack check";
        history.execute(() -> database.saveScanWithResults("hack", player, uuid, checker,
                scanReason, flagged, rows));
        if (config.enabled("discord.enabled")) {
            WebhookUtil.sendResult(config.text("discord.webhook-url", ""), 16776960,
                    config.text("discord.message", "&name&: &results&"), name(scan.target),
                    scan.caller == null ? "AutoCheck" : scan.caller.getTextName(), "Hack check",
                    scan.hacks.stream().map(Hack::name).toList().toString(), scan.results.toString(),
                    config.enabled("discord.use-components-v2"));
        }
        if (flagged && hacks.enabled("doublecheck") && !scan.confirm) {
            broadcast(scan, message("doublecheck", "Confirming detection for {player}…", name(scan.target)), true);
            scan.hacks = scan.hacks.stream().filter(hack -> flagged(scan.results.get(hack.id()))).toList();
            scan.results.clear();
            scan.confirm = true;
            scan.index = 0;
            scan.ready = tick + 2;
            scan.timeout = Long.MAX_VALUE;
            return;
        }
        if (!exempt(scan.target) && !(scan.confirm && !flagged)) {
            boolean detected = scan.results.containsValue(HackResult.DETECTED);
            boolean clean = scan.results.values().stream().allMatch(result -> result == HackResult.NOT_DETECTED);
            String action = detected ? "positive" : flagged ? "protected" : clean ? "clean" : null;
            String flaggedHacks = String.join(", ", scan.hacks.stream()
                    .filter(hack -> flagged(scan.results.get(hack.id()))).map(Hack::name).toList());
            if (action != null) dispatch(hacks, "command-if-" + action, scan.target, flaggedHacks);
            for (Object value : hacks.section("command-rules").values()) {
                if (!(value instanceof Map<?, ?> rule)) continue;
                if (rule.get("mod") instanceof String id && scan.results.containsKey(id)
                        && rule.get("command") instanceof String command
                        && rule.get("result") instanceof String result &&
                        (result.equalsIgnoreCase("ANY") || result.equalsIgnoreCase(scan.results.get(id).name()))) {
                    scan.hacks.stream().filter(hack -> hack.id().equals(id)).findFirst()
                            .ifPresent(hack -> dispatch(command, scan.target, hack.name()));
                }
            }
        }
        complete(scan);
    }

    private static boolean flagged(HackResult result) { return result == HackResult.DETECTED || result == HackResult.PROTECTED; }

    private void finish(Scan scan, String status, boolean flagged, Boolean outcome) {
        clearSign(scan);
        if (scan.packId != null) {
            if (scan.waitingPack) pendingPackRemoval.put(scan.packId, scan.target.getUUID());
            scan.target.connection.send(new ClientboundResourcePackPopPacket(Optional.of(scan.packId)));
        }
        String type = scan.kind == Kind.LANG ? "Language" : "Bypass";
        String key = scan.kind == Kind.BYPASS && outcome != null
                ? (outcome ? "bypass-detected" : "bypass-not-detected") : "";
        Component result = key.isEmpty()
                ? Component.literal("[CheckHacks] " + type + " check for " + name(scan.target) + ": " + status)
                : message(key, "Bypass check for {player}: " + status, name(scan.target));
        broadcast(scan, result, flagged);
        String player = name(scan.target);
        String uuid = scan.target.getUUID().toString();
        String checker = scan.checker();
        if (scan.kind == Kind.LANG) {
            history.execute(() -> {
                long id = database.saveScan("lang", player, uuid, checker, "Language check", false);
                if (id > 0) database.saveLangResult(id, status, status);
            });
        } else {
            history.execute(() -> database.saveScanWithResults("hack", player, uuid, checker, "Bypass check",
                    flagged, java.util.Collections.singletonList(new Object[]{"bypass", "Bypass", status})));
        }
        if (scan.kind == Kind.LANG && languages.enabled("discord.enabled")) {
            String description = languages.text("discord.message", "&name&: &lang&").replace("&name&", name(scan.target))
                    .replace("&checker&", scan.caller == null ? "AutoCheck" : scan.caller.getTextName()).replace("&lang&", status);
            WebhookUtil.sendRaw(languages.text("discord.webhook-url", ""), 5763719, description,
                    languages.enabled("discord.use-components-v2"));
        }
        if (outcome != null && !exempt(scan.target)) {
            dispatch(bypass, outcome ? "command-if-positive" : "command-if-negative", scan.target, "");
        }
        complete(scan);
    }

    private void complete(Scan scan) {
        scans.remove(scan.target.getUUID(), scan);
        nextJoin(scan.target, scan.after);
    }

    private static void clearSign(Scan scan) {
        if (scan.position != null) {
            SignProbe.restore(scan.target, scan.position);
            scan.position = null;
        }
    }

    private void broadcast(Scan scan, Component message, boolean flagged) {
        LOGGER.info("{}", message.getString());
        if (scan.caller != null) scan.caller.sendSystemMessage(message);
        for (ServerPlayer staff : server.getPlayerList().getPlayers()) {
            if ((scan.caller != null && scan.caller.getEntity() == staff) || !staff(staff.createCommandSourceStack())) continue;
            String mode = alerts.getOrDefault(staff.getUUID(), config.text("alerts.default-mode", "all"));
            if (mode.equals("all") || mode.equals("only-detected") && flagged) staff.sendSystemMessage(message);
        }
    }

    private void alertMode(CommandSourceStack caller, String mode) {
        if (!List.of("all", "only-detected", "off").contains(mode)) throw new IllegalArgumentException("Use all, only-detected or off.");
        if (caller.getPlayer() != null) alerts.put(caller.getPlayer().getUUID(), mode);
        tell(caller, "alerts-mode-" + mode, "Alerts: " + mode);
    }

    private Component message(String key, String fallback, String player) {
        return message(key, fallback, player, Map.of());
    }

    private Component message(String key, String fallback, String player, Map<String, String> placeholders) {
        String prefix = config.text("prefix", "[CheckHacks] ");
        String value = messages.text(key, "{prefix}" + fallback).replace("{prefix}", prefix).replace("{player}", player);
        for (var entry : placeholders.entrySet()) value = value.replace("{" + entry.getKey() + "}", entry.getValue());
        var component = Component.empty();
        var tags = STYLE_TAG.matcher(value);
        int start = 0;
        var style = net.minecraft.network.chat.Style.EMPTY;
        while (tags.find()) {
            component.append(Component.literal(value.substring(start, tags.start())).setStyle(style));
            String tag = tags.group(1).toLowerCase(Locale.ROOT);
            var format = CHAT_COLORS.get(tag);
            if (format != null) style = style.withColor(format);
            else if (tag.matches("#[0-9a-f]{6}")) style = style.withColor(Integer.parseInt(tag.substring(1), 16));
            else if (tag.matches("gradient:#[0-9a-f]{6}(:#[0-9a-f]{6})+")) {
                style = style.withColor(Integer.parseInt(tag.split(":")[1].substring(1), 16));
            } else if (tag.equals("bold")) style = style.withBold(true);
            else if (tag.equals("italic")) style = style.withItalic(true);
            else if (tag.startsWith("/") || tag.equals("reset")) style = net.minecraft.network.chat.Style.EMPTY;
            start = tags.end();
        }
        return component.append(Component.literal(value.substring(start)).setStyle(style));
    }

    private void tell(CommandSourceStack caller, String key, String fallback) {
        tell(caller, key, fallback, Map.of());
    }

    private void tell(CommandSourceStack caller, String key, String fallback, Map<String, String> placeholders) {
        caller.sendSystemMessage(message(key, fallback, "", placeholders));
    }

    private boolean exempt(ServerPlayer player) {
        return exempt.contains(name(player).toLowerCase(Locale.ROOT)) || exempt.contains(player.getUUID().toString());
    }

    private void dispatch(NativeConfig source, String path, ServerPlayer player, String hack) {
        if (source.enabled(path + ".enabled")) dispatch(source.text(path + ".command", ""), player, hack);
    }

    private void dispatch(String command, ServerPlayer player, String hack) {
        if (command.isBlank()) return;
        server.getCommands().performPrefixedCommand(server.createCommandSourceStack(), command.replace("%player%", name(player))
                .replace("{player}", name(player)).replace("%hack%", hack).replace("{hack}", hack).replace("&hack&", hack));
    }

    <T> CompletableFuture<T> editorTask(java.util.concurrent.Callable<T> action) {
        CompletableFuture<T> result = new CompletableFuture<>();
        server.execute(() -> {
            try {
                result.complete(action.call());
            } catch (Exception error) {
                result.completeExceptionally(error);
            }
        });
        return result;
    }

    List<Map<String, String>> editorHacks() {
        return definitions.values().stream().map(h -> Map.of("id", h.id(), "name", h.name(),
                "key", h.key(), "mode", h.mode().name())).toList();
    }

    List<Map<String, Object>> editorRules() {
        List<Map<String, Object>> rows = new ArrayList<>();
        hacks.section("command-rules").forEach((name, value) -> {
            if (value instanceof Map<?, ?> item && item.get("mod") instanceof String mod
                    && item.get("command") instanceof String command) {
                rows.add(Map.of("name", name, "mod", mod, "command", command,
                        "result", item.get("result") instanceof String result ? result : "DETECTED"));
            }
        });
        return rows;
    }

    void editorRule(String name, Map<String, Object> rule) throws IOException {
        if (!name.matches("[a-zA-Z0-9_-]+")) throw new IllegalArgumentException("Invalid rule name.");
        NativeConfig.edit(DIRECTORY.resolve("checkhacks.yml"), values -> NativeConfig.set(values, "command-rules." + name, rule));
        reload();
    }

    boolean onlineMode() { return server.usesAuthentication(); }

    Map<String, Object> editorSettings() {
        Map<String, Object> result = new LinkedHashMap<>();
        for (String key : NativeEditor.SETTINGS) {
            Object value = settingsFile(key).get(key);
            if (value != null) result.put(key, value);
        }
        return result;
    }

    private NativeConfig settingsFile(String key) {
        return key.equals("doublecheck") || key.equals("timeout-ticks") || key.equals("between-sign-ticks")
                || key.equals("auto-check-on-join.enabled") ? hacks : config;
    }

    void editorSettings(Map<String, Object> values) throws IOException {
        for (String file : List.of("config.yml", "checkhacks.yml")) {
            NativeConfig destination = file.equals("config.yml") ? config : hacks;
            NativeConfig.edit(DIRECTORY.resolve(file), yaml -> values.forEach((key, value) -> {
                if (NativeEditor.SETTINGS.contains(key) && settingsFile(key) == destination) {
                    Object original = destination.get(key);
                    if (original instanceof Boolean) NativeConfig.set(yaml, key, Boolean.parseBoolean(String.valueOf(value)));
                    else if (original instanceof Number) NativeConfig.set(yaml, key, Integer.parseInt(String.valueOf(value)));
                    else if (value instanceof String text) NativeConfig.set(yaml, key, text);
                }
            }));
        }
        reload();
    }

    void editorScan(String checker, String target, String type) {
        ServerPlayer player = server.getPlayerList().getPlayerByName(target);
        if (player == null || scans.containsKey(player.getUUID())) throw new IllegalArgumentException("Player is offline or already being checked.");
        var kind = "lang".equals(type) ? Kind.LANG : Kind.HACK;
        List<Hack> selected = kind == Kind.LANG ? List.of() : select(hacks.list("default-check-hacks"));
        if (kind == Kind.HACK && selected.isEmpty()) throw new IllegalArgumentException("No checks configured.");
        Scan scan = new Scan(player, null, kind, selected, languages.section("languages"), List.of());
        scan.editor = checker;
        launch(scan);
    }

    private void update(CommandSourceStack caller) {
        if (installedJar == null) throw new IllegalArgumentException("The installed CheckHacks JAR could not be located.");
        GitHubUpdates.Asset asset = available;
        if (asset == null || staging) throw new IllegalArgumentException("No matching update is available, or staging is in progress.");
        staging = true;
        tell(caller, "update-downloading", "Downloading update.", Map.of("version", asset.version()));
        CompletableFuture.runAsync(() -> {
            try {
                GitHubUpdates.download(asset, pending());
                available = null;
                server.execute(() -> tell(caller, "update-restart-required", "Restart the server to apply the update."));
            } catch (IOException error) {
                server.execute(() -> caller.sendFailure(Component.literal("[CheckHacks] " + error.getMessage())));
            } catch (InterruptedException error) {
                Thread.currentThread().interrupt();
            } finally {
                staging = false;
            }
        });
    }

    private Path findInstalledMod() throws IOException {
        Path directory = Path.of("mods");
        if (!Files.isDirectory(directory)) return null;
        try (var entries = Files.list(directory)) {
            for (Path file : entries.filter(p -> Files.isRegularFile(p) && p.toString().endsWith(".jar")).toList()) {
                try (JarFile jar = new JarFile(file.toFile())) {
                    var entry = jar.getJarEntry("checkhacks-platform.properties");
                    if (entry == null) continue;
                    Properties other = new Properties();
                    try (var stream = jar.getInputStream(entry)) { other.load(stream); }
                    if (identity.equals(other)) return file;
                } catch (IOException ignored) { }
            }
        }
        return null;
    }

    private Path pending() { return installedJar.resolveSibling(installedJar.getFileName() + ".checkhacks-pending"); }

    public static void stop(MinecraftServer server) {
        NativeCheckHacks engine = active;
        if (engine == null || engine.server != server) return;
        active = null;
        if (engine.editor != null) engine.editor.close();
        engine.history.close();
        engine.database.close();
        if (engine.installedJar != null && Files.isRegularFile(engine.pending())) {
            try {
                GitHubUpdates.replace(engine.pending(), engine.installedJar);
            } catch (IOException error) {
                LOGGER.warn("Could not replace the running mod. The downloaded update remains at {}", engine.pending(), error);
            }
        }
    }

    private static String name(ServerPlayer player) { return player.getGameProfile().name(); }

    private interface CommandAction { void run(NativeCheckHacks engine) throws IOException; }
    private enum Kind { HACK, LANG, BYPASS }
    private record Hack(String id, String name, String key, DetectionMode mode) {
        String fallback() { return "⟦NO_" + id.toUpperCase(Locale.ROOT).replace('-', '_') + "⟧"; }
    }

    private static final class Scan {
        private final ServerPlayer target;
        private final CommandSourceStack caller;
        private final Kind kind;
        private List<Hack> hacks;
        private final Map<String, Object> languages;
        private final List<Kind> after;
        private final Map<String, HackResult> results = new LinkedHashMap<>();
        private volatile BlockPos position;
        private volatile UUID packId;
        private volatile ProbePack pack;
        private boolean waitingPack, retried, confirm;
        private String editor;
        private long ready, timeout = Long.MAX_VALUE;
        private int index;

        private Scan(ServerPlayer target, CommandSourceStack caller, Kind kind, List<Hack> hacks,
                     Map<String, Object> languages, List<Kind> after) {
            this.target = target;
            this.caller = caller;
            this.kind = kind;
            this.hacks = hacks;
            this.languages = languages;
            this.after = after;
        }

        private String checker() {
            return editor != null ? editor : caller != null ? caller.getTextName() : "AutoCheck";
        }

        private List<Hack> batch() { return hacks.subList(index, Math.min(index + 3, hacks.size())); }
    }
}
