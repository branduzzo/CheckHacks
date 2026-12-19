package me.branduzzo.checkHacks.managers;

import me.branduzzo.checkHacks.CheckHacksPlugin;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;

import java.io.File;
import java.io.InputStream;
import java.io.StringReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.Set;

public class ConfigMerger {

    private static final String[] FILES = {
            "config.yml",
            "checkhacks.yml",
            "checklang.yml",
            "checkbypass.yml",
            "messages/en.yml",
            "messages/it.yml",
            "messages/br.yml",
            "messages/de.yml",
            "messages/es.yml",
            "messages/fr.yml",
            "messages/lolcat.yml",
            "messages/ru.yml",
            "messages/uwu.yml"
    };

    private static final Set<String> USER_OWNED_ROOTS = Set.of("command-rules");

    private final CheckHacksPlugin plugin;

    public ConfigMerger(CheckHacksPlugin plugin) {
        this.plugin = plugin;
    }

    public int mergeAll() {
        int added = 0;
        for (String name : FILES) added += mergeFile(name);
        return added;
    }

    private int mergeFile(String name) {
        File file = new File(plugin.getDataFolder(), name);
        if (!file.exists()) {
            plugin.saveResource(name, false);
            return 0;
        }
        try (InputStream in = plugin.getResource(name)) {
            if (in == null) return 0;
            String raw = new String(in.readAllBytes(), StandardCharsets.UTF_8);
            if (raw.startsWith("\uFEFF")) raw = raw.substring(1);
            YamlConfiguration defaults = new YamlConfiguration();
            defaults.load(new StringReader(raw));
            YamlConfiguration user = new YamlConfiguration();
            user.load(file);
            int added = copyMissing(defaults, user, "");
            if (added > 0) saveMerged(file.toPath(), user);
            return added;
        } catch (Exception e) {
            plugin.getLogger().warning("Config merger failed for " + name + ": " + e.getMessage());
            return 0;
        }
    }

    private int copyMissing(ConfigurationSection defaults, ConfigurationSection user, String root) {
        int added = 0;
        for (String key : defaults.getKeys(false)) {
            String path = root.isEmpty() ? key : root + "." + key;
            if (isUserOwned(path)) continue;
            if (defaults.isConfigurationSection(key)) {
                if (user.contains(key) && !user.isConfigurationSection(key)) continue;
                ConfigurationSection section = user.getConfigurationSection(key);
                if (section == null) section = user.createSection(key);
                added += copyMissing(defaults.getConfigurationSection(key), section, path);
            } else if (!user.contains(key)) {
                user.set(key, defaults.get(key));
                added++;
            }
        }
        return added;
    }

    private boolean isUserOwned(String key) {
        if (key.equals("alerts.default-mode")) return true;
        for (String root : USER_OWNED_ROOTS) {
            if (key.equals(root) || key.startsWith(root + ".")) return true;
        }
        return false;
    }

    private void saveMerged(Path file, YamlConfiguration user) throws Exception {
        Path temporary = Files.createTempFile(file.getParent(), file.getFileName().toString(), ".tmp");
        try {
            user.save(temporary.toFile());
            Files.copy(file, file.resolveSibling(file.getFileName() + ".bak"), StandardCopyOption.REPLACE_EXISTING);
            try {
                Files.move(temporary, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
            } catch (AtomicMoveNotSupportedException ignored) {
                Files.move(temporary, file, StandardCopyOption.REPLACE_EXISTING);
            }
        } finally {
            Files.deleteIfExists(temporary);
        }
    }
}
