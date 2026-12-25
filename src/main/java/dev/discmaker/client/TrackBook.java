package dev.discmaker.client;

import java.io.Reader;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Properties;

/**
 * What the player knows about the tracks in the server's /music library, kept on this PC
 * (config/discmaker/tracks.properties): which folder the track is in and how many discs or horns
 * were written with it. Deleting a track on the server silences every disc written with it, so this
 * is what the delete warning is based on.
 * <p>
 * Value format: {@code owner,written,folder}. Older versions wrote only {@code owner,written}; a
 * "client" track of theirs lands in the folder {@link #CLIENTS}. The folder list (with its order and
 * empty folders) is in folders.txt.
 */
final class TrackBook {

    enum Owner { MY, CLIENT }

    static final String CLIENTS = "Клиенты";

    private static final Properties DATA = new Properties();
    private static final List<String> FOLDERS = new ArrayList<>();
    private static boolean loaded;

    private TrackBook() {
    }

    private static Path file() {
        return DiscSettings.dir().resolve("tracks.properties");
    }

    private static Path foldersFile() {
        return DiscSettings.dir().resolve("folders.txt");
    }

    private static String key(String name) {
        return name.trim().toLowerCase(Locale.ROOT);
    }

    private static synchronized void load() {
        if (loaded) return;
        loaded = true;
        try {
            if (Files.exists(file())) {
                try (Reader r = Files.newBufferedReader(file(), StandardCharsets.UTF_8)) {
                    DATA.load(r);
                }
            }
        } catch (Exception e) {
            DiscMakerClient.LOG.warn("Could not read tracks.properties", e);
        }
        try {
            if (Files.exists(foldersFile())) {
                for (String line : Files.readAllLines(foldersFile(), StandardCharsets.UTF_8)) {
                    String f = clean(line);
                    if (!f.isEmpty() && indexOf(f) < 0) FOLDERS.add(f);
                }
            } else {
                FOLDERS.add(CLIENTS);
            }
        } catch (Exception e) {
            DiscMakerClient.LOG.warn("Could not read folders.txt", e);
        }
        // folders that tracks use but the list lacks (e.g. the file was lost)
        for (Object v : DATA.values()) {
            String f = folderOf(String.valueOf(v));
            if (!f.isEmpty() && indexOf(f) < 0) FOLDERS.add(f);
        }
    }

    private static synchronized void save() {
        try {
            Files.createDirectories(file().getParent());
            try (Writer w = Files.newBufferedWriter(file(), StandardCharsets.UTF_8)) {
                DATA.store(w, "Custom Disc Maker: track name = my|client , discs written , folder");
            }
            Files.write(foldersFile(), FOLDERS, StandardCharsets.UTF_8);
        } catch (Exception e) {
            DiscMakerClient.LOG.warn("Could not write tracks.properties", e);
        }
    }

    /** A folder name as stored: one line, no surrounding spaces, at most 32 characters. */
    static String clean(String folder) {
        if (folder == null) return "";
        String f = folder.replaceAll("[\\r\\n\\t]", " ").trim();
        return f.length() > 32 ? f.substring(0, 32).trim() : f;
    }

    /** The folder in a stored value; "" means no folder. */
    static String folderOf(String value) {
        if (value == null) return "";
        String[] p = value.split(",", 3);
        if (p.length > 2) return clean(p[2]);
        return p[0].trim().equals("client") ? CLIENTS : "";
    }

    static int writtenOf(String value) {
        if (value == null) return 0;
        String[] p = value.split(",", 3);
        try {
            return p.length > 1 ? Math.max(0, Integer.parseInt(p[1].trim())) : 0;
        } catch (NumberFormatException e) {
            return 0;
        }
    }

    static String valueOf(String folder, int written) {
        folder = clean(folder);
        return (folder.equalsIgnoreCase(CLIENTS) ? "client" : "my") + "," + Math.max(0, written) + "," + folder;
    }

    private static int indexOf(String folder) {
        for (int i = 0; i < FOLDERS.size(); i++) {
            if (FOLDERS.get(i).equalsIgnoreCase(folder)) return i;
        }
        return -1;
    }

    private static String value(String name) {
        load();
        return DATA.getProperty(key(name));
    }

    private static void put(String name, String folder, int written) {
        load();
        folder = clean(folder);
        if (!folder.isEmpty()) {
            int i = indexOf(folder);
            if (i < 0) FOLDERS.add(folder);
            else folder = FOLDERS.get(i);
        }
        DATA.setProperty(key(name), valueOf(folder, written));
        save();
    }

    static synchronized String folder(String name) {
        return folderOf(value(name));
    }

    static synchronized Owner owner(String name) {
        return folder(name).equalsIgnoreCase(CLIENTS) ? Owner.CLIENT : Owner.MY;
    }

    static synchronized int written(String name) {
        return writtenOf(value(name));
    }

    static synchronized void setFolder(String name, String folder) {
        put(name, folder, written(name));
    }

    /** A new upload: a client's order goes to «Клиенты»; own music keeps the folder it had. */
    static synchronized void setOwner(String name, Owner o) {
        if (o == Owner.CLIENT) setFolder(name, CLIENTS);
        else if (owner(name) == Owner.CLIENT) setFolder(name, "");
    }

    static synchronized void addWritten(String name) {
        put(name, folder(name), written(name) + 1);
    }

    static synchronized void remove(String name) {
        load();
        DATA.remove(key(name));
        save();
    }

    // ---- folders ----

    static synchronized List<String> folders() {
        load();
        return List.copyOf(FOLDERS);
    }

    /** Adds an empty folder; returns its stored name, or "" if the name is empty. */
    static synchronized String addFolder(String folder) {
        load();
        folder = clean(folder);
        if (folder.isEmpty()) return "";
        int i = indexOf(folder);
        if (i >= 0) return FOLDERS.get(i);
        FOLDERS.add(folder);
        save();
        return folder;
    }

    /** Renames a folder and moves its tracks; merges into an existing folder of that name. */
    static synchronized String renameFolder(String from, String to) {
        load();
        to = clean(to);
        int i = indexOf(from);
        if (i < 0 || to.isEmpty()) return from;
        int j = indexOf(to);
        if (j >= 0 && j != i) {
            to = FOLDERS.get(j);
            FOLDERS.remove(i);
        } else {
            FOLDERS.set(i, to);
        }
        for (String k : DATA.stringPropertyNames()) {
            String v = DATA.getProperty(k);
            if (folderOf(v).equalsIgnoreCase(from)) DATA.setProperty(k, valueOf(to, writtenOf(v)));
        }
        save();
        return to;
    }

    /** Removes a folder; its tracks stay in the library, without a folder. */
    static synchronized void removeFolder(String folder) {
        load();
        int i = indexOf(folder);
        if (i >= 0) FOLDERS.remove(i);
        for (String k : DATA.stringPropertyNames()) {
            String v = DATA.getProperty(k);
            if (folderOf(v).equalsIgnoreCase(folder)) DATA.setProperty(k, valueOf("", writtenOf(v)));
        }
        save();
    }

    /** Moves a folder one place up (-1) or down (+1) in the list. */
    static synchronized void moveFolder(String folder, int dir) {
        load();
        int i = indexOf(folder), j = i + dir;
        if (i < 0 || j < 0 || j >= FOLDERS.size()) return;
        String a = FOLDERS.get(i);
        FOLDERS.set(i, FOLDERS.get(j));
        FOLDERS.set(j, a);
        save();
    }
}
