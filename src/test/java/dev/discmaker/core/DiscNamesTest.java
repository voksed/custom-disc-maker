package dev.discmaker.core;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class DiscNamesTest {

    @Test
    void youtubeIdAndSearch() {
        assertEquals("0fxU_XmgvaM", DiscNames.youtubeId("https://youtu.be/0fxU_XmgvaM?si=40d6AB15niy3svpy"));
        assertEquals("0fxU_XmgvaM", DiscNames.youtubeId("https://www.youtube.com/watch?list=PL1&v=0fxU_XmgvaM"));
        assertEquals(null, DiscNames.youtubeId("Wham Last Christmas"));
        org.junit.jupiter.api.Assertions.assertTrue(DiscNames.isSearch("Wham Last Christmas"));
        org.junit.jupiter.api.Assertions.assertTrue(DiscNames.isSearch("Кино — Группа крови"));
        org.junit.jupiter.api.Assertions.assertFalse(DiscNames.isSearch("https://youtu.be/0fxU_XmgvaM"));
        org.junit.jupiter.api.Assertions.assertFalse(DiscNames.isSearch("youtube.com/watch?v=0fxU_XmgvaM"));
        org.junit.jupiter.api.Assertions.assertFalse(DiscNames.isSearch("   "));
    }

    @Test
    void sanitizeMatchesScript() {
        assertEquals("Never_Gonna_Give_You_Up", DiscNames.sanitize("Never Gonna Give You Up!"));
        assertEquals("track", DiscNames.sanitize("!!!"));
        assertEquals("a_b-c", DiscNames.sanitize("__a  b-c__"));
    }

    @Test
    void cyrillicIsTransliterated() {
        assertEquals("Kino_Gruppa_krovi", DiscNames.sanitize("Кино — Группа крови"));
        assertEquals("Schelkunchik", DiscNames.sanitize("Щелкунчик"));
    }

    @Test
    void randomFileNameIsHexAndUnique() {
        java.util.Set<String> seen = new java.util.HashSet<>();
        for (int i = 0; i < 1000; i++) {
            String n = DiscNames.randomFileName();
            org.junit.jupiter.api.Assertions.assertTrue(n.matches("[0-9a-f]{12}\\.mp3"), n);
            org.junit.jupiter.api.Assertions.assertTrue(seen.add(n), n);
        }
    }

    @Test
    void randomTitleLooksRight() {
        for (int i = 0; i < 100; i++) {
            String t = DiscNames.randomTitle();
            org.junit.jupiter.api.Assertions.assertTrue(t.matches("\\S+ \\S+ #\\d{4}"), t);
            assertEquals(t, DiscNames.quoteSafe(t));
        }
    }

    @Test
    void normalizesYoutubeLinks() {
        String w = "https://www.youtube.com/watch?v=0fxU_XmgvaM";
        assertEquals(w, DiscNames.normalizeYoutubeUrl("https://youtu.be/0fxU_XmgvaM?si=40d6AB15niy3svpy"));
        assertEquals(w, DiscNames.normalizeYoutubeUrl(" https://music.youtube.com/watch?v=0fxU_XmgvaM&list=RD1 "));
        assertEquals(w, DiscNames.normalizeYoutubeUrl("https://www.youtube.com/watch?list=PL1&v=0fxU_XmgvaM&t=30s"));
        assertEquals(w, DiscNames.normalizeYoutubeUrl("https://youtube.com/shorts/0fxU_XmgvaM?feature=share"));
        assertEquals("https://example.com/a.mp3", DiscNames.normalizeYoutubeUrl("https://example.com/a.mp3"));
    }

    @Test
    void fileNameIsCutTo25() {
        assertEquals("abcdefghijklmnopqrstuvwxy.mp3", DiscNames.fileName("abcdefghijklmnopqrstuvwxyz"));
    }

    @Test
    void bitrateFitsLimit() {
        long max = 6L * 1024 * 1024;
        assertEquals(192, DiscNames.pickBitrate(180, max));   // 3 min
        assertEquals(128, DiscNames.pickBitrate(0, max));     // unknown
        assertEquals(64, DiscNames.pickBitrate(600, max));    // 10 min -> ~79.7 kbps max
        assertEquals(8, DiscNames.pickBitrate(100000, max));
        assertEquals(160, DiscNames.lowerBitrate(192));
        assertEquals(-1, DiscNames.lowerBitrate(8));
    }

    @Test
    void parsesFfmpegDuration() {
        assertEquals(201.5, DiscNames.parseFfmpegDuration("  Duration: 00:03:21.50, start: 0.0, bitrate: 128 kb/s"), 1e-9);
        assertEquals(0, DiscNames.parseFfmpegDuration("no such thing"));
    }
}
