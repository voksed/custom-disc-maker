package dev.discmaker.core;

import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Pure helpers ported from the Python script: file names, bitrate choice, duration parsing. */
public final class DiscNames {

    /** Standard MP3 bitrates (kbit/s), best first. */
    public static final int[] MP3_BITRATES = {192, 160, 128, 112, 96, 80, 64, 56, 48, 40, 32, 24, 16, 8};

    private static final Map<Character, String> TRANSLIT = Map.ofEntries(
            Map.entry('а', "a"), Map.entry('б', "b"), Map.entry('в', "v"), Map.entry('г', "g"), Map.entry('д', "d"),
            Map.entry('е', "e"), Map.entry('ё', "e"), Map.entry('ж', "zh"), Map.entry('з', "z"), Map.entry('и', "i"),
            Map.entry('й', "y"), Map.entry('к', "k"), Map.entry('л', "l"), Map.entry('м', "m"), Map.entry('н', "n"),
            Map.entry('о', "o"), Map.entry('п', "p"), Map.entry('р', "r"), Map.entry('с', "s"), Map.entry('т', "t"),
            Map.entry('у', "u"), Map.entry('ф', "f"), Map.entry('х', "h"), Map.entry('ц', "ts"), Map.entry('ч', "ch"),
            Map.entry('ш', "sh"), Map.entry('щ', "sch"), Map.entry('ъ', ""), Map.entry('ы', "y"), Map.entry('ь', ""),
            Map.entry('э', "e"), Map.entry('ю', "yu"), Map.entry('я', "ya"), Map.entry('і', "i"), Map.entry('ї', "yi"),
            Map.entry('є', "ye"), Map.entry('ґ', "g"));

    private static final Pattern DURATION = Pattern.compile("Duration:\\s*(\\d+):(\\d+):(\\d+(?:\\.\\d+)?)");

    private DiscNames() {
    }

    /**
     * Same rules as sanitize_filename() in the script, but Cyrillic is transliterated first
     * so that a Russian title does not collapse to "track".
     */
    public static String sanitize(String name) {
        StringBuilder sb = new StringBuilder();
        for (char c : name.toCharArray()) {
            char lower = Character.toLowerCase(c);
            String t = TRANSLIT.get(lower);
            if (t == null) {
                sb.append(c);
            } else if (Character.isUpperCase(c) && !t.isEmpty()) {
                sb.append(Character.toUpperCase(t.charAt(0))).append(t, 1, t.length());
            } else {
                sb.append(t);
            }
        }
        String clean = sb.toString().replaceAll("[^a-zA-Z0-9_-]", "_").replaceAll("_+", "_");
        clean = clean.replaceAll("^_+|_+$", "");
        return clean.isEmpty() ? "track" : clean;
    }

    /** sanitize(title)[:25] + ".mp3", as in the script. */
    public static String fileName(String title) {
        String s = sanitize(title);
        if (s.length() > 25) s = s.substring(0, 25);
        return s + ".mp3";
    }

    private static final java.security.SecureRandom RANDOM = new java.security.SecureRandom();

    /**
     * Random file name like "3f9a1c7e5b20.mp3" (12 hex chars = 48 bits), so two discs never
     * overwrite each other's file in plugins/CustomDiscs/musicdata, even with the same title.
     */
    public static String randomFileName() {
        StringBuilder sb = new StringBuilder(16);
        for (int i = 0; i < 12; i++) sb.append(Character.forDigit(RANDOM.nextInt(16), 16));
        return sb.append(".mp3").toString();
    }

    private static final String[] ADJ = {"Ночной", "Золотой", "Тихий", "Дикий", "Звёздный", "Ледяной", "Огненный",
            "Синий", "Лунный", "Летний", "Пьяный", "Бархатный", "Неоновый", "Старый", "Последний", "Космический"};
    private static final String[] NOUN = {"Вальс", "Бит", "Ритм", "Блюз", "Шторм", "Рейв", "Мотив", "Сон", "Драйв",
            "Закат", "Пульс", "Ветер", "Грув", "Хит", "Фанк", "Полёт"};

    /** Random disc title like "Неоновый Драйв #4821", used when the title field is empty. */
    public static String randomTitle() {
        return ADJ[RANDOM.nextInt(ADJ.length)] + " " + NOUN[RANDOM.nextInt(NOUN.length)]
                + " #" + (1000 + RANDOM.nextInt(9000));
    }

    /** The title goes inside "..." in the command, so inner double quotes are replaced. */
    public static String quoteSafe(String title) {
        return title.replace('"', '\'').replace('\\', '/').trim();
    }

    /** Highest bitrate that fits into maxBytes with a 5% margin; 128 when the duration is unknown. */
    public static int pickBitrate(double durationSec, long maxBytes) {
        if (durationSec <= 0) return 128;
        double maxKbps = (maxBytes * 0.95 * 8) / durationSec / 1000;
        for (int br : MP3_BITRATES) if (br <= maxKbps) return br;
        return MP3_BITRATES[MP3_BITRATES.length - 1];
    }

    /** Next lower bitrate, or -1 when already at the lowest. */
    public static int lowerBitrate(int bitrate) {
        for (int i = 0; i < MP3_BITRATES.length - 1; i++) if (MP3_BITRATES[i] == bitrate) return MP3_BITRATES[i + 1];
        for (int br : MP3_BITRATES) if (br < bitrate) return br;
        return -1;
    }

    /** Reads "Duration: 00:03:21.50" from ffmpeg output; 0 when absent. */
    public static double parseFfmpegDuration(String ffmpegOutput) {
        Matcher m = DURATION.matcher(ffmpegOutput);
        if (!m.find()) return 0;
        return Integer.parseInt(m.group(1)) * 3600 + Integer.parseInt(m.group(2)) * 60 + Double.parseDouble(m.group(3));
    }

    private static final Pattern YT_ID = Pattern.compile(
            "(?:youtu\\.be/|[?&]v=|/shorts/|/embed/|/live/|/v/)([A-Za-z0-9_-]{11})(?![A-Za-z0-9_-])");

    /**
     * Any YouTube link (youtu.be with ?si=, shorts, music, playlist context, timestamps) becomes
     * https://www.youtube.com/watch?v=ID, which yt-dlp handles most reliably. Other links are kept as is.
     */
    public static String normalizeYoutubeUrl(String url) {
        String u = url.trim();
        if (!u.toLowerCase().contains("youtu")) return u;
        Matcher m = YT_ID.matcher(u);
        return m.find() ? "https://www.youtube.com/watch?v=" + m.group(1) : u;
    }

    /** The 11-character video id of a YouTube link, or null. */
    public static String youtubeId(String url) {
        if (url == null || !url.toLowerCase().contains("youtu")) return null;
        Matcher m = YT_ID.matcher(url.trim());
        return m.find() ? m.group(1) : null;
    }

    /** Anything that is not a link is a song name to search for. */
    public static boolean isSearch(String input) {
        String u = input.trim().toLowerCase();
        return !u.isEmpty() && !looksLikeYoutube(u) && !u.startsWith("http://") && !u.startsWith("https://")
                && !u.contains("youtube.com/") && !u.contains("youtu.be/");
    }

    public static boolean looksLikeYoutube(String url) {
        String u = url.trim().toLowerCase();
        return u.startsWith("http://") || u.startsWith("https://")
                || u.startsWith("youtu") || u.startsWith("www.youtu") || u.startsWith("music.youtu");
    }
}
