package dev.discmaker.client;

import dev.discmaker.core.DiscNames;
import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.UUID;
import java.util.stream.Stream;

/**
 * The pipeline, run on a background thread: get the audio (yt-dlp from a link or a search,
 * or a file from this PC), compress it with ffmpeg until it fits the size limit, upload it to a
 * file host, build the two server commands.
 */
public final class DiscJob {

    public enum State { IDLE, RUNNING, DONE, FAILED, CANCELLED }

    /**
     * @param server   the server the file was made for (Library key)
     * @param videoId  Library key: YouTube id, "file-<hash>" for a file from this PC, null for other links
     * @param cached   true = the server already has the file, only /customdisc create is needed
     * @param source   what the player entered (link or file path), to make the file again if the server lost it
     */
    public record Disc(String title, String fileName, String url, double sizeMb, int bitrate, int durationSec,
                       String server, String videoId, boolean cached, String source) {
        public String downloadCommand() {
            if (DiscSettings.music()) return "music upload " + url + " " + title;
            return "cd download \"" + url + "\" " + fileName;
        }

        public String createCommand() {
            return "customdisc create " + fileName + " \"" + title + "\"";
        }
    }

    public static volatile State state = State.IDLE;
    public static volatile String stage = "";
    /** 0..1, or negative when unknown. */
    public static volatile double progress = -1;
    public static volatile String error = "";
    /** Code of the last error, null when none. */
    public static volatile DiscError.Code errorCode;
    public static volatile Disc last;
    /** Newest first. */
    public static final List<Disc> history = new ArrayList<>();

    /** YouTube title found by a name search, for the menu; empty otherwise. */
    public static volatile String found = "";

    private static volatile boolean cancelled;
    private static Thread thread;

    private DiscJob() {
    }

    /** Call on the client thread. force = ignore the library and make the file again. */
    public static synchronized boolean start(String url, String title, int copies, boolean force) {
        if (state == State.RUNNING) return false;
        String server = Library.currentServer();
        cancelled = false;
        found = "";
        error = "";
        errorCode = null;
        progress = -1;
        stage = "Подготовка...";
        state = State.RUNNING;
        thread = new Thread(() -> runSafe(url.trim(), DiscNames.quoteSafe(title), copies, force, server), "DiscMaker-job");
        thread.setDaemon(true);
        thread.start();
        return true;
    }

    public static void cancel() {
        if (state != State.RUNNING) return;
        cancelled = true;
        stage = "Отмена...";
        Proc.killCurrent();
        if (thread != null) thread.interrupt();
    }

    private static void runSafe(String url, String title, int copies, boolean force, String server) {
        Path tmp = DiscSettings.dir().resolve("tmp").resolve(UUID.randomUUID().toString().substring(0, 8));
        try {
            Disc d = run(url, title, tmp, force, server);
            synchronized (history) {
                history.addFirst(d);
                while (history.size() > 10) history.removeLast();
            }
            last = d;
            state = State.DONE;
            stage = "Готово!";
            progress = 1;
            String what = (found.isEmpty() ? "" : "Найдено: " + found + ". ")
                    + (d.cached() ? "«" + title + "» — эта песня уже на сервере, скачивать не нужно"
                    : "«" + title + "» готова");
            if (DiscSettings.autoSend) {
                notifyChat(Component.literal("[Пластинки] " + what + (d.cached() ? "" : " — отправляю команды на сервер..."))
                        .withStyle(ChatFormatting.GREEN));
                Minecraft.getInstance().execute(() -> AutoSender.begin(d, copies));
            } else {
                notifyChat(Component.literal("[Пластинки] " + what + " — нажмите Нум 9, чтобы отправить команды")
                        .withStyle(ChatFormatting.GREEN));
            }
        } catch (Throwable e) {
            if (cancelled) {
                state = State.CANCELLED;
                stage = "Отменено";
            } else {
                DiscMakerClient.LOG.warn("Disc job failed", e);
                DiscError de = e instanceof DiscError d ? d
                        : new DiscError(DiscError.Code.DM_901, e.getMessage() == null ? e.toString() : e.getMessage(), e);
                error = de.getMessage();
                errorCode = de.code;
                state = State.FAILED;
                stage = "Ошибка";
                notifyError(de.code, de.detail);
            }
        } finally {
            deleteTree(tmp);
        }
    }

    private static Disc run(String url, String title, Path tmp, boolean force, String server) throws Exception {
        Files.createDirectories(tmp);
        String source = url;

        Path local = localFile(url);
        if (local != null) return fromFile(local, title, tmp, force, server, source);
        if (looksLikePath(url)) throw new DiscError(DiscError.Code.DM_601, url);

        // /music downloads Yandex Music tracks itself: the mod only finds the track
        if (DiscSettings.music()) {
            if (Yandex.isTrackLink(url)) return yandexDisc(url, title, 0, server, source);
            if (DiscNames.isSearch(url)) {
                if (useYandex()) return yandexSearch(url, title, server, source);
                if (DiscSettings.source.equals("auto")) {
                    try {
                        return fromYoutube(url, title, tmp, force, server, source);
                    } catch (DiscError e) {
                        checkCancel();
                        DiscMakerClient.LOG.warn("YouTube failed ({}), searching Yandex Music", e.getMessage());
                        return yandexSearch(url, title, server, source);
                    }
                }
            }
        }
        return fromYoutube(url, title, tmp, force, server, source);
    }

    /** auto: Yandex Music when YouTube does not answer or the player is in Russia. */
    private static boolean useYandex() throws InterruptedException {
        if (DiscSettings.source.equals("yandex")) return true;
        if (!DiscSettings.source.equals("auto")) return false;
        Region.checkAsync();
        for (int i = 0; i < 40 && (Region.youtube == Region.Youtube.CHECKING || Region.youtube == Region.Youtube.UNKNOWN); i++) {
            checkCancel();
            stage = "Проверяю, работает ли YouTube...";
            Thread.sleep(500);
        }
        return Region.youtube == Region.Youtube.UNREACHABLE || Region.likelyRussia();
    }

    private static Disc yandexSearch(String query, String title, String server, String source) throws Exception {
        stage = "[1/2] Ищу на Яндекс Музыке: " + query;
        progress = -1;
        Yandex.Track t = Yandex.search(query);
        if (t == null) throw new DiscError(DiscError.Code.DM_206, "«" + query + "» на Яндекс Музыке");
        found = t.name() + " (Яндекс Музыка)";
        return yandexDisc(t.link(), title, t.durationSec(), server, source);
    }

    /** No file: the plugin downloads the track by its Yandex Music link. */
    private static Disc yandexDisc(String link, String title, int durationSec, String server, String source) {
        stage = "[2/2] Трек найден, отправляю серверу";
        return new Disc(title, "yandex-" + Yandex.trackId(link), link, 0, 0, durationSec, server, null, false, source);
    }

    private static Disc fromYoutube(String url, String title, Path tmp, boolean force, String server, String source)
            throws Exception {
        // a song the server already has: nothing to download or upload
        Disc cached = force ? null : fromLibrary(server, DiscNames.youtubeId(url), title, source);
        if (cached != null) return cached;

        List<String> ytdlp = Tools.ytdlp(s -> stage = s);
        checkCancel();
        if (DiscNames.isSearch(url)) {
            url = search(ytdlp, url);
            cached = force ? null : fromLibrary(server, DiscNames.youtubeId(url), title, source);
            if (cached != null) return cached;
        }
        String ffmpeg = Tools.ffmpeg(s -> stage = s);
        checkCancel();
        url = DiscNames.normalizeYoutubeUrl(url);
        String videoId = DiscNames.youtubeId(url);

        // [1/4] download. YouTube randomly answers 403. Every attempt extracts fresh links,
        // later attempts also ask YouTube as other player clients and over IPv4,
        // and when one yt-dlp keeps failing the other installed ones (and yt-dlp.exe) are tried.
        Path src = null;
        Proc.Result r = null;
        List<List<String>> backends = new ArrayList<>();
        backends.add(ytdlp);
        boolean fallbacksAdded = false;
        backendLoop:
        for (int bi = 0; bi < backends.size(); bi++) {
            List<String> backend = backends.get(bi);
            for (int attempt = 1; attempt <= PLAYER_CLIENTS.length; attempt++) {
                checkCancel();
                stage = "[1/4] Скачивание аудио..." + (attempt > 1 || bi > 0
                        ? " (попытка " + (bi * PLAYER_CLIENTS.length + attempt) + ")" : "");
                progress = 0;
                clearDir(tmp);
                r = Proc.run(ytdlpCommand(backend, ffmpeg, url, tmp, attempt), line -> {
                    if (line.startsWith("PCT=")) {
                        try {
                            progress = Double.parseDouble(line.substring(4).replace("%", "").trim()) / 100.0;
                        } catch (NumberFormatException ignored) {
                            // "N/A" etc.
                        }
                    }
                }, 15 * 60);
                checkCancel();
                try (Stream<Path> files = Files.list(tmp)) {
                    src = files.filter(p -> p.getFileName().toString().startsWith("src.")
                            && !p.getFileName().toString().endsWith(".part")).findFirst().orElse(null);
                }
                if (r.exit() == 0 && src != null && Files.size(src) > 1024) break backendLoop;
                src = null;
                DiscMakerClient.LOG.warn("yt-dlp attempt {} with {} failed: {}", attempt, backend, lastError(r.output()));
                if (!isRetryable(r.output())) break backendLoop;
                // no connection to YouTube at all (blocked region): other clients will not help, fail fast
                if (attempt >= 2 && DiscError.looksLikeNoConnection(lastError(r.output()).toLowerCase())
                        && DiscSettings.proxy.isEmpty()) break backendLoop;
                Thread.sleep(1500L * attempt);
            }
            if (!fallbacksAdded) {
                fallbacksAdded = true;
                stage = "[1/4] Пробую другую версию yt-dlp...";
                backends.addAll(Tools.ytdlpFallbacks(ytdlp, s -> stage = s));
            }
        }
        if (src == null && isAgeRestricted(r.output()) && videoId != null) {
            // 18+ videos need a signed-in account; the same song is almost always uploaded again
            // without the age gate, so another upload of it is found and downloaded instead
            src = ageFallback(ytdlp, ffmpeg, videoId, tmp);
        }
        if (src == null) throw new DiscError(DiscError.classifyYoutube(lastError(r.output()) + "\n" + r.output()),
                lastError(r.output()));
        return convertAndUpload(src, ffmpeg, title, tmp, server, videoId, source);
    }

    /** A file from this PC: no YouTube, straight to ffmpeg. */
    private static Disc fromFile(Path file, String title, Path tmp, boolean force, String server, String source)
            throws Exception {
        stage = "[1/4] Файл с ПК: " + file.getFileName();
        progress = -1;
        String key = "file-" + fileHash(file);
        Disc cached = force ? null : fromLibrary(server, key, title, source);
        if (cached != null) return cached;
        String ffmpeg = Tools.ffmpeg(s -> stage = s);
        checkCancel();
        return convertAndUpload(file, ffmpeg, title, tmp, server, key, source);
    }

    private static Disc convertAndUpload(Path src, String ffmpeg, String title, Path tmp, String server, String key,
                                         String source) throws Exception {
        long maxBytes = DiscSettings.maxSizeMb * 1024L * 1024L;
        String fileName = DiscNames.randomFileName();

        // [2/4] convert
        progress = -1;
        stage = "[2/4] Определяю длительность...";
        Proc.Result probe = Proc.run(List.of(ffmpeg, "-hide_banner", "-i", src.toString()), null, 60);
        double duration = DiscNames.parseFfmpegDuration(probe.output());
        int bitrate = DiscNames.pickBitrate(duration, maxBytes);
        Path mp3 = tmp.resolve("out.mp3");
        while (true) {
            checkCancel();
            stage = "[2/4] Конвертация в MP3, " + bitrate + " кбит/с (" + formatTime(duration) + ")...";
            encode(ffmpeg, src, mp3, bitrate);
            if (Files.size(mp3) < 1024) throw new DiscError(DiscError.Code.DM_301, "получился пустой MP3 — в файле нет звука?");
            if (Files.size(mp3) <= maxBytes) break;
            int lower = DiscNames.lowerBitrate(bitrate);
            if (lower < 0) throw new DiscError(DiscError.Code.DM_302, formatTime(duration) + ", лимит "
                    + DiscSettings.maxSizeMb + " МБ");
            bitrate = lower;
        }
        long size = Files.size(mp3);
        checkCancel();

        // [3/4] upload
        String link = Hosts.upload(mp3, fileName, st -> stage = st, DiscJob::checkCancel);

        // [4/4] commands
        return new Disc(title, fileName, link, size / 1048576.0, bitrate, (int) duration, server, key, false, source);
    }

    private static Disc fromLibrary(String server, String videoId, String title, String source) {
        // the /music plugin keeps its own library: a song is uploaded again only when ordered again
        if (DiscSettings.music()) return null;
        Library.Entry e = Library.get(server, videoId);
        if (e == null) return null;
        return new Disc(title, e.fileName(), e.url(), e.sizeMb(), e.bitrate(), e.durationSec(), server, videoId, true,
                source);
    }

    /** The input as an existing file on this PC (a path, "quoted path" or file:// link), else null. */
    static Path localFile(String input) {
        String s = input.trim();
        if (s.length() >= 2 && (s.startsWith("\"") && s.endsWith("\"") || s.startsWith("'") && s.endsWith("'"))) {
            s = s.substring(1, s.length() - 1).trim();
        }
        try {
            if (s.regionMatches(true, 0, "file:", 0, 5)) return Path.of(URI.create(s));
            if (!looksLikePath(s)) return null;
            Path p = Path.of(s);
            return Files.isRegularFile(p) ? p : null;
        } catch (Exception e) {
            return null;
        }
    }

    /** C:\..., \\server\..., /home/..., ~/... */
    static boolean looksLikePath(String input) {
        String s = input.trim().replace("\"", "");
        return s.matches("(?i)^[a-z]:[\\\\/].*") || s.startsWith("\\\\") || s.startsWith("/") || s.startsWith("~/")
                || s.regionMatches(true, 0, "file:", 0, 5);
    }

    /** Library key of a local file: same bytes = same song, whatever the file is called. */
    private static String fileHash(Path file) throws Exception {
        java.security.MessageDigest md = java.security.MessageDigest.getInstance("SHA-256");
        try (java.io.InputStream in = Files.newInputStream(file)) {
            byte[] buf = new byte[1 << 16];
            int n;
            while ((n = in.read(buf)) > 0) md.update(buf, 0, n);
        } catch (java.io.IOException e) {
            throw new DiscError(DiscError.Code.DM_601, file + ": " + e.getMessage(), e);
        }
        return java.util.HexFormat.of().formatHex(md.digest()).substring(0, 16);
    }

    static boolean isAgeRestricted(String output) {
        String o = output.toLowerCase();
        return o.contains("confirm your age") || o.contains("age-restricted") || o.contains("age restricted")
                || o.contains("inappropriate for some users");
    }

    /**
     * The video is 18+: takes its title from YouTube's oEmbed (works without signing in), searches for it
     * and downloads the first other upload of about the same length. Returns null when none works.
     */
    private static Path ageFallback(List<String> ytdlp, String ffmpeg, String videoId, Path tmp) throws Exception {
        stage = "[1/4] Видео 18+, ищу другую загрузку этой песни...";
        progress = -1;
        String query = null;
        try {
            HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(15)).build();
            HttpResponse<String> resp = http.send(HttpRequest.newBuilder(URI.create(
                    "https://www.youtube.com/oembed?format=json&url=https://www.youtube.com/watch?v=" + videoId))
                    .timeout(Duration.ofSeconds(20)).GET().build(), HttpResponse.BodyHandlers.ofString());
            java.util.regex.Matcher m = java.util.regex.Pattern.compile("\"title\"\\s*:\\s*\"((?:[^\"\\\\]|\\\\.)*)\"")
                    .matcher(resp.body() == null ? "" : resp.body());
            if (resp.statusCode() == 200 && m.find()) query = unescapeJson(m.group(1));
        } catch (Exception e) {
            DiscMakerClient.LOG.warn("oEmbed lookup for {} failed", videoId, e);
        }
        if (query == null || query.isBlank()) return null;
        checkCancel();

        List<String> cmd = new ArrayList<>(ytdlp);
        cmd.addAll(proxyArgs());
        cmd.addAll(List.of("--flat-playlist", "--no-warnings", "--no-cache-dir",
                "--print", "%(id)s|%(duration)s|%(title)s", "ytsearch12:" + query));
        Proc.Result r = Proc.run(cmd, null, 90);
        checkCancel();
        record Hit(String id, double dur, String title) { }
        List<Hit> hits = new ArrayList<>();
        double origDur = -1;
        for (String line : r.output().split("\\R")) {
            String[] p = line.trim().split("\\|", 3);
            if (p.length < 3 || !p[0].matches("[A-Za-z0-9_-]{11}")) continue;
            double d;
            try {
                d = Double.parseDouble(p[1]);
            } catch (NumberFormatException e) {
                d = -1;
            }
            if (p[0].equals(videoId)) origDur = d;
            else hits.add(new Hit(p[0], d, p[2].trim()));
        }
        // same length as the original (when it is known), and never hours-long "10 hours" versions
        final double od = origDur;
        List<Hit> good = new ArrayList<>(hits.stream().filter(h -> h.dur() > 0 && h.dur() <= 20 * 60
                && (od <= 0 || Math.abs(h.dur() - od) <= Math.max(5, od * 0.15))).toList());
        if (od > 0) good.sort(Comparator.comparingDouble(h -> Math.abs(h.dur() - od)));
        DiscMakerClient.LOG.info("18+ fallback for {} ('{}', {} s): {} candidates", videoId, query, od, good.size());

        int tried = 0;
        for (Hit h : good) {
            if (tried >= 5) break;
            tried++;
            for (int attempt = 1; attempt <= 2; attempt++) {
                checkCancel();
                stage = "[1/4] Видео 18+, качаю другую загрузку: " + h.title() + "...";
                progress = 0;
                clearDir(tmp);
                Proc.Result dr = Proc.run(ytdlpCommand(ytdlp, ffmpeg, "https://www.youtube.com/watch?v=" + h.id(), tmp,
                        attempt), line -> {
                    if (line.startsWith("PCT=")) {
                        try {
                            progress = Double.parseDouble(line.substring(4).replace("%", "").trim()) / 100.0;
                        } catch (NumberFormatException ignored) {
                            // "N/A" etc.
                        }
                    }
                }, 15 * 60);
                Path got;
                try (Stream<Path> files = Files.list(tmp)) {
                    got = files.filter(p -> p.getFileName().toString().startsWith("src.")
                            && !p.getFileName().toString().endsWith(".part")).findFirst().orElse(null);
                }
                if (dr.exit() == 0 && got != null && Files.size(got) > 1024) {
                    found = h.title() + " (оригинал 18+, взята другая загрузка)";
                    return got;
                }
                DiscMakerClient.LOG.warn("18+ fallback {} failed: {}", h.id(), lastError(dr.output()));
                if (isAgeRestricted(dr.output()) || !isRetryable(dr.output())) break;
            }
        }
        return null;
    }

    private static String unescapeJson(String s) {
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c != '\\' || i + 1 >= s.length()) {
                b.append(c);
                continue;
            }
            char n = s.charAt(++i);
            switch (n) {
                case 'u' -> {
                    if (i + 4 < s.length()) {
                        b.append((char) Integer.parseInt(s.substring(i + 1, i + 5), 16));
                        i += 4;
                    }
                }
                case 'n', 'r', 't' -> b.append(' ');
                default -> b.append(n);
            }
        }
        return b.toString();
    }

    /** "Wham Last Christmas" -> the first YouTube result's link; sets {@link #found}. */
    private static String search(List<String> ytdlp, String query) throws Exception {
        stage = "[0/4] Ищу на YouTube: " + query + "...";
        progress = -1;
        List<String> cmd = new ArrayList<>(ytdlp);
        cmd.addAll(proxyArgs());
        cmd.addAll(List.of("--flat-playlist", "--no-warnings", "--no-cache-dir", "--print", "%(id)s %(title)s",
                "ytsearch1:" + query));
        Proc.Result r = Proc.run(cmd, null, 90);
        checkCancel();
        for (String line : r.output().split("\\R")) {
            String l = line.trim();
            // "<11-char id> <title>"
            if (l.length() > 12 && l.charAt(11) == ' ' && l.substring(0, 11).matches("[A-Za-z0-9_-]{11}")) {
                String[] p = {l.substring(0, 11), l.substring(12)};
                found = p[1].trim();
                stage = "[0/4] Найдено: " + found;
                return "https://www.youtube.com/watch?v=" + p[0];
            }
        }
        if (r.exit() != 0) {
            DiscError.Code c = DiscError.classifyYoutube(r.output());
            throw new DiscError(c == DiscError.Code.DM_299 ? DiscError.Code.DM_201 : c, "поиск: " + lastError(r.output()));
        }
        throw new DiscError(DiscError.Code.DM_206, "«" + query + "»");
    }

    private static void encode(String ffmpeg, Path src, Path dst, int bitrate) throws Exception {
        List<String> cmd = new ArrayList<>(List.of(ffmpeg, "-y", "-hide_banner", "-loglevel", "error",
                "-i", src.toString(), "-vn", "-codec:a", "libmp3lame", "-b:a", bitrate + "k"));
        // every disc at the same loudness (EBU R128); loudnorm resamples to 192 kHz, so the rate is set below
        if (DiscSettings.normalize) cmd.addAll(List.of("-af", "loudnorm=I=-14:TP=-1.5:LRA=11"));
        // at low bitrates mono and a lower sample rate sound noticeably better
        if (bitrate <= 64) cmd.addAll(List.of("-ac", "1"));
        if (bitrate <= 32) cmd.addAll(List.of("-ar", "22050"));
        else if (DiscSettings.normalize) cmd.addAll(List.of("-ar", "44100"));
        cmd.add(dst.toString());
        Proc.Result r = Proc.run(cmd, null, 10 * 60);
        if (r.exit() != 0 || !Files.exists(dst)) throw new DiscError(DiscError.Code.DM_301, lastError(r.output()));
    }

    /** yt-dlp player clients per attempt; null = yt-dlp's own default. */
    // android_vr and visionos work even without the challenge solver script (checked 2026-12-14);
    // the last set needs the solver (yt-dlp-ejs) and helps when it is installed
    private static final String[] PLAYER_CLIENTS = {null, "android_vr", "visionos", "android_vr,visionos,tv_simply,web_safari"};

    private static List<String> ytdlpCommand(List<String> backend, String ffmpeg, String url, Path tmp, int attempt) {
        List<String> cmd = new ArrayList<>(backend);
        cmd.addAll(List.of("--no-playlist", "-f", "bestaudio/best", "--newline", "--no-part",
                "--no-cache-dir", "--retries", "10", "--fragment-retries", "10", "--extractor-retries", "3",
                "--socket-timeout", "30",
                "--progress-template", "download:PCT=%(progress._percent_str)s",
                "--ffmpeg-location", ffmpeg));
        // without a JS runtime yt-dlp gets fewer formats and YouTube answers 403 more often
        String jsRuntime = Tools.jsRuntime();
        if (jsRuntime != null) cmd.addAll(List.of("--js-runtimes", jsRuntime));
        String client = PLAYER_CLIENTS[(attempt - 1) % PLAYER_CLIENTS.length];
        if (client != null) cmd.addAll(List.of("--extractor-args", "youtube:player_client=" + client));
        // YouTube blocks IPv6 ranges more often than IPv4
        if (attempt > 1) cmd.add("--force-ipv4");
        if (!DiscSettings.cookiesBrowser.isEmpty()) cmd.addAll(List.of("--cookies-from-browser", DiscSettings.cookiesBrowser));
        cmd.addAll(proxyArgs());
        cmd.addAll(DiscSettings.ytdlpArgs());
        cmd.addAll(List.of("-o", tmp.resolve("src.%(ext)s").toString(), url));
        return cmd;
    }

    static List<String> proxyArgs() {
        return DiscSettings.proxy.isEmpty() ? List.of() : List.of("--proxy", DiscSettings.proxy);
    }

    /** Everything is retried (other player clients often work) except errors no attempt can fix. */
    private static boolean isRetryable(String output) {
        String o = output.toLowerCase();
        // 18+ needs an account: no player client or other yt-dlp helps, only the fallback below (or cookies)
        if (isAgeRestricted(output) && DiscSettings.cookiesBrowser.isEmpty()) return false;
        return !(o.contains("private video") || o.contains("has been removed") || o.contains("copyright")
                || o.contains("unsupported url") || o.contains("is not a valid url") || o.contains("does not exist")
                || o.contains("members-only") || o.contains("premieres in") || o.contains("this live event will begin"));
    }

    private static void clearDir(Path dir) throws Exception {
        try (Stream<Path> files = Files.list(dir)) {
            for (Path p : files.toList()) Files.deleteIfExists(p);
        }
    }

    private static void checkCancel() throws InterruptedException {
        if (cancelled) throw new InterruptedException("cancelled");
    }

    private static String lastError(String output) {
        String[] lines = output.split("\\R");
        for (int i = lines.length - 1; i >= 0; i--) {
            String l = lines[i].trim();
            if (l.startsWith("ERROR:")) return l.substring(6).trim();
        }
        for (int i = lines.length - 1; i >= 0; i--) {
            String l = lines[i].trim();
            if (!l.isEmpty() && !l.startsWith("PCT=")) return l.length() > 200 ? l.substring(0, 200) + "..." : l;
        }
        return "неизвестная ошибка";
    }

    static String formatTime(double sec) {
        if (sec <= 0) return "длительность неизвестна";
        int s = (int) Math.round(sec);
        return s / 60 + ":" + String.format("%02d", s % 60);
    }

    /** "[Пластинки] DM-201: YouTube недоступен (detail)" + a grey line with what to do. */
    static void notifyError(DiscError.Code code, String detail) {
        String d = detail == null || detail.isBlank() ? "" : " (" + (detail.length() > 180 ? detail.substring(0, 180) + "..." : detail) + ")";
        notifyChat(Component.literal("[Пластинки] " + code.id() + ": " + code.title + d).withStyle(ChatFormatting.RED)
                .append(Component.literal("\n  Что делать: " + code.hint).withStyle(ChatFormatting.GRAY)));
    }

    private static void notifyChat(Component msg) {
        Minecraft mc = Minecraft.getInstance();
        mc.execute(() -> {
            if (mc.player != null) mc.player.sendSystemMessage(msg);
        });
    }

    private static void deleteTree(Path dir) {
        if (!Files.exists(dir)) return;
        try (Stream<Path> walk = Files.walk(dir)) {
            walk.sorted(Comparator.reverseOrder()).forEach(p -> {
                try {
                    Files.deleteIfExists(p);
                } catch (Exception ignored) {
                    // file still locked; it is removed on the next start
                }
            });
        } catch (Exception ignored) {
            // nothing to do
        }
    }

    /** Removes the disc's temporary Filebin copy once the server has the file. */
    public static void deleteFromFilebin(Disc d) {
        Hosts.deleteFromFilebin(d.url());
    }

    static void cleanupOldTemp() {
        deleteTree(DiscSettings.dir().resolve("tmp"));
    }
}
