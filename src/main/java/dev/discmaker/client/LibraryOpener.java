package dev.discmaker.client;

import net.minecraft.nbt.Tag;
import net.minecraft.nbt.TagParser;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.resources.Identifier;

import java.util.Optional;

/** Keeps the "[Открыть библиотеку]" chat button between games, so the menu can open the library. */
final class LibraryOpener {

    private LibraryOpener() {
    }

    static String save(ClickEvent e) {
        if (e instanceof ClickEvent.RunCommand r) return "cmd:" + r.command();
        if (e instanceof ClickEvent.Custom c) {
            return "custom:" + c.id() + "|" + c.payload().map(Tag::toString).orElse("");
        }
        return "";
    }

    static ClickEvent load(String s) {
        try {
            if (s.startsWith("cmd:")) return new ClickEvent.RunCommand(s.substring(4));
            if (s.startsWith("custom:")) {
                String rest = s.substring(7);
                int bar = rest.indexOf('|');
                String id = bar < 0 ? rest : rest.substring(0, bar);
                String payload = bar < 0 ? "" : rest.substring(bar + 1);
                Optional<Tag> tag = payload.isEmpty() ? Optional.empty()
                        : Optional.of(TagParser.parseCompoundFully(payload));
                return new ClickEvent.Custom(Identifier.parse(id), tag);
            }
        } catch (Exception e) {
            DiscMakerClient.LOG.warn("Cannot restore the library button from {}", s, e);
        }
        return null;
    }
}
