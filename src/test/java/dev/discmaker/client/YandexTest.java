package dev.discmaker.client;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;

import static org.junit.jupiter.api.Assertions.*;

class YandexTest {

    @Test
    void links() {
        assertTrue(Yandex.isTrackLink("https://music.yandex.ru/album/14599232/track/609676"));
        assertTrue(Yandex.isTrackLink("https://music.yandex.com/track/609676?utm_source=x"));
        assertFalse(Yandex.isTrackLink("https://music.yandex.ru/album/14599232"));
        assertFalse(Yandex.isTrackLink("Rick Astley"));
        assertEquals("609676", Yandex.trackId("https://music.yandex.ru/album/14599232/track/609676"));
    }

    @Test
    void parsesSearch() {
        String json = """
                {"result":{"tracks":{"results":[
                 {"id":1,"title":"Gone","available":false,"albums":[{"id":5}],"artists":[{"name":"X"}]},
                 {"id":609676,"title":"Never Gonna Give You Up","available":true,"durationMs":212740,
                  "albums":[{"id":14599232}],"artists":[{"name":"Rick Astley"}]}]}}}""";
        Yandex.Track t = Yandex.firstTrack(json);
        assertEquals("https://music.yandex.ru/album/14599232/track/609676", t.link());
        assertEquals("Rick Astley - Never Gonna Give You Up", t.name());
        assertEquals(212, t.durationSec());
        assertNull(Yandex.firstTrack("{\"result\":{}}"));
    }

    @Test
    @EnabledIfEnvironmentVariable(named = "DISC_LIVE", matches = ".+")
    void liveSearch() throws Exception {
        Yandex.Track t = Yandex.search("кино группа крови");
        System.out.println("LIVE " + t);
        assertTrue(t.link().contains("/track/"));
    }
}
