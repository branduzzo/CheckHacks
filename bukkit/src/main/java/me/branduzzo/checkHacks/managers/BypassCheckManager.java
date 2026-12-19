package me.branduzzo.checkHacks.managers;

import com.github.retrooper.packetevents.PacketEvents;
import com.github.retrooper.packetevents.protocol.player.ClientVersion;
import com.github.retrooper.packetevents.protocol.player.User;
import com.github.retrooper.packetevents.util.Vector3i;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import me.branduzzo.checkHacks.CheckHacksPlugin;
import me.branduzzo.checkHacks.utils.FoliaScheduler;
import me.branduzzo.checkHacks.utils.LobFileUpload;
import me.branduzzo.checkHacks.utils.PacketSignProbe;
import me.branduzzo.checkHacks.utils.WrappedTask;
import net.kyori.adventure.resource.ResourcePackInfo;
import net.kyori.adventure.resource.ResourcePackRequest;
import net.kyori.adventure.text.Component;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerResourcePackStatusEvent;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStreamReader;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.LocalDateTime;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Locale;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

public final class BypassCheckManager implements CommandExecutor, Listener {

    public static final String PACK_PATH = "/bypass-pack.zip";

    private static final String KEY = "key.forward";
    private static final String SIGN_CONTROL = "CheckHacks";
    private static final String LANGUAGE_PATH = "assets/minecraft/lang/en_us.json";

    private final CheckHacksPlugin plugin;
    private final ClientVersion clientVersion;
    private final String marker;
    private final ConcurrentMap<UUID, Scan> scans = new ConcurrentHashMap<>();
    private final ConcurrentMap<UUID, UUID> pendingPackRemoval = new ConcurrentHashMap<>();
    private final byte[] pack;
    private final byte[] hash;
    private String uploadKey = "";
    private CompletableFuture<String> upload;
    private long nextUploadAttempt;

    public BypassCheckManager(CheckHacksPlugin plugin) {
        this.plugin = plugin;
        String version = Bukkit.getMinecraftVersion();
        clientVersion = switch (version) {
            case "26.3" -> ClientVersion.V_26_3;
            case "26.4" -> ClientVersion.V_26_4;
            default -> null;
        };
        String serverMarker = null;
        byte[] zip = null;
        byte[] digest = null;
        if (clientVersion != null) {
            try {
                Path folder = plugin.getDataFolder().toPath();
                Files.createDirectories(folder);
                Path identity = folder.resolve("bypass-pack.id");
                serverMarker = Files.exists(identity) ? Files.readString(identity).strip() : "";
                if (!serverMarker.matches("CH-[0-9a-f]{12}")) {
                    serverMarker = "CH-" + UUID.randomUUID().toString().replace("-", "").substring(0, 12);
                    saveFile(identity, serverMarker.getBytes(StandardCharsets.UTF_8));
                }
                byte[] generated = buildPack(version, serverMarker);
                saveFile(folder.resolve("bypass-pack.zip"), generated);
                digest = MessageDigest.getInstance("SHA-1").digest(generated);
                zip = generated;
            } catch (IOException | NoSuchAlgorithmException | RuntimeException error) {
                plugin.getLogger().warning("Could not build the bypass check pack: " + error.getMessage());
            }
        }
        marker = serverMarker;
        pack = zip;
        hash = digest;
        refreshHosting();
    }

    public byte[] packBytes() {
        return pack == null ? null : pack.clone();
    }

    public boolean isChecking(UUID target) {
        return scans.containsKey(target);
    }

    public void refreshHosting() {
        if (pack != null && plugin.getConfigManager().getBypassPackProvider().equalsIgnoreCase("lobfile")) {
            uploadPack();
        }
    }

    private synchronized CompletableFuture<String> uploadPack() {
        String apiKey = plugin.getConfigManager().getLobFileApiKey();
        if (apiKey.isEmpty()) return CompletableFuture.completedFuture(null);
        long now = System.currentTimeMillis();
        if (upload == null || !apiKey.equals(uploadKey) || (upload.isCompletedExceptionally() && now >= nextUploadAttempt)) {
            uploadKey = apiKey;
            nextUploadAttempt = now + 60_000L;
            try {
                upload = LobFileUpload.upload(apiKey, pack, hash);
            } catch (IllegalArgumentException error) {
                upload = CompletableFuture.failedFuture(error);
            }
            upload.whenComplete((url, error) -> {
                if (error != null) plugin.getLogger().warning(
                        "LobFile could not host the bypass check pack. Check the API key, account limits, and connectivity.");
            });
        }
        return upload;
    }

    private CompletableFuture<String> packUrl() {
        ConfigManager config = plugin.getConfigManager();
        if (config.getBypassPackProvider().equalsIgnoreCase("lobfile")) return uploadPack();
        String url = config.getBypassPackUrl();
        return CompletableFuture.completedFuture(config.getBypassPackProvider().equalsIgnoreCase("url") && isHttpUrl(url)
                ? url : null);
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (args.length != 1) {
            sender.sendMessage(plugin.getMessageManager().get("bypass-usage"));
            return true;
        }
        Player target = Bukkit.getPlayerExact(args[0]);
        if (target == null) {
            sender.sendMessage(plugin.getMessageManager().get("player-not-found", Map.of("player", args[0])));
        } else {
            FoliaScheduler.runAtEntity(plugin, target, () -> start(sender, target));
        }
        return true;
    }

    public void scheduleJoinCheck(Player target) {
        long delay = plugin.getConfigManager().isLangJoinCheckEnabled() ? 81L : 61L;
        FoliaScheduler.runAtEntityLater(plugin, target, () -> runJoinCheck(target), delay);
    }

    private void runJoinCheck(Player target) {
        UUID id = target.getUniqueId();
        if (!target.isOnline() || !plugin.getConfigManager().isBypassJoinCheckEnabled()
                || target.hasPermission(CheckManager.BYPASS_PERMISSION) || isChecking(id)) return;
        if (plugin.getCheckManager().isChecking(id) || plugin.getLangCheckManager().isChecking(id)) {
            FoliaScheduler.runAtEntityLater(plugin, target, () -> runJoinCheck(target), 5L);
            return;
        }
        start(null, target);
    }

    private boolean isHttpUrl(String url) {
        try {
            URI uri = URI.create(url);
            return uri.getHost() != null && uri.getUserInfo() == null && uri.getFragment() == null
                    && ("http".equalsIgnoreCase(uri.getScheme()) || "https".equalsIgnoreCase(uri.getScheme()));
        } catch (IllegalArgumentException ignored) {
            return false;
        }
    }

    private void start(CommandSender sender, Player target) {
        if (!target.isOnline()) return;
        UUID id = target.getUniqueId();
        if (clientVersion == null) {
            if (sender != null) send(sender, target, "bypass-server-unsupported");
            return;
        }
        User user = PacketEvents.getAPI().getPlayerManager().getUser(target);
        if (user == null || user.getClientVersion() != clientVersion || !Locale.US.equals(target.locale())) {
            if (sender != null) send(sender, target, "bypass-client-unsupported");
            return;
        }
        if (isChecking(id) || plugin.getCheckManager().isChecking(id) || plugin.getLangCheckManager().isChecking(id)) {
            if (sender != null) send(sender, target, "already-checking");
            return;
        }
        if (pack == null) {
            send(sender, target, "bypass-pack-unavailable");
            return;
        }

        Scan scan = new Scan(sender, target);
        scans.put(id, scan);
        scan.timeout = FoliaScheduler.runAtEntityLater(plugin, target,
                () -> finish(scan, "bypass-pack-timeout"), 1200L);
        packUrl().whenComplete((url, error) -> {
            if (plugin.isEnabled() && scans.get(id) == scan) {
                FoliaScheduler.runAtEntity(plugin, target, () -> sendPack(scan, error == null ? url : null));
            }
        });
    }

    private void sendPack(Scan scan, String url) {
        Player target = scan.target;
        if (!target.isOnline() || scans.get(target.getUniqueId()) != scan) return;
        if (scan.sender == null && target.hasPermission(CheckManager.BYPASS_PERMISSION)) {
            finish(scan, null);
            return;
        }
        if (url == null) {
            finish(scan, "bypass-pack-unavailable");
            return;
        }
        try {
            scan.packSent = true;
            ResourcePackInfo info = ResourcePackInfo.resourcePackInfo(scan.packId, URI.create(url), HexFormat.of().formatHex(hash));
            target.sendResourcePacks(ResourcePackRequest.resourcePackRequest()
                    .packs(info)
                    .replace(false)
                    .required(false)
                    .prompt(plugin.getMessageManager().get("bypass-pack-prompt"))
                    .build());
            send(scan.sender, target, "bypass-started");
        } catch (IllegalArgumentException | IllegalStateException error) {
            finish(scan, "bypass-pack-rejected");
        }
    }

    private void send(CommandSender sender, Player target, String message) {
        Component text = plugin.getMessageManager().get(message, Map.of("player", target.getName()));
        if (sender == null) plugin.getMessageManager().broadcastAlerts(text);
        else sender.sendMessage(text);
    }

    @EventHandler
    public void onPackStatus(PlayerResourcePackStatusEvent event) {
        Player target = event.getPlayer();
        Scan scan = scans.get(target.getUniqueId());
        if (scan == null || !scan.packId.equals(event.getID())) {
            if (event.getStatus() != PlayerResourcePackStatusEvent.Status.ACCEPTED
                    && event.getStatus() != PlayerResourcePackStatusEvent.Status.DOWNLOADED
                    && pendingPackRemoval.remove(event.getID(), target.getUniqueId())
                    && event.getStatus() == PlayerResourcePackStatusEvent.Status.SUCCESSFULLY_LOADED) {
                FoliaScheduler.runAtEntity(plugin, target, () -> target.removeResourcePack(event.getID()));
            }
            return;
        }
        switch (event.getStatus()) {
            case ACCEPTED, DOWNLOADED -> { }
            case SUCCESSFULLY_LOADED -> {
                scan.packLoaded = true;
                FoliaScheduler.runAtEntityLater(plugin, target, () -> {
                    if (scan.probe == null) openProbe(scan, false);
                }, 5L);
            }
            default -> FoliaScheduler.runAtEntity(plugin, target,
                    () -> finish(scan, "bypass-pack-rejected"));
        }
    }

    private void openProbe(Scan scan, boolean retry) {
        Player target = scan.target;
        if (scans.get(target.getUniqueId()) != scan || scan.probe != null) return;
        Location sign = PacketSignProbe.findProbeLocation(target, false, retry);
        if (!PacketSignProbe.canOpen(target, sign)) {
            finish(scan, "bypass-terrain-loading");
            return;
        }
        scan.timeout.cancel();
        scan.probe = new Probe(sign, retry);
        scan.timeout = FoliaScheduler.runAtEntityLater(plugin, target,
                () -> finish(scan, "bypass-sign-timeout"), 200L);
        try {
            PacketSignProbe.open(target, sign, List.of(
                    Component.translatable(KEY), Component.keybind(KEY), Component.text(SIGN_CONTROL)));
            PacketSignProbe.close(target);
        } catch (RuntimeException error) {
            finish(scan, "bypass-sign-error");
        }
    }

    public boolean acceptSignUpdate(Player target, Vector3i position, String[] lines) {
        Scan scan = scans.get(target.getUniqueId());
        Probe probe = scan == null ? null : scan.probe;
        if (probe == null || probe.sign().getBlockX() != position.getX()
                || probe.sign().getBlockY() != position.getY() || probe.sign().getBlockZ() != position.getZ()) return false;
        if (probe.answered().compareAndSet(false, true)) {
            FoliaScheduler.runAtEntity(plugin, target, () -> evaluateProbe(scan, probe, lines));
        }
        return true;
    }

    private void evaluateProbe(Scan scan, Probe probe, String[] lines) {
        if (scans.get(scan.target.getUniqueId()) != scan || scan.probe != probe) return;
        String failure = controlFailure(lines, marker);
        if (failure == null) {
            boolean detected = marker.equals(lines[1]);
            finish(scan, detected ? "bypass-detected" : "bypass-not-detected", detected);
            return;
        }
        if (!probe.retry()) {
            scan.timeout.cancel();
            PacketSignProbe.restore(scan.target, probe.sign());
            scan.timeout = FoliaScheduler.runAtEntityLater(plugin, scan.target, () -> {
                scan.probe = null;
                openProbe(scan, true);
            }, 15L);
            return;
        }

        if (failure.equals("bypass-pack-control-missing")) {
            plugin.getLogger().info("Bypass check pack control missing for " + scan.target.getName()
                    + ". Expected bypass-pack.zip SHA-1: " + HexFormat.of().formatHex(hash));
        }
        finish(scan, failure);
    }

    static String controlFailure(String[] lines, String marker) {
        if (lines.length < 3 || !SIGN_CONTROL.equals(lines[2])) return "bypass-sign-control-missing";
        if (!marker.equals(lines[0])) return "bypass-pack-control-missing";
        if (lines[1].isBlank() || KEY.equals(lines[1])) return "bypass-keybind-unresolved";
        return null;
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent event) {
        pendingPackRemoval.values().removeIf(event.getPlayer().getUniqueId()::equals);
        Scan scan = scans.get(event.getPlayer().getUniqueId());
        if (scan != null && scans.remove(scan.target.getUniqueId(), scan)) {
            scan.timeout.cancel();
            report(scan, "bypass-disconnected", false);
        }
    }

    public void cleanup() {
        scans.values().forEach(scan -> finish(scan, "bypass-stopped"));
    }

    private void finish(Scan scan, String message) {
        finish(scan, message, null);
    }

    private void finish(Scan scan, String message, Boolean detected) {
        if (!scans.remove(scan.target.getUniqueId(), scan)) return;
        scan.timeout.cancel();
        if (scan.target.isOnline()) {
            try {
                if (scan.probe != null) PacketSignProbe.restore(scan.target, scan.probe.sign());
            } finally {
                if (scan.packSent) {
                    if (!scan.packLoaded) pendingPackRemoval.put(scan.packId, scan.target.getUniqueId());
                    scan.target.removeResourcePack(scan.packId);
                }
            }
        }
        if (message != null) report(scan, message, Boolean.TRUE.equals(detected));
        if (detected != null && scan.target.isOnline() && !scan.target.hasPermission(CheckManager.BYPASS_PERMISSION)) {
            String name = scan.target.getName();
            String command = plugin.getConfigManager().getBypassResultCommand(detected)
                    .replace("%player%", name).replace("{player}", name);
            if (!command.isBlank()) {
                FoliaScheduler.runGlobal(plugin, () -> Bukkit.dispatchCommand(Bukkit.getConsoleSender(), command));
            }
        }
    }

    private void report(Scan scan, String message, boolean flagged) {
        MessageManager messages = plugin.getMessageManager();
        Component text = messages.get(message, Map.of("player", scan.target.getName()));
        UUID initiator = scan.sender instanceof Player player ? player.getUniqueId() : null;
        messages.broadcastAlerts(text, flagged, initiator);
        if (scan.sender != null && initiator == null && scan.sender != Bukkit.getConsoleSender()) {
            scan.sender.sendMessage(text);
        }
    }

    private void saveFile(Path path, byte[] bytes) throws IOException {
        if (Files.exists(path) && Arrays.equals(Files.readAllBytes(path), bytes)) return;
        Path temp = Files.createTempFile(path.getParent(), "bypass-pack-", ".tmp");
        try {
            Files.write(temp, bytes);
            try {
                Files.move(temp, path, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
            } catch (AtomicMoveNotSupportedException ignored) {
                Files.move(temp, path, StandardCopyOption.REPLACE_EXISTING);
            }
        } finally {
            Files.deleteIfExists(temp);
        }
    }

    private byte[] buildPack(String version, String marker) throws IOException {
        ClassLoader serverLoader = Bukkit.getServer().getClass().getClassLoader();
        JsonObject language;
        try (var source = serverLoader.getResourceAsStream(LANGUAGE_PATH)) {
            if (source == null) throw new IOException("English language data is unavailable.");
            language = JsonParser.parseReader(new InputStreamReader(source, StandardCharsets.UTF_8)).getAsJsonObject();
        }
        language.addProperty(KEY, marker);
        String format = version.equals("26.3") ? "[97,1]" : "[104,0]";
        String metadata = """
                {"pack":{"description":"CheckHacks bypass check","min_format":%s,"max_format":%s},
                 "filter":{"block":[{"namespace":"minecraft","path":"lang/en_us[.]json"}]}}
                """.formatted(format, format);
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (ZipOutputStream zip = new ZipOutputStream(bytes)) {
            writeEntry(zip, "pack.mcmeta", metadata);
            writeEntry(zip, LANGUAGE_PATH, language.toString());
        }
        return bytes.toByteArray();
    }

    private void writeEntry(ZipOutputStream zip, String path, String content) throws IOException {
        ZipEntry entry = new ZipEntry(path);
        entry.setTimeLocal(LocalDateTime.of(2000, 1, 1, 0, 0));
        zip.putNextEntry(entry);
        zip.write(content.getBytes(StandardCharsets.UTF_8));
        zip.closeEntry();
    }

    private record Probe(Location sign, boolean retry, AtomicBoolean answered) {
        private Probe(Location sign, boolean retry) {
            this(sign, retry, new AtomicBoolean());
        }
    }

    private static final class Scan {
        private final CommandSender sender;
        private final Player target;
        private final UUID packId = UUID.randomUUID();
        private volatile Probe probe;
        private WrappedTask timeout;
        private boolean packSent;
        private boolean packLoaded;

        private Scan(CommandSender sender, Player target) {
            this.sender = sender;
            this.target = target;
        }
    }
}
