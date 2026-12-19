package dev.discmaker.client;

import java.io.InputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.function.Consumer;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

/**
 * Finds yt-dlp and ffmpeg. Order: path from settings, file in config/discmaker, program on PATH,
 * the Python packages yt_dlp and imageio_ffmpeg. When none is found the mod downloads its own copy
 * into config/discmaker: yt-dlp from its official GitHub releases, ffmpeg from the imageio-ffmpeg
 * wheel on PyPI (a single ffmpeg binary, about 30 MB, for Windows, Linux and macOS).
 */
final class Tools {

    private static final String OS = System.getProperty("os.name", "").toLowerCase(Locale.ROOT);
    static final boolean WINDOWS = OS.contains("win");
    static final boolean MAC = OS.contains("mac");
    private static final String ARCH = System.getProperty("os.arch", "").toLowerCase(Locale.ROOT);
    private static final boolean ARM = ARCH.contains("aarch64") || ARCH.contains("arm");

    private static final String YTDLP_BASE = "https://github.com/yt-dlp/yt-dlp/releases/latest/download/";
    private static final long UPDATE_EVERY_MS = 24L * 3600 * 1000;

    private static List<String> ytdlp;
    private static String ffmpeg;
    private static String python;
    private static String jsRuntime;

    private Tools() {
    }

    static synchronized void reset() {
        ytdlp = null;
        ffmpeg = null;
        python = null;
        jsRuntime = null;
    }

    private static String exe(String name) {
        return WINDOWS ? name + ".exe" : name;
    }

    /** yt-dlp's release asset for this OS. */
    private static String ytdlpAsset() {
        if (WINDOWS) return ARCH.contains("86") && !ARCH.contains("64") ? "yt-dlp_x86.exe" : "yt-dlp.exe";
        if (MAC) return "yt-dlp_macos";
        return ARM ? "yt-dlp_linux_aarch64" : "yt-dlp_linux";
    }

    static Path localYtdlp() {
        return DiscSettings.dir().resolve(exe("yt-dlp"));
    }

    static synchronized String ffmpeg(Consumer<String> status) throws Exception {
        if (ffmpeg != null) return ffmpeg;
        status.accept("Ищу ffmpeg...");
        List<String> candidates = new ArrayList<>();
        if (!DiscSettings.ffmpeg.isEmpty()) candidates.add(DiscSettings.ffmpeg);
        candidates.add(DiscSettings.dir().resolve(exe("ffmpeg")).toString());
        candidates.add("ffmpeg");
        for (String c : candidates) {
            if (!c.equals("ffmpeg") && !Files.isRegularFile(Path.of(c))) continue;
            if (Proc.probe(List.of(c, "-hide_banner", "-version")) != null) return ffmpeg = c;
        }
        String py = python();
        if (py != null) {
            String out = Proc.probe(List.of(py, "-c", "import imageio_ffmpeg;print(imageio_ffmpeg.get_ffmpeg_exe())"));
            if (out != null) {
                String[] lines = out.split("\\R");
                String path = lines[lines.length - 1].trim();
                if (Files.isRegularFile(Path.of(path))) return ffmpeg = path;
            }
        }
        Path local = DiscSettings.dir().resolve(exe("ffmpeg"));
        try {
            downloadFfmpeg(local, status);
        } catch (DiscError e) {
            throw e;
        } catch (Exception e) {
            throw new DiscError(DiscError.Code.DM_101, e.toString(), e);
        }
        if (Proc.probe(List.of(local.toString(), "-hide_banner", "-version")) == null) {
            throw new DiscError(DiscError.Code.DM_101, "скачанный ffmpeg не запускается: " + local);
        }
        return ffmpeg = local.toString();
    }

    /** Takes the ffmpeg binary out of the newest imageio-ffmpeg wheel for this OS. */
    private static void downloadFfmpeg(Path local, Consumer<String> status) throws Exception {
        status.accept("Скачиваю ffmpeg (один раз, ~30 МБ)...");
        HttpClient http = client();
        HttpResponse<String> meta = http.send(HttpRequest.newBuilder(URI.create("https://pypi.org/pypi/imageio-ffmpeg/json"))
                .timeout(Duration.ofSeconds(30)).GET().build(), HttpResponse.BodyHandlers.ofString());
        if (meta.statusCode() != 200) throw new DiscError(DiscError.Code.DM_101, "PyPI HTTP " + meta.statusCode());
        // wheel tags as of 0.8.2: win_amd64, win_arm64, macosx_12_0_arm64, macosx_10_13_x86_64,
        // manylinux_2_28_x86_64, manylinux_2_28_aarch64 (version numbers in the tags change between releases)
        String platformTag = WINDOWS ? (ARM ? "win_arm64" : "win_amd64")
                : MAC ? (ARM ? "macosx_[0-9_]+_arm64" : "macosx_[0-9_]+_(?:x86_64|intel)")
                : (ARM ? "manylinux[0-9_]*_aarch64" : "manylinux[0-9_]*_x86_64");
        // "urls" of the latest release: ... "url": "https://files.pythonhosted.org/.../imageio_ffmpeg-X-py3-none-<tag>.whl"
        Matcher m = Pattern.compile("\"url\"\\s*:\\s*\"(https://[^\"]+-" + platformTag + "\\.whl)\"")
                .matcher(latestUrls(meta.body()));
        String wheel = null;
        while (m.find()) wheel = m.group(1);
        if (wheel == null) throw new DiscError(DiscError.Code.DM_101, "нет сборки ffmpeg для " + platformTag);
        HttpResponse<InputStream> resp = http.send(HttpRequest.newBuilder(URI.create(wheel))
                .timeout(Duration.ofMinutes(10)).GET().build(), HttpResponse.BodyHandlers.ofInputStream());
        if (resp.statusCode() != 200) throw new DiscError(DiscError.Code.DM_101, "PyPI HTTP " + resp.statusCode());
        Files.createDirectories(local.getParent());
        Path tmp = local.resolveSibling(local.getFileName() + ".part");
        boolean found = false;
        try (ZipInputStream zip = new ZipInputStream(resp.body())) {
            ZipEntry e;
            while ((e = zip.getNextEntry()) != null) {
                String n = e.getName();
                if (n.startsWith("imageio_ffmpeg/binaries/ffmpeg") && !e.isDirectory()) {
                    Files.copy(zip, tmp, StandardCopyOption.REPLACE_EXISTING);
                    found = true;
                    break;
                }
            }
        }
        if (!found) throw new DiscError(DiscError.Code.DM_101, "в архиве нет ffmpeg");
        Files.move(tmp, local, StandardCopyOption.REPLACE_EXISTING);
        if (!WINDOWS) local.toFile().setExecutable(true);
    }

    /** Only the "urls" part of PyPI's JSON: the files of the newest release. */
    private static String latestUrls(String json) {
        int i = json.lastIndexOf("\"urls\"");
        return i >= 0 ? json.substring(i) : json;
    }

    static synchronized List<String> ytdlp(Consumer<String> status) throws Exception {
        if (ytdlp != null) return ytdlp;
        status.accept("Ищу yt-dlp...");
        Path local = localYtdlp();
        if (!DiscSettings.ytdlp.isEmpty() && Proc.probe(List.of(DiscSettings.ytdlp, "--version")) != null) {
            return ytdlp = List.of(DiscSettings.ytdlp);
        }
        if (Files.isRegularFile(local) && Proc.probe(List.of(local.toString(), "--version")) != null) {
            selfUpdate(local, status);
            return ytdlp = List.of(local.toString());
        }
        if (Proc.probe(List.of("yt-dlp", "--version")) != null) return ytdlp = List.of("yt-dlp");
        String py = python();
        if (py != null && Proc.probe(List.of(py, "-m", "yt_dlp", "--version")) != null) {
            return ytdlp = List.of(py, "-m", "yt_dlp");
        }
        try {
            downloadYtdlp(local, status);
        } catch (Exception e) {
            throw new DiscError(DiscError.Code.DM_102, e.toString(), e);
        }
        if (Proc.probe(List.of(local.toString(), "--version")) == null) {
            throw new DiscError(DiscError.Code.DM_102, "скачанный yt-dlp не запускается: " + local);
        }
        DiscSettings.ytdlpUpdatedAt = System.currentTimeMillis();
        DiscSettings.save();
        return ytdlp = List.of(local.toString());
    }

    /**
     * YouTube changes often and old yt-dlp builds stop working, so the mod's own copy updates itself
     * once a day (yt-dlp -U). Failures are ignored: the old copy is still used.
     */
    private static void selfUpdate(Path local, Consumer<String> status) {
        if (System.currentTimeMillis() - DiscSettings.ytdlpUpdatedAt < UPDATE_EVERY_MS) return;
        status.accept("Обновляю yt-dlp...");
        try {
            Proc.Result r = Proc.run(List.of(local.toString(), "-U"), null, 120);
            DiscMakerClient.LOG.info("yt-dlp -U: exit {}, {}", r.exit(), r.output().trim().replaceAll("\\s+", " "));
        } catch (Exception e) {
            DiscMakerClient.LOG.warn("yt-dlp self-update failed", e);
        }
        DiscSettings.ytdlpUpdatedAt = System.currentTimeMillis();
        DiscSettings.save();
    }

    /**
     * Value for yt-dlp's --js-runtimes: "node" when Node.js is on PATH, "node:&lt;path&gt;" for a path
     * from settings or the default install folder; null when there is none (deno is used by yt-dlp itself).
     */
    static synchronized String jsRuntime() {
        if (jsRuntime != null) return jsRuntime.isEmpty() ? null : jsRuntime;
        jsRuntime = "";
        if (!DiscSettings.node.isEmpty()) {
            if (Proc.probe(List.of(DiscSettings.node, "--version")) != null) jsRuntime = "node:" + DiscSettings.node;
        } else if (Proc.probe(List.of("node", "--version")) != null) {
            jsRuntime = "node";
        } else if (WINDOWS) {
            Path def = Path.of(System.getenv().getOrDefault("ProgramFiles", "C:\\Program Files"), "nodejs", "node.exe");
            if (Files.isRegularFile(def) && Proc.probe(List.of(def.toString(), "--version")) != null) {
                jsRuntime = "node:" + def;
            }
        }
        return jsRuntime.isEmpty() ? null : jsRuntime;
    }

    /**
     * Other yt-dlp installations to try when the main one keeps failing: the settings path,
     * the mod's own yt-dlp (downloaded from GitHub if missing; the official build includes the
     * YouTube challenge solver), yt-dlp on PATH, the Python module.
     */
    static List<List<String>> ytdlpFallbacks(List<String> primary, Consumer<String> status) {
        List<List<String>> out = new ArrayList<>();
        Path local = localYtdlp();
        List<List<String>> candidates = new ArrayList<>();
        if (!DiscSettings.ytdlp.isEmpty()) candidates.add(List.of(DiscSettings.ytdlp));
        candidates.add(List.of(local.toString()));
        candidates.add(List.of("yt-dlp"));
        String py = python();
        if (py != null) candidates.add(List.of(py, "-m", "yt_dlp"));
        for (List<String> c : candidates) {
            if (c.equals(primary) || out.contains(c)) continue;
            if (c.getFirst().equals(local.toString()) && !Files.isRegularFile(local)) {
                try {
                    downloadYtdlp(local, status);
                } catch (Exception e) {
                    DiscMakerClient.LOG.warn("Could not download yt-dlp", e);
                    continue;
                }
            }
            List<String> probe = new ArrayList<>(c);
            probe.add("--version");
            if (Proc.probe(probe) != null) out.add(c);
        }
        return out;
    }

    private static HttpClient client() {
        return HttpClient.newBuilder().followRedirects(HttpClient.Redirect.ALWAYS)
                .connectTimeout(Duration.ofSeconds(20)).build();
    }

    private static void downloadYtdlp(Path local, Consumer<String> status) throws Exception {
        status.accept("Скачиваю yt-dlp с GitHub (один раз)...");
        HttpResponse<InputStream> resp = client().send(HttpRequest.newBuilder(URI.create(YTDLP_BASE + ytdlpAsset()))
                .timeout(Duration.ofMinutes(5)).GET().build(), HttpResponse.BodyHandlers.ofInputStream());
        if (resp.statusCode() != 200) throw new Exception("GitHub HTTP " + resp.statusCode());
        Files.createDirectories(local.getParent());
        Path tmp = local.resolveSibling(local.getFileName() + ".part");
        try (InputStream in = resp.body()) {
            Files.copy(in, tmp, StandardCopyOption.REPLACE_EXISTING);
        }
        Files.move(tmp, local, StandardCopyOption.REPLACE_EXISTING);
        if (!WINDOWS) local.toFile().setExecutable(true);
    }

    private static String python() {
        if (python != null) return python.isEmpty() ? null : python;
        List<String> candidates = new ArrayList<>();
        if (!DiscSettings.python.isEmpty()) candidates.add(DiscSettings.python);
        candidates.add("python");
        if (WINDOWS) candidates.add("py");
        candidates.add("python3");
        for (String c : candidates) {
            String v = Proc.probe(List.of(c, "--version"));
            // the Windows Store "python" stub prints nothing useful and opens the Store instead
            if (v != null && v.toLowerCase(Locale.ROOT).startsWith("python")) {
                python = c;
                return c;
            }
        }
        python = "";
        return null;
    }
}
