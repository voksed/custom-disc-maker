package dev.discmaker.client;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Warns players in Russia that YouTube is throttled or blocked there. Both facts come from YouTube
 * itself, asked once per game: whether its main page answers at all, and which country it serves
 * the page for ("INNERTUBE_CONTEXT_GL", picked by YouTube from the IP address). No other service is asked.
 * YouTube answers "US" for countries without their own YouTube version (e.g. Uzbekistan), which is fine:
 * only "RU" matters here.
 */
final class Region {

    enum Youtube { UNKNOWN, CHECKING, OK, UNREACHABLE }

    private static final Pattern GL = Pattern.compile("\"(?:INNERTUBE_CONTEXT_GL|GL)\"\\s*:\\s*\"([A-Z]{2})\"");

    static volatile Youtube youtube = Youtube.UNKNOWN;
    /** Country YouTube detected, "" while unknown. */
    static volatile String country = "";
    static volatile long checkedMs;

    private Region() {
    }

    static boolean likelyRussia() {
        return "RU".equals(country);
    }

    /** Asks YouTube in the background, once (again only after a failure, at most every 2 minutes). */
    static void checkAsync() {
        if (youtube == Youtube.CHECKING || youtube == Youtube.OK) return;
        if (youtube == Youtube.UNREACHABLE && System.currentTimeMillis() - checkedMs < 120_000) return;
        youtube = Youtube.CHECKING;
        Thread t = new Thread(() -> {
            boolean ok = false;
            try {
                HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(8))
                        .followRedirects(HttpClient.Redirect.NORMAL).build();
                HttpResponse<String> r = http.send(HttpRequest.newBuilder(URI.create("https://www.youtube.com/"))
                        .timeout(Duration.ofSeconds(15))
                        // skips the EU cookie consent page, which has no country in it
                        .header("Cookie", "SOCS=CAI")
                        .header("User-Agent", "Mozilla/5.0 (Windows NT 10.0; Win64; x64)")
                        .GET().build(), HttpResponse.BodyHandlers.ofString());
                ok = r.statusCode() / 100 == 2;
                Matcher m = GL.matcher(r.body() == null ? "" : r.body());
                if (m.find()) country = m.group(1);
                DiscMakerClient.LOG.info("YouTube check: HTTP {}, country {}", r.statusCode(), country.isEmpty() ? "?" : country);
            } catch (Exception e) {
                DiscMakerClient.LOG.info("YouTube check failed: {}", e.toString());
            }
            checkedMs = System.currentTimeMillis();
            youtube = ok ? Youtube.OK : Youtube.UNREACHABLE;
        }, "DiscMaker-ytcheck");
        t.setDaemon(true);
        t.start();
    }

    /** The notice for the menu, or null when nothing needs saying. */
    static String notice() {
        if (!DiscSettings.proxy.isEmpty()) return null;
        if (DiscSettings.music() && !DiscSettings.source.equals("youtube") && (youtube == Youtube.UNREACHABLE || likelyRussia())) {
            return DiscSettings.regionNoticeHidden ? null
                    : "YouTube здесь не работает или тормозит, поэтому песни по названию ищутся на Яндекс Музыке. "
                    + "Ссылки на Яндекс Музыку тоже можно вставлять.";
        }
        if (youtube == Youtube.UNREACHABLE) {
            return "⚠ YouTube не отвечает с этого компьютера. Ссылки и поиск, скорее всего, не сработают: "
                    + "загрузите файл с ПК (📁 или перетащите файл в окно) или укажите proxy в настройках (код DM-201).";
        }
        if (likelyRussia() && !DiscSettings.regionNoticeHidden) {
            return "⚠ Похоже, вы в России: YouTube там замедлен и может не скачиваться. Если загрузка падает — "
                    + "используйте файл с ПК (📁) или proxy для yt-dlp в настройках (код DM-201). Клик — скрыть.";
        }
        return null;
    }
}
