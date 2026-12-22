package dev.discmaker.client;

import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.UUID;
import java.util.function.Consumer;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * File hosts the MP3 is uploaded to, so the server plugin can download it with /cd download.
 * filebin = filebin.net (temporary, deleted by the mod once the server has the file),
 * custom = the user's own host from settings.
 * (catbox.moe was removed: CustomDiscs servers could not download from it, the upload hung for 2 minutes.)
 */
final class Hosts {

    static final List<String> ALL = List.of("lain", "filebin", "custom");

    private Hosts() {
    }

    static String label(String host) {
        return switch (host) {
            case "custom" -> "Свой";
            case "lain" -> "Lain";
            default -> "Filebin";
        };
    }

    static String next(String host) {
        int i = ALL.indexOf(host);
        return ALL.get((i + 1) % ALL.size());
    }

    interface Cancel {
        void check() throws InterruptedException;
    }

    private static HttpClient http() {
        return HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(20))
                .followRedirects(HttpClient.Redirect.NORMAL)
                .version(HttpClient.Version.HTTP_1_1).build();
    }

    /** Uploads to the chosen host, falling back to backup_host; returns the link for /cd download. */
    static String upload(Path mp3, String fileName, Consumer<String> stage, Cancel cancel) throws Exception {
        String host = DiscSettings.host;
        try {
            return uploadTo(host, mp3, fileName, stage, cancel);
        } catch (DiscError e) {
            String backup = DiscSettings.backupHost;
            if (backup.equals("none") || backup.equals(host) || e.code == DiscError.Code.DM_404) throw e;
            DiscMakerClient.LOG.warn("{} failed ({}), trying {}", host, e.getMessage(), backup);
            stage.accept("[3/4] " + label(host) + " не работает, загружаю на " + label(backup) + "...");
            return uploadTo(backup, mp3, fileName, stage, cancel);
        }
    }

    private static String uploadTo(String host, Path mp3, String fileName, Consumer<String> stage, Cancel cancel)
            throws Exception {
        return switch (host) {
            case "custom" -> withRetries("свой хост", 2, stage, cancel, () -> custom(mp3, fileName));
            case "lain" -> withRetries("Lain", 4, stage, cancel, () -> lain(mp3, fileName));
            // Filebin answers 507 ("storage full") on and off: uploads seconds apart alternate between
            // 507 and success, so it is retried with pauses (about 1.5 minutes in all)
            default -> withRetries("Filebin", 8, stage, cancel, () -> filebin(mp3, fileName));
        };
    }

    private interface Attempt {
        String run() throws Exception;
    }

    private static String withRetries(String name, int tries, Consumer<String> stage, Cancel cancel, Attempt a)
            throws Exception {
        DiscError last = null;
        for (int attempt = 1; attempt <= tries; attempt++) {
            cancel.check();
            if (attempt > 1) {
                long wait = Math.min(15, 3 + 2L * attempt);
                for (long left = wait; left > 0; left--) {
                    cancel.check();
                    stage.accept("[3/4] " + last.code.title + " — повтор через " + left + " с (попытка "
                            + attempt + "/" + tries + ")...");
                    Thread.sleep(1000);
                }
            }
            stage.accept("[3/4] Загрузка MP3 на " + name + (attempt > 1 ? " (попытка " + attempt + "/" + tries + ")" : "") + "...");
            try {
                return a.run();
            } catch (DiscError e) {
                if (e.code == DiscError.Code.DM_404) throw e;
                last = e;
            } catch (IOException e) {
                last = new DiscError(DiscError.Code.DM_402, name + ": " + e, e);
            }
        }
        throw last;
    }

    private static DiscError httpError(String name, int status, String body) {
        String b = body == null ? "" : body.trim().replaceAll("\\s+", " ");
        if (b.length() > 120) b = b.substring(0, 120) + "...";
        return new DiscError(status == 507 ? DiscError.Code.DM_401 : DiscError.Code.DM_403,
                name + " HTTP " + status + (b.isEmpty() ? "" : " " + b));
    }

    // --- pomf2.lain.la: direct links that any program can download (the /music plugin rejects Filebin) ---

    private static String lain(Path mp3, String fileName) throws Exception {
        HttpResponse<String> resp = multipart("https://pomf2.lain.la/upload.php", List.of(), "files[]", mp3, fileName,
                List.of());
        String body = resp.body() == null ? "" : resp.body();
        if (resp.statusCode() / 100 != 2) throw httpError("Lain", resp.statusCode(), body);
        Matcher m = Pattern.compile("\"url\"\\s*:\\s*\"([^\"]+)\"").matcher(body);
        if (!m.find()) throw httpError("Lain", resp.statusCode(), body);
        return m.group(1).replace("\\/", "/");
    }

    // --- Filebin ---

    private static String filebin(Path mp3, String fileName) throws Exception {
        // a new bin every attempt, so a half-written file is never reused
        String bin = UUID.randomUUID().toString().replace("-", "").substring(0, 16);
        String binUrl = "https://filebin.net/" + bin;
        String fileUrl = binUrl + "/" + fileName;
        HttpResponse<String> resp = http().send(HttpRequest.newBuilder(URI.create(fileUrl))
                .timeout(Duration.ofMinutes(5))
                .header("Content-Type", "audio/mpeg")
                .header("cid", "custom-disc-maker")
                .POST(HttpRequest.BodyPublishers.ofFile(mp3)).build(), HttpResponse.BodyHandlers.ofString());
        if (resp.statusCode() / 100 != 2) throw httpError("Filebin", resp.statusCode(), resp.body());
        return DiscSettings.link.equals("file") ? fileUrl : binUrl;
    }

    private static final java.util.Set<String> deletedBins = java.util.concurrent.ConcurrentHashMap.newKeySet();

    /**
     * Deletes the disc's bin from Filebin once the server has the file, so the mod's files
     * do not take up Filebin's space. Runs in the background, once per bin; failures are only logged.
     */
    static void deleteFromFilebin(String url) {
        if (url == null) return;
        Matcher m = Pattern.compile("^https://filebin\\.net/([^/?#]+)").matcher(url);
        if (!m.find()) return;
        String binUrl = "https://filebin.net/" + m.group(1);
        if (!deletedBins.add(binUrl)) return;
        Thread t = new Thread(() -> {
            try {
                HttpResponse<Void> resp = http().send(HttpRequest.newBuilder(URI.create(binUrl))
                        .timeout(Duration.ofSeconds(60))
                        .header("cid", "custom-disc-maker")
                        .DELETE().build(), HttpResponse.BodyHandlers.discarding());
                DiscMakerClient.LOG.info("Filebin bin {} deleted: HTTP {}", binUrl, resp.statusCode());
            } catch (Exception e) {
                DiscMakerClient.LOG.warn("Could not delete Filebin bin {}", binUrl, e);
            }
        }, "DiscMaker-cleanup");
        t.setDaemon(true);
        t.start();
    }

    // --- custom host ---

    /**
     * custom_upload_url: where to send the file; {name} is replaced by the file name.
     * custom_upload_method: PUT or POST = the file is the raw request body; multipart = a form with
     *     the file in field custom_upload_field (default "file").
     * custom_headers: "Name: value; Name2: value2" (e.g. an API key).
     * custom_link_regex: regex for the link in the reply (group 1 if present); empty = the first
     *     http(s) link in the reply, or the upload URL itself when the reply has none.
     */
    private static String custom(Path mp3, String fileName) throws Exception {
        String urlTemplate = DiscSettings.customUrl;
        if (urlTemplate.isBlank() || !urlTemplate.matches("(?i)^https?://.+")) {
            throw new DiscError(DiscError.Code.DM_404, "custom_upload_url пуст или не начинается с http(s)://");
        }
        String url = urlTemplate.replace("{name}", URLEncoder.encode(fileName, StandardCharsets.UTF_8));
        List<String[]> headers = parseHeaders(DiscSettings.customHeaders);
        String method = DiscSettings.customMethod.toLowerCase(java.util.Locale.ROOT);
        HttpResponse<String> resp;
        if (method.equals("multipart")) {
            resp = multipart(url, List.of(), DiscSettings.customField.isBlank() ? "file" : DiscSettings.customField,
                    mp3, fileName, headers);
        } else {
            HttpRequest.Builder b = HttpRequest.newBuilder(URI.create(url)).timeout(Duration.ofMinutes(5))
                    .header("Content-Type", "audio/mpeg")
                    .method(method.equals("post") ? "POST" : "PUT", HttpRequest.BodyPublishers.ofFile(mp3));
            for (String[] h : headers) b.header(h[0], h[1]);
            resp = http().send(b.build(), HttpResponse.BodyHandlers.ofString());
        }
        String body = resp.body() == null ? "" : resp.body().trim();
        if (resp.statusCode() / 100 != 2) throw httpError("свой хост", resp.statusCode(), body);
        String link;
        if (!DiscSettings.customLinkRegex.isBlank()) {
            Matcher m;
            try {
                m = Pattern.compile(DiscSettings.customLinkRegex).matcher(body);
            } catch (Exception e) {
                throw new DiscError(DiscError.Code.DM_404, "custom_link_regex: " + e.getMessage());
            }
            if (!m.find()) throw new DiscError(DiscError.Code.DM_404, "custom_link_regex не нашёл ссылку в ответе: "
                    + (body.length() > 100 ? body.substring(0, 100) + "..." : body));
            link = m.groupCount() >= 1 && m.group(1) != null ? m.group(1) : m.group();
        } else {
            Matcher m = Pattern.compile("https?://[^\\s\"'<>]+").matcher(body);
            link = m.find() ? m.group() : url;
        }
        return link.replace("\\/", "/");
    }

    static List<String[]> parseHeaders(String s) {
        List<String[]> out = new java.util.ArrayList<>();
        if (s == null) return out;
        for (String part : s.split(";")) {
            int c = part.indexOf(':');
            if (c <= 0) continue;
            String name = part.substring(0, c).trim();
            String value = part.substring(c + 1).trim();
            if (!name.isEmpty()) out.add(new String[]{name, value});
        }
        return out;
    }

    private static HttpResponse<String> multipart(String url, List<String[]> fields, String fileField, Path file,
                                                  String fileName, List<String[]> headers) throws Exception {
        String boundary = "----DiscMaker" + UUID.randomUUID().toString().replace("-", "");
        StringBuilder head = new StringBuilder();
        for (String[] f : fields) {
            head.append("--").append(boundary).append("\r\n")
                    .append("Content-Disposition: form-data; name=\"").append(f[0]).append("\"\r\n\r\n")
                    .append(f[1]).append("\r\n");
        }
        head.append("--").append(boundary).append("\r\n")
                .append("Content-Disposition: form-data; name=\"").append(fileField).append("\"; filename=\"")
                .append(fileName).append("\"\r\n")
                .append("Content-Type: audio/mpeg\r\n\r\n");
        String tail = "\r\n--" + boundary + "--\r\n";
        HttpRequest.Builder b = HttpRequest.newBuilder(URI.create(url))
                .timeout(Duration.ofMinutes(5))
                .header("Content-Type", "multipart/form-data; boundary=" + boundary)
                .header("User-Agent", "Mozilla/5.0 CustomDiscMaker")
                .POST(HttpRequest.BodyPublishers.concat(
                        HttpRequest.BodyPublishers.ofString(head.toString()),
                        HttpRequest.BodyPublishers.ofFile(file),
                        HttpRequest.BodyPublishers.ofString(tail)));
        for (String[] h : headers) b.header(h[0], h[1]);
        return http().send(b.build(), HttpResponse.BodyHandlers.ofString());
    }
}
