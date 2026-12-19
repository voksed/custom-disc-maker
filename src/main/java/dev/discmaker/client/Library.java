package dev.discmaker.client;

import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ServerData;

import java.io.Reader;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Locale;
import java.util.Properties;

/**
 * Songs the server already has (config/discmaker/library.properties):
 * "server|videoId" (or "server|file-<hash>" for a file from this PC) -> the MP3 file name in plugins/CustomDiscs/musicdata and its details.
 * A song ordered again only needs /customdisc create: no YouTube, no ffmpeg, no file host.
 */
public final class Library {

    public record Entry(String fileName, double sizeMb, int bitrate, int durationSec, String url) {
    }

    private static final Properties data = new Properties();
    private static boolean loaded;

    private Library() {
    }

    private static Path file() {
        return DiscSettings.dir().resolve("library.properties");
    }

    /** The server the player is on; call on the client thread. */
    public static String currentServer() {
        ServerData s = Minecraft.getInstance().getCurrentServer();
        return s == null || s.ip == null ? "local" : s.ip.trim().toLowerCase(Locale.ROOT);
    }

    private static void load() {
        if (loaded) return;
        loaded = true;
        try {
            if (Files.exists(file())) {
                try (Reader r = Files.newBufferedReader(file(), StandardCharsets.UTF_8)) {
                    data.load(r);
                }
            }
        } catch (Exception e) {
            DiscMakerClient.LOG.warn("Could not read the disc library", e);
        }
    }

    private static void save() {
        try (Writer w = Files.newBufferedWriter(file(), StandardCharsets.UTF_8)) {
            data.store(w, "Custom Disc Maker: songs already on the server (server|youtube id = file, MB, kbit/s, sec, link)");
        } catch (Exception e) {
            DiscMakerClient.LOG.warn("Could not write the disc library", e);
        }
    }

    private static String key(String server, String videoId) {
        return server + "|" + videoId;
    }

    public static synchronized Entry get(String server, String videoId) {
        if (server == null || videoId == null) return null;
        load();
        String v = data.getProperty(key(server, videoId));
        if (v == null) return null;
        String[] p = v.split("\t", -1);
        try {
            return new Entry(p[0], Double.parseDouble(p[1]), Integer.parseInt(p[2]), Integer.parseInt(p[3]),
                    p.length > 4 ? p[4] : "");
        } catch (Exception e) {
            return null;
        }
    }

    /** Remembers that the server has this disc's file. */
    public static synchronized void put(DiscJob.Disc d) {
        if (d.server() == null || d.videoId() == null || d.cached()) return;
        load();
        String v = d.fileName() + "\t" + String.format(Locale.ROOT, "%.2f", d.sizeMb()) + "\t" + d.bitrate()
                + "\t" + d.durationSec() + "\t" + d.url();
        if (v.equals(data.getProperty(key(d.server(), d.videoId())))) return;
        data.setProperty(key(d.server(), d.videoId()), v);
        save();
    }

    public static synchronized void remove(String server, String videoId) {
        if (server == null || videoId == null) return;
        load();
        if (data.remove(key(server, videoId)) != null) save();
    }
}
