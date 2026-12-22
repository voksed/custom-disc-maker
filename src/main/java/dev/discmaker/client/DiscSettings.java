package dev.discmaker.client;

import net.fabricmc.loader.api.FabricLoader;

import java.io.Reader;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Properties;

/** config/discmaker/settings.properties */
public final class DiscSettings {

    public static int maxSizeMb = 8;
    /** New /music tracks go to the "Клиенты" tab of the library instead of "Моё". */
    public static boolean forClient = false;
    /** How the server's library window is opened: "cmd:<command>" or "custom:<id>|<snbt payload>". */
    public static String libraryOpener = "";
    /** Send /cd download and /customdisc create by itself when a disc is ready. */
    public static boolean autoSend = true;
    /** "bin" = https://filebin.net/<bin> (as in the original script), "file" = https://filebin.net/<bin>/<file>.mp3 */
    public static String link = "bin";
    /** Bring every disc to the same loudness (ffmpeg loudnorm). */
    public static boolean normalize = true;
    /** filebin / custom: where the MP3 is uploaded for the server. */
    public static String host = "lain";
    /** music = /music upload (new plugin with a library), customdisc = /cd download + /customdisc create. */
    public static String command = "music";
    /** Where a song NAME is looked up with /music: auto (YouTube, or Yandex Music where YouTube does not work), youtube, yandex. */
    public static String source = "auto";
    /** none / filebin / custom: where to upload when the main host keeps failing. */
    public static String backupHost = "none";
    /** Own file host, see {@link Hosts}. */
    public static String customUrl = "";
    public static String customMethod = "PUT";
    public static String customField = "file";
    public static String customHeaders = "";
    public static String customLinkRegex = "";
    /** yt-dlp --proxy, e.g. socks5://127.0.0.1:1080 (only YouTube goes through it, never the game). */
    public static String proxy = "";
    /** The "YouTube may not work in Russia" notice was closed. */
    public static boolean regionNoticeHidden = false;
    /** When the mod last ran "yt-dlp -U" on its own copy (epoch ms). */
    public static long ytdlpUpdatedAt = 0;
    public static String python = "";
    public static String ffmpeg = "";
    public static String ytdlp = "";
    public static String node = "";
    /** Browser for --cookies-from-browser (firefox, chrome, edge...); empty = no cookies. */
    public static String cookiesBrowser = "";
    /** Extra yt-dlp arguments, separated by spaces, e.g. --remote-components ejs:github */
    public static String ytdlpExtra = "";

    private DiscSettings() {
    }

    public static Path dir() {
        return FabricLoader.getInstance().getConfigDir().resolve("discmaker");
    }

    private static Path file() {
        return dir().resolve("settings.properties");
    }

    public static void load() {
        Properties p = new Properties();
        try {
            Files.createDirectories(dir());
            if (Files.exists(file())) {
                try (Reader r = Files.newBufferedReader(file(), StandardCharsets.UTF_8)) {
                    p.load(r);
                }
            }
        } catch (Exception e) {
            DiscMakerClient.LOG.warn("Could not read settings", e);
        }
        try {
            maxSizeMb = Math.max(1, Integer.parseInt(p.getProperty("max_size_mb", "8").trim()));
            // VanillaBox's /music takes files up to 8 MB (the old plugin took 6)
            if (!p.containsKey("for_client") && maxSizeMb == 6) maxSizeMb = 8;
        } catch (NumberFormatException e) {
            maxSizeMb = 8;
        }
        autoSend = !p.getProperty("auto_send", "true").trim().equalsIgnoreCase("false");
        normalize = !p.getProperty("normalize", "true").trim().equalsIgnoreCase("false");
        host = oneOf(p.getProperty("host", "lain"), Hosts.ALL, "lain");
        // settings from before /music: the new plugin rejects Filebin links (they give it a web page)
        if (!p.containsKey("command") && host.equals("filebin")) host = "lain";
        source = oneOf(p.getProperty("source", "auto"), java.util.List.of("auto", "youtube", "yandex"), "auto");
        forClient = p.getProperty("for_client", "false").trim().equalsIgnoreCase("true");
        libraryOpener = p.getProperty("library_opener", "").trim();
        command = oneOf(p.getProperty("command", "music"), java.util.List.of("music", "customdisc"), "music");
        java.util.List<String> backups = new java.util.ArrayList<>(Hosts.ALL);
        backups.add("none");
        backupHost = oneOf(p.getProperty("backup_host", "none"), backups, "none");
        customUrl = p.getProperty("custom_upload_url", "").trim();
        customMethod = oneOf(p.getProperty("custom_upload_method", "PUT"), java.util.List.of("PUT", "POST", "multipart"), "PUT");
        customField = p.getProperty("custom_upload_field", "file").trim();
        customHeaders = p.getProperty("custom_headers", "").trim();
        customLinkRegex = p.getProperty("custom_link_regex", "").trim();
        proxy = p.getProperty("proxy", "").trim();
        regionNoticeHidden = p.getProperty("region_notice_hidden", "false").trim().equalsIgnoreCase("true");
        try {
            ytdlpUpdatedAt = Long.parseLong(p.getProperty("ytdlp_updated_at", "0").trim());
        } catch (NumberFormatException e) {
            ytdlpUpdatedAt = 0;
        }
        link = p.getProperty("link", "bin").trim().equalsIgnoreCase("file") ? "file" : "bin";
        python = p.getProperty("python", "").trim();
        ffmpeg = p.getProperty("ffmpeg", "").trim();
        ytdlp = p.getProperty("ytdlp", "").trim();
        node = p.getProperty("node", "").trim();
        cookiesBrowser = p.getProperty("cookies_browser", "").trim();
        ytdlpExtra = p.getProperty("ytdlp_args", "").trim();
        save();
    }

    public static boolean music() {
        return command.equals("music");
    }

    private static String oneOf(String value, java.util.List<String> allowed, String def) {
        String v = value == null ? "" : value.trim();
        for (String a : allowed) if (a.equalsIgnoreCase(v)) return a;
        return def;
    }

    public static java.util.List<String> ytdlpArgs() {
        if (ytdlpExtra.isBlank()) return java.util.List.of();
        return java.util.List.of(ytdlpExtra.trim().split("\\s+"));
    }

    public static void save() {
        Properties p = new Properties();
        p.setProperty("max_size_mb", String.valueOf(maxSizeMb));
        p.setProperty("for_client", String.valueOf(forClient));
        p.setProperty("library_opener", libraryOpener);
        p.setProperty("link", link);
        p.setProperty("auto_send", String.valueOf(autoSend));
        p.setProperty("normalize", String.valueOf(normalize));
        p.setProperty("host", host);
        p.setProperty("backup_host", backupHost);
        p.setProperty("custom_upload_url", customUrl);
        p.setProperty("custom_upload_method", customMethod);
        p.setProperty("custom_upload_field", customField);
        p.setProperty("custom_headers", customHeaders);
        p.setProperty("custom_link_regex", customLinkRegex);
        p.setProperty("proxy", proxy);
        p.setProperty("region_notice_hidden", String.valueOf(regionNoticeHidden));
        p.setProperty("ytdlp_updated_at", String.valueOf(ytdlpUpdatedAt));
        p.setProperty("python", python);
        p.setProperty("ffmpeg", ffmpeg);
        p.setProperty("ytdlp", ytdlp);
        p.setProperty("node", node);
        p.setProperty("cookies_browser", cookiesBrowser);
        p.setProperty("ytdlp_args", ytdlpExtra);
        p.setProperty("command", command);
        p.setProperty("source", source);
        try (Writer w = Files.newBufferedWriter(file(), StandardCharsets.UTF_8)) {
            p.store(w, """
                    Custom Disc Maker
                     max_size_mb - size limit of the MP3 (the server plugin limit; /music on VanillaBox: 8)
                     for_client - true: new tracks go to the "Клиенты" tab of the library
                     library_opener - filled by the mod: how the server's library window is opened
                     auto_send - true: send both server commands automatically when the disc is ready
                     normalize - true: every disc gets the same loudness (no more too quiet / too loud discs)
                     command - music: /music upload <link> <title> (the server library, write by clicking a track)
                            customdisc: the old /cd download + /customdisc create
                     source - auto / youtube / yandex: where a song NAME is searched with /music
                            (auto = YouTube, or Yandex Music when YouTube does not work, e.g. in Russia)
                     host - lain / filebin / custom: where the MP3 is uploaded (also the "Хост" button)
                     backup_host - none / lain / filebin / custom: used when the main host keeps failing
                     custom_upload_url - your own host, {name} = file name, e.g. https://example.com/upload/{name}
                     custom_upload_method - PUT or POST (file as the body) or multipart (form upload)
                     custom_upload_field - form field of the file for multipart (default file)
                     custom_headers - extra headers, "Name: value; Name2: value2"
                     custom_link_regex - regex for the link in the reply; empty = first http(s) link,
                            or the upload URL itself
                     proxy - proxy for yt-dlp only, e.g. socks5://127.0.0.1:1080 or http://127.0.0.1:8080
                            (for regions where YouTube is blocked; the game itself does not use it)
                     link - bin: give the server https://filebin.net/<bin> (as in the original script)
                            file: give the server https://filebin.net/<bin>/<name>.mp3
                     python, ffmpeg, ytdlp, node - optional full paths; empty = find automatically
                     ytdlp_args - extra yt-dlp arguments separated by spaces,
                            e.g. --remote-components ejs:github  (lets yt-dlp fetch its YouTube
                            challenge solver from GitHub; fewer HTTP 403 errors)
                     cookies_browser - firefox / chrome / edge: send YouTube the cookies of that browser
                            (helps with "Sign in to confirm you're not a bot"; empty = off)""");
        } catch (Exception e) {
            DiscMakerClient.LOG.warn("Could not write settings", e);
        }
    }
}
