package me.branduzzo.checkhacks.minecraft;

import org.yaml.snakeyaml.LoaderOptions;
import org.yaml.snakeyaml.Yaml;
import org.yaml.snakeyaml.constructor.SafeConstructor;

import java.io.IOException;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

final class NativeConfig {
    private final Map<String, Object> values;

    private NativeConfig(Map<String, Object> values) { this.values = values; }

    static NativeConfig load(Path folder, String resource) throws IOException {
        Path file = folder.resolve(resource);
        Files.createDirectories(file.getParent());
        try (var bundled = NativeConfig.class.getResourceAsStream("/" + resource)) {
            if (bundled == null) throw new IOException("Missing default " + resource);
            byte[] defaults = bundled.readAllBytes();
            if (Files.notExists(file)) Files.write(file, defaults);
            Map<String, Object> base = map(yaml().load(new String(defaults, StandardCharsets.UTF_8)));
            try (Reader input = Files.newBufferedReader(file)) {
                merge(base, map(yaml().load(input)));
            }
            return new NativeConfig(base);
        }
    }

    static void edit(Path file, java.util.function.Consumer<Map<String, Object>> change) throws IOException {
        Map<String, Object> values;
        try (Reader input = Files.newBufferedReader(file)) {
            values = map(yaml().load(input));
        }
        change.accept(values);
        Path temporary = Files.createTempFile(file.getParent(), ".checkhacks-", ".yml");
        try {
            Files.writeString(temporary, new Yaml().dump(values));
            me.branduzzo.checkhacks.update.GitHubUpdates.replace(temporary, file);
        } finally {
            Files.deleteIfExists(temporary);
        }
    }

    static void set(Map<String, Object> values, String path, Object value) {
        String[] parts = path.split("\\.");
        Map<String, Object> target = values;
        for (int i = 0; i < parts.length - 1; i++) {
            var next = map(target.get(parts[i]));
            target.put(parts[i], next);
            target = next;
        }
        if (value == null) target.remove(parts[parts.length - 1]);
        else target.put(parts[parts.length - 1], value);
    }

    private static Yaml yaml() { return new Yaml(new SafeConstructor(new LoaderOptions())); }

    private static void merge(Map<String, Object> base, Map<String, Object> overrides) {
        overrides.forEach((key, value) -> {
            if (value instanceof Map<?, ?> && base.get(key) instanceof Map<?, ?> && !key.equals("command-rules")) {
                Map<String, Object> nested = map(base.get(key));
                merge(nested, map(value));
                base.put(key, nested);
            } else {
                base.put(key, value);
            }
        });
    }

    private static Map<String, Object> map(Object value) {
        Map<String, Object> result = new LinkedHashMap<>();
        if (value instanceof Map<?, ?> entries) entries.forEach((key, entry) -> {
            if (key instanceof String text) result.put(text, entry);
        });
        return result;
    }

    Object get(String path) {
        Object current = values;
        for (String part : path.split("\\.")) current = map(current).get(part);
        return current;
    }

    String text(String path, String fallback) {
        return get(path) instanceof String value ? value : fallback;
    }

    boolean enabled(String path) { return Boolean.TRUE.equals(get(path)); }

    int number(String path, int fallback) {
        return get(path) instanceof Number value ? value.intValue() : fallback;
    }

    int ticks(String path, int fallback) { return Math.max(1, Math.min(1200, number(path, fallback))); }

    List<String> list(String path) {
        List<String> result = new ArrayList<>();
        if (get(path) instanceof List<?> entries) for (Object value : entries) {
            if (value instanceof String text) result.add(text);
        }
        return result;
    }

    Map<String, Object> section(String path) { return map(get(path)); }
}
