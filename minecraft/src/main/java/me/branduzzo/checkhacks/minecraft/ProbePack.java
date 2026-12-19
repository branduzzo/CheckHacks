package me.branduzzo.checkhacks.minecraft;

import com.google.gson.JsonParser;
import net.minecraft.locale.Language;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStreamReader;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.LocalDateTime;
import java.util.HexFormat;
import java.util.UUID;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

record ProbePack(String marker, byte[] contents, byte[] hash) {
    private static final String LANG = "assets/minecraft/lang/en_us.json";

    static ProbePack load(Path directory, String version) throws IOException {
        String format = switch (version) {
            case "26.3" -> "[97,1]";
            case "26.4" -> "[104,0]";
            default -> null;
        };
        if (format == null) return null;
        Path markerPath = directory.resolve("bypass-pack.id");
        String marker = Files.exists(markerPath) ? Files.readString(markerPath).strip() : "";
        if (!marker.matches("CH-[0-9a-f]{12}")) {
            marker = "CH-" + UUID.randomUUID().toString().replace("-", "").substring(0, 12);
            Files.writeString(markerPath, marker);
        }
        byte[] zip;
        try (var source = Language.class.getResourceAsStream("/" + LANG);
             var bytes = new ByteArrayOutputStream();
             var output = new ZipOutputStream(bytes)) {
            if (source == null) throw new IOException("The server's English language file is unavailable.");
            var language = JsonParser.parseReader(new InputStreamReader(source, StandardCharsets.UTF_8)).getAsJsonObject();
            language.addProperty("key.forward", marker);
            write(output, LANG, language.toString());
            write(output, "pack.mcmeta", """
                    {"pack":{"description":"CheckHacks bypass check","min_format":%s,"max_format":%s},
                    "filter":{"block":[{"namespace":"minecraft","path":"lang/en_us[.]json"}]}}
                    """.formatted(format, format));
            output.finish();
            zip = bytes.toByteArray();
        }
        Files.write(directory.resolve("bypass-pack.zip"), zip);
        try {
            return new ProbePack(marker, zip, MessageDigest.getInstance("SHA-1").digest(zip));
        } catch (NoSuchAlgorithmException impossible) {
            throw new IllegalStateException(impossible);
        }
    }

    private static void write(ZipOutputStream output, String name, String content) throws IOException {
        ZipEntry entry = new ZipEntry(name);
        entry.setTimeLocal(LocalDateTime.of(2000, 1, 1, 0, 0));
        output.putNextEntry(entry);
        output.write(content.getBytes(StandardCharsets.UTF_8));
        output.closeEntry();
    }

    String sha1() { return HexFormat.of().formatHex(hash); }

    static boolean validUrl(String value) {
        if (value == null || value.isBlank()) return false;
        try {
            URI uri = URI.create(value);
            return uri.getHost() != null && uri.getUserInfo() == null && uri.getFragment() == null
                    && ("http".equalsIgnoreCase(uri.getScheme()) || "https".equalsIgnoreCase(uri.getScheme()));
        } catch (IllegalArgumentException ignored) {
            return false;
        }
    }
}
