package dev.discmaker.client;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class DiscErrorTest {

    @Test
    void classifiesYoutubeErrors() {
        assertEquals(DiscError.Code.DM_203, DiscError.classifyYoutube("ERROR: [youtube] x: Sign in to confirm you're not a bot"));
        assertEquals(DiscError.Code.DM_204, DiscError.classifyYoutube("ERROR: Sign in to confirm your age"));
        assertEquals(DiscError.Code.DM_202, DiscError.classifyYoutube("ERROR: unable to download video data: HTTP Error 403: Forbidden"));
        assertEquals(DiscError.Code.DM_205, DiscError.classifyYoutube("ERROR: [youtube] x: Private video"));
        assertEquals(DiscError.Code.DM_201, DiscError.classifyYoutube("ERROR: Unable to download webpage: <urlopen error [WinError 10060] ...>"));
        assertEquals(DiscError.Code.DM_201, DiscError.classifyYoutube("ERROR: ... Read timed out. (read timeout=30)"));
        assertEquals(DiscError.Code.DM_207, DiscError.classifyYoutube("ERROR: This live event will begin in 3 hours"));
        assertEquals(DiscError.Code.DM_299, DiscError.classifyYoutube("ERROR: something new"));
    }

    @Test
    void parsesCodes() {
        assertEquals(DiscError.Code.DM_201, DiscError.Code.parse("DM-201"));
        assertEquals(DiscError.Code.DM_201, DiscError.Code.parse("dm_201"));
        assertEquals(DiscError.Code.DM_201, DiscError.Code.parse("201"));
        assertNull(DiscError.Code.parse("DM-999"));
        assertEquals("DM-401", DiscError.Code.DM_401.id());
    }

    @Test
    void messageHasCodeAndDetail() {
        assertEquals("DM-206: По запросу ничего не найдено («abc»)", new DiscError(DiscError.Code.DM_206, "«abc»").getMessage());
    }

    @Test
    void parsesHeaders() {
        List<String[]> h = Hosts.parseHeaders("Authorization: Bearer x:y; X-Test: 1;broken");
        assertEquals(2, h.size());
        assertEquals("Authorization", h.get(0)[0]);
        assertEquals("Bearer x:y", h.get(0)[1]);
        assertEquals("X-Test", h.get(1)[0]);
    }

    @Test
    void recognisesPaths() {
        assertTrue(DiscJob.looksLikePath("C:\\Music\\song.mp3"));
        assertTrue(DiscJob.looksLikePath("\"D:/a b/song.mp3\""));
        assertTrue(DiscJob.looksLikePath("/home/user/song.ogg"));
        assertFalse(DiscJob.looksLikePath("https://youtu.be/abc"));
        assertFalse(DiscJob.looksLikePath("Wham Last Christmas"));
        assertNull(DiscJob.localFile("C:\\definitely\\missing\\file.mp3"));
    }
}
