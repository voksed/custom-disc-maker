package dev.discmaker.client;

import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.server.dialog.ActionButton;
import net.minecraft.server.dialog.CommonButtonData;
import net.minecraft.server.dialog.CommonDialogData;
import net.minecraft.server.dialog.DialogAction;
import net.minecraft.server.dialog.MultiActionDialog;
import net.minecraft.server.dialog.action.StaticAction;
import net.minecraft.server.dialog.body.DialogBody;
import net.minecraft.server.dialog.body.PlainMessage;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;

class LibraryParseTest {

    @BeforeAll
    static void bootstrap() {
        net.minecraft.SharedConstants.tryDetectVersion();
        net.minecraft.server.Bootstrap.bootStrap();
    }

    private static ActionButton button(String label, String id) {
        return new ActionButton(new CommonButtonData(Component.literal(label), 150),
                Optional.of(new StaticAction(new ClickEvent.Custom(Identifier.parse("music:" + id), Optional.empty()))));
    }

    private static MultiActionDialog dialog(String title, List<ActionButton> actions) {
        List<DialogBody> body = List.of(new PlainMessage(Component.literal("Треков в библиотеке: 2"), 200));
        return new MultiActionDialog(new CommonDialogData(Component.literal(title), Optional.empty(), true, false,
                DialogAction.CLOSE, body, List.of()), actions, Optional.of(button("Закрыть", "close")), 2);
    }

    @Test
    void readsTracksAndDeleteButtons() {
        LibraryHook.Library lib = LibraryHook.parse(dialog("Библиотека музыки", List.of(
                button("♪ test1", "w1"), button("✘", "d1"),
                button("♪ кино группа крови", "w2"), button("✘", "d2"),
                button("+", "add"))), null);
        assertNotNull(lib);
        assertEquals(2, lib.total());
        assertEquals(List.of("test1", "кино группа крови"), lib.tracks().stream().map(LibraryHook.Track::name).toList());
        assertEquals("music:d2", ((ClickEvent.Custom) LibraryHook.event(lib.tracks().get(1).delete()).orElseThrow()).id().toString());
        assertEquals(1, lib.other().size());
        assertNull(LibraryHook.parse(dialog("Что-то другое", List.of(button("a", "a"))), null));
    }

    @Test
    void labels() {
        assertTrue(LibraryHook.isDelete("✘"));
        assertTrue(LibraryHook.isDelete(" ❌ "));
        assertFalse(LibraryHook.isDelete("♪ test"));
        assertEquals("кино", LibraryHook.trackName("♪ кино"));
    }

    @Test
    void openerRoundTrip() {
        ClickEvent e = new ClickEvent.RunCommand("/music library");
        assertEquals(e, LibraryOpener.load(LibraryOpener.save(e)));
        ClickEvent c = new ClickEvent.Custom(Identifier.parse("vb:music_open"), Optional.empty());
        assertEquals(c, LibraryOpener.load(LibraryOpener.save(c)));
    }
}
