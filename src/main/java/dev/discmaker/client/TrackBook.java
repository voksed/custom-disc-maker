package dev.discmaker.client;

import java.io.Reader;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Locale;
import java.util.Properties;

/**
 * What the player knows about the tracks in the server's /music library, kept on this PC
 * (config/discmaker/tracks.properties): whose track it is (own music or a client's order)
 * and how many discs or horns were written with it. Deleting a track on the server silences every
 * disc written with it, so this is what the delete warning is based on.
 */
final class TrackBook {

    enum Owner { MY, CLIENT }

    private static final Properties DATA = new Properties();
    private static boolean loaded;

    private TrackBook() {
    }

    private static Path file() {
        return DiscSettings.dir().resolve("tracks.properties");
    }

    private static String key(String name) {
        return name.trim().toLowerCase(Locale.ROOT);
    }

    private static synchronized void load() {
        if (loaded) return;
        loaded = true;
        if (!Files.exists(file())) return;
        try (Reader r = Files.newBufferedReader(file(), StandardCharsets.UTF_8)) {
            DATA.load(r);
        } catch (Exception e) {
            DiscMakerClient.LOG.warn("Could not read tracks.properties", e);
        }
    }

    private static synchronized void save() {
        try {
            Files.createDirectories(file().getParent());
            try (Writer w = Files.newBufferedWriter(file(), StandardCharsets.UTF_8)) {
                DATA.store(w, "Custom Disc Maker: track name = my|client , discs written");
            }
        } catch (Exception e) {
            DiscMakerClient.LOG.warn("Could not write tracks.properties", e);
        }
    }

    private static String[] get(String name) {
        load();
        String v = DATA.getProperty(key(name));
        if (v == null) return new String[]{"my", "0"};
        String[] p = v.split(",", 2);
        return new String[]{p[0].trim(), p.length > 1 ? p[1].trim() : "0"};
    }

    private static void put(String name, String owner, int written) {
        load();
        DATA.setProperty(key(name), owner + "," + Math.max(0, written));
        save();
    }

    static synchronized Owner owner(String name) {
        return get(name)[0].equals("client") ? Owner.CLIENT : Owner.MY;
    }

    static synchronized int written(String name) {
        try {
            return Integer.parseInt(get(name)[1]);
        } catch (NumberFormatException e) {
            return 0;
        }
    }

    static synchronized void setOwner(String name, Owner o) {
        put(name, o == Owner.CLIENT ? "client" : "my", written(name));
    }

    static synchronized void addWritten(String name) {
        put(name, get(name)[0], written(name) + 1);
    }

    static synchronized void remove(String name) {
        load();
        DATA.remove(key(name));
        save();
    }
}
