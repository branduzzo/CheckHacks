package me.branduzzo.checkHacks.utils;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.HexFormat;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

public final class LobFileUpload {

    private static final URI ENDPOINT = URI.create("https://lobfile.com/api/v3/upload");
    private static final HttpClient CLIENT = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(10)).build();

    private LobFileUpload() {}

    public static CompletableFuture<String> upload(String apiKey, byte[] pack, byte[] hash) {
        String boundary = UUID.randomUUID().toString();
        String sha1 = HexFormat.of().formatHex(hash);
        String header = "--" + boundary + "\r\n"
                + "Content-Disposition: form-data; name=\"sha_1\"\r\n\r\n" + sha1 + "\r\n"
                + "--" + boundary + "\r\n"
                + "Content-Disposition: form-data; name=\"file\"; filename=\"bypass-pack.zip\"\r\n"
                + "Content-Type: application/zip\r\n\r\n";
        String footer = "\r\n--" + boundary + "--\r\n";
        HttpRequest request = HttpRequest.newBuilder(ENDPOINT)
                .timeout(Duration.ofSeconds(30))
                .header("X-API-Key", apiKey)
                .header("Content-Type", "multipart/form-data; boundary=" + boundary)
                .POST(HttpRequest.BodyPublishers.ofByteArrays(java.util.List.of(
                        header.getBytes(StandardCharsets.UTF_8), pack, footer.getBytes(StandardCharsets.UTF_8))))
                .build();
        return CLIENT.sendAsync(request, HttpResponse.BodyHandlers.ofString())
                .thenApply(response -> parseResponse(response.statusCode(), response.body(), sha1));
    }

    static String parseResponse(int status, String body, String sha1) {
        if (status < 200 || status >= 300) throw new IllegalStateException("LobFile returned HTTP " + status);
        JsonObject response = JsonParser.parseString(body).getAsJsonObject();
        if (!response.has("success") || !response.get("success").getAsBoolean()
                || !response.has("sha_1") || !sha1.equalsIgnoreCase(response.get("sha_1").getAsString())
                || !response.has("url")) {
            throw new IllegalStateException("LobFile did not confirm the uploaded pack");
        }
        URI url = URI.create(response.get("url").getAsString());
        if (!"https".equalsIgnoreCase(url.getScheme()) || !"lobfile.com".equalsIgnoreCase(url.getHost())
                || url.getUserInfo() != null || url.getFragment() != null) {
            throw new IllegalStateException("LobFile returned an invalid download URL");
        }
        return url.toString();
    }
}
