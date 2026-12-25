package dev.discmaker.client;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class TrackBookFormatTest {

    @Test
    void oldFormatClientGoesToClients() {
        assertEquals(TrackBook.CLIENTS, TrackBook.folderOf("client,3"));
        assertEquals(3, TrackBook.writtenOf("client,3"));
        assertEquals("", TrackBook.folderOf("my,0"));
    }

    @Test
    void newFormatKeepsFolder() {
        String v = TrackBook.valueOf("Рок, панк", 5);
        assertEquals("my,5,Рок, панк", v);
        assertEquals("Рок, панк", TrackBook.folderOf(v));
        assertEquals(5, TrackBook.writtenOf(v));
        assertEquals("client,1,Клиенты", TrackBook.valueOf("клиенты", 1).replace("клиенты", "Клиенты"));
        assertEquals("", TrackBook.folderOf(TrackBook.valueOf("", 0)));
    }

    @Test
    void cleanCuts() {
        assertEquals("a b", TrackBook.clean("  a\nb "));
        assertEquals(32, TrackBook.clean("x".repeat(50)).length());
    }
}
