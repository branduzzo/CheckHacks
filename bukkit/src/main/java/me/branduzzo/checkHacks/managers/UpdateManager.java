package me.branduzzo.checkHacks.managers;

import me.branduzzo.checkHacks.CheckHacksPlugin;
import me.branduzzo.checkHacks.utils.FoliaScheduler;
import me.branduzzo.checkhacks.update.GitHubUpdates;
import me.branduzzo.checkhacks.update.GitHubUpdates.Asset;
import me.branduzzo.checkhacks.update.GitHubUpdates.Platform;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;

import java.nio.file.Path;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;

public final class UpdateManager {

    private final CheckHacksPlugin plugin;
    private final AtomicBoolean downloading = new AtomicBoolean();
    private volatile Asset available;
    private volatile String staged;

    public UpdateManager(CheckHacksPlugin plugin) {
        this.plugin = plugin;
    }

    public void checkForUpdates() {
        FoliaScheduler.runAsync(plugin, () -> {
            try {
                available = GitHubUpdates.check(Platform.BUKKIT, plugin.getDescription().getVersion(), null).orElse(null);
                if (isUpdateAvailable()) plugin.getLogger().info("Bukkit update available: " + available.version());
            } catch (InterruptedException error) {
                Thread.currentThread().interrupt();
            } catch (Exception error) {
                plugin.getLogger().info("Update check skipped: " + error.getMessage());
            }
        });
    }

    public boolean isUpdateAvailable() {
        Asset candidate = available;
        return candidate != null && !candidate.version().equals(staged);
    }

    public void downloadAndUpdate(CommandSender sender) {
        Asset candidate = available;
        if (candidate == null || candidate.version().equals(staged)) {
            sender.sendMessage(plugin.getMessageManager().get("update-no-update"));
            return;
        }
        String version = candidate.version();
        sender.sendMessage(plugin.getMessageManager().get("update-downloading", Map.of("version", version)));
        if (!downloading.compareAndSet(false, true)) return;

        FoliaScheduler.runAsync(plugin, () -> {
            try {
                if (plugin.getServer().getUpdateFolder().isBlank()) {
                    throw new java.io.IOException("The server's plugin update directory is disabled.");
                }
                Path target = plugin.getServer().getUpdateFolderFile().toPath().resolve(plugin.getPluginJarName());
                GitHubUpdates.download(candidate, target);
                staged = version;
                FoliaScheduler.runGlobal(plugin, () -> {
                    sender.sendMessage(plugin.getMessageManager().get("update-complete", Map.of("version", version)));
                    sender.sendMessage(plugin.getMessageManager().get("update-restart-required"));
                });
            } catch (InterruptedException error) {
                Thread.currentThread().interrupt();
            } catch (Exception error) {
                String message = String.valueOf(error.getMessage());
                FoliaScheduler.runGlobal(plugin, () ->
                        sender.sendMessage(plugin.getMessageManager().get("update-failed", Map.of("error", message))));
            } finally {
                downloading.set(false);
            }
        });
    }

    public void notifyIfAvailable(Player player) {
        Asset candidate = available;
        if (candidate == null || candidate.version().equals(staged) || !player.hasPermission("checkhacks.update")) return;
        FoliaScheduler.runAtEntityLater(plugin, player, () -> {
            if (player.isOnline() && isUpdateAvailable()) {
                player.sendMessage(plugin.getMessageManager().get("update-available", Map.of("version", candidate.version())));
            }
        }, 20L);
    }
}
