package me.branduzzo.checkhacks.update;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.security.DigestInputStream;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.util.HexFormat;
import java.util.Optional;
import java.util.jar.JarFile;
import java.util.regex.Pattern;

public final class GitHubUpdates {

    private static final String RELEASES = "https://github.com/branduzzo/CheckHacks/releases/download/";
    private static final URI API = URI.create("https://api.github.com/repos/branduzzo/CheckHacks/releases/latest");
    private static final Pattern VERSION = Pattern.compile("v?(0|[1-9][0-9]*)\\.(0|[1-9][0-9]*)\\.(0|[1-9][0-9]*)");
    private static final HttpClient HTTP = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(10)).followRedirects(HttpClient.Redirect.NORMAL).build();

    public enum Platform {
        BUKKIT("bukkit", "plugin.yml"),
        FABRIC("fabric", "fabric.mod.json"),
        NEOFORGE("neoforge", "META-INF/neoforge.mods.toml");

        private final String name;
        private final String descriptor;

        Platform(String name, String descriptor) {
            this.name = name;
            this.descriptor = descriptor;
        }

        public String fileName(String version, String minecraft) {
            return "checkhacks-" + name + "-" + version + (minecraft == null ? "" : "+mc" + minecraft) + ".jar";
        }
    }

    public record Asset(String version, URI url, String digest, Platform platform) {}

    private GitHubUpdates() {}

    public static Optional<Asset> check(Platform platform, String current, String minecraft)
            throws IOException, InterruptedException {
        HttpResponse<String> response = HTTP.send(request(API).header("Accept", "application/vnd.github+json").build(),
                HttpResponse.BodyHandlers.ofString());
        requireSuccess(response.statusCode());
        return select(JsonParser.parseString(response.body()).getAsJsonObject(), platform, current, minecraft);
    }

    public static Optional<Asset> select(JsonObject release, Platform platform, String current, String minecraft) {
        if (release.has("draft") && release.get("draft").getAsBoolean()
                || release.has("prerelease") && release.get("prerelease").getAsBoolean()) return Optional.empty();
        String tag = release.get("tag_name").getAsString();
        if (!newer(tag, current)) return Optional.empty();
        String version = tag.replaceFirst("^v", "");
        String name = platform.fileName(version, minecraft);
        URI expected = URI.create(RELEASES + tag + "/" + name);
        for (var entry : release.getAsJsonArray("assets")) {
            JsonObject asset = entry.getAsJsonObject();
            if (!name.equals(asset.get("name").getAsString())) continue;
            URI url = URI.create(asset.get("browser_download_url").getAsString());
            if (!"https".equals(url.getScheme()) || !"github.com".equals(url.getAuthority())
                    || !expected.getPath().equals(url.getPath()) || url.getQuery() != null || url.getFragment() != null) continue;
            var digest = asset.get("digest");
            return Optional.of(new Asset(version, url, digest == null || digest.isJsonNull()
                    ? null : digest.getAsString(), platform));
        }
        return Optional.empty();
    }

    private static boolean newer(String latest, String current) {
        var a = VERSION.matcher(latest);
        var b = VERSION.matcher(current);
        if (!a.matches() || !b.matches()) return false;
        for (int i = 1; i <= 3; i++) {
            String left = a.group(i);
            String right = b.group(i);
            int comparison = Integer.compare(left.length(), right.length());
            if (comparison == 0) comparison = left.compareTo(right);
            if (comparison != 0) return comparison > 0;
        }
        return false;
    }

    public static void download(Asset asset, Path destination) throws IOException, InterruptedException {
        Path directory = destination.toAbsolutePath().getParent();
        Files.createDirectories(directory);
        Path temporary = Files.createTempFile(directory, ".checkhacks-", ".tmp");
        try {
            HttpResponse<InputStream> response = HTTP.send(request(asset.url()).build(), HttpResponse.BodyHandlers.ofInputStream());
            MessageDigest digest = sha256();
            try (DigestInputStream body = new DigestInputStream(response.body(), digest)) {
                requireSuccess(response.statusCode());
                Files.copy(body, temporary, StandardCopyOption.REPLACE_EXISTING);
            }
            String actual = "sha256:" + HexFormat.of().formatHex(digest.digest());
            if (asset.digest() != null && !actual.equalsIgnoreCase(asset.digest())) {
                throw new IOException("The release asset checksum did not match.");
            }
            try (JarFile jar = new JarFile(temporary.toFile())) {
                if (jar.getJarEntry(asset.platform().descriptor) == null) {
                    throw new IOException("The release asset is for a different platform.");
                }
            }
            replace(temporary, destination);
        } finally {
            Files.deleteIfExists(temporary);
        }
    }

    public static void replace(Path from, Path to) throws IOException {
        try {
            Files.move(from, to, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
        } catch (AtomicMoveNotSupportedException ignored) {
            Files.move(from, to, StandardCopyOption.REPLACE_EXISTING);
        }
    }

    private static MessageDigest sha256() {
        try {
            return MessageDigest.getInstance("SHA-256");
        } catch (NoSuchAlgorithmException error) {
            throw new IllegalStateException(error);
        }
    }

    private static HttpRequest.Builder request(URI url) {
        return HttpRequest.newBuilder(url).timeout(Duration.ofSeconds(30)).header("User-Agent", "CheckHacks");
    }

    private static void requireSuccess(int status) throws IOException {
        if (status < 200 || status >= 300) throw new IOException("GitHub returned HTTP " + status);
    }
}
