package dev.discmaker.client;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Yandex Music for players where YouTube does not work (Russia). The /music plugin downloads
 * Yandex Music track links itself, so the mod only finds the track: nothing is downloaded or uploaded.
 * The search works without an account.
 */
final class Yandex {

    private static final Pattern TRACK = Pattern.compile(
            "(?i)^https?://music\\.yandex\\.[a-z]{2,3}/(?:album/\\d+/)?track/(\\d+)");

    /** A found track: link for /music upload, "Artist - Title", length. */
    record Track(String link, String name, int durationSec) {
    }

    private Yandex() {
    }

    static boolean isTrackLink(String s) {
        return TRACK.matcher(s.trim()).find();
    }

    static String trackId(String link) {
        Matcher m = TRACK.matcher(link.trim());
        return m.find() ? m.group(1) : null;
    }

    /** The first available track for a song name, or null when nothing is found. */
    static Track search(String query) throws Exception {
        String url = "https://api.music.yandex.net/search?type=track&page=0&text="
                + URLEncoder.encode(query.trim(), StandardCharsets.UTF_8);
        HttpResponse<String> r;
        try {
            r = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(15)).build()
                    .send(HttpRequest.newBuilder(URI.create(url)).timeout(Duration.ofSeconds(30))
                            .header("User-Agent", "Mozilla/5.0").GET().build(), HttpResponse.BodyHandlers.ofString());
        } catch (java.io.IOException e) {
            throw new DiscError(DiscError.Code.DM_209, e.toString(), e);
        }
        if (r.statusCode() / 100 != 2) {
            throw new DiscError(DiscError.Code.DM_209, "HTTP " + r.statusCode());
        }
        return firstTrack(r.body());
    }

    /** Parses the search reply; package-private for tests. */
    static Track firstTrack(String json) {
        JsonObject result = JsonParser.parseString(json).getAsJsonObject().getAsJsonObject("result");
        if (result == null || !result.has("tracks")) return null;
        JsonArray list = result.getAsJsonObject("tracks").getAsJsonArray("results");
        for (JsonElement e : list) {
            JsonObject t = e.getAsJsonObject();
            if (t.has("available") && !t.get("available").getAsBoolean()) continue;
            JsonArray albums = t.getAsJsonArray("albums");
            if (albums == null || albums.isEmpty()) continue;
            StringBuilder artists = new StringBuilder();
            JsonArray a = t.getAsJsonArray("artists");
            if (a != null) {
                for (JsonElement x : a) {
                    if (!artists.isEmpty()) artists.append(", ");
                    artists.append(x.getAsJsonObject().get("name").getAsString());
                }
            }
            String title = t.get("title").getAsString();
            String link = "https://music.yandex.ru/album/" + albums.get(0).getAsJsonObject().get("id").getAsString()
                    + "/track/" + t.get("id").getAsString();
            int sec = t.has("durationMs") ? t.get("durationMs").getAsInt() / 1000 : 0;
            return new Track(link, artists.isEmpty() ? title : artists + " - " + title, sec);
        }
        return null;
    }
}
