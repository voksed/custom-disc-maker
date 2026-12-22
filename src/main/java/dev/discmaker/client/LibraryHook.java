package dev.discmaker.client;

import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.screen.v1.ScreenEvents;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.dialog.DialogScreen;
import net.minecraft.core.component.DataComponents;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.server.dialog.ActionButton;
import net.minecraft.server.dialog.Dialog;
import net.minecraft.server.dialog.DialogAction;
import net.minecraft.server.dialog.MultiActionDialog;
import net.minecraft.server.dialog.body.DialogBody;
import net.minecraft.server.dialog.body.PlainMessage;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;

import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Replaces the server's "Библиотека музыки" window (a vanilla dialog sent by the /music plugin)
 * with {@link LibraryScreen}. The mod presses the dialog's own buttons, so nothing is sent that the
 * plugin would not get from a normal click. Also writes several copies one after another.
 */
final class LibraryHook {

    /** One track of the library: its button (write onto the item in hand) and its delete button. */
    record Track(String name, ActionButton write, ActionButton delete) {
    }

    /** The library as the server sent it last. */
    record Library(List<Track> tracks, List<ActionButton> other, Optional<ActionButton> exit, int total,
                   DialogAction after, DialogScreen<?> original) {
    }

    private static final Pattern TOTAL = Pattern.compile("(?i)(?:треков в библиотеке|tracks)[^0-9]*(\\d+)");

    static volatile Library current;
    /** The server window the player asked to see as it is. */
    private static Screen showOriginal;

    // copies: write the same track onto the next blank items of the hotbar
    private static String copyName;
    private static int copiesLeft, copiesDone, copySlot = -1, copyStep;
    private static ItemStack copyBefore = ItemStack.EMPTY;
    private static long copyDeadline;
    static volatile String copyStatus = "";

    private LibraryHook() {
    }

    static void register() {
        ScreenEvents.AFTER_INIT.register((mc, screen, w, h) -> {
            if (!(screen instanceof DialogScreen<?> ds) || screen == showOriginal) return;
            Library lib = parse(ds);
            if (lib == null) return;
            current = lib;
            mc.execute(() -> {
                if (mc.gui.screen() == screen) mc.gui.setScreen(new LibraryScreen());
            });
        });
        ClientTickEvents.END_CLIENT_TICK.register(mc -> tickCopies());
    }

    static void openOriginal() {
        Library lib = current;
        if (lib == null) return;
        showOriginal = lib.original();
        Minecraft.getInstance().gui.setScreen(lib.original());
    }

    private static Dialog dialogOf(DialogScreen<?> s) {
        try {
            Field f = DialogScreen.class.getDeclaredField("dialog");
            f.setAccessible(true);
            return (Dialog) f.get(s);
        } catch (ReflectiveOperationException | RuntimeException e) {
            for (Field f : DialogScreen.class.getDeclaredFields()) {
                if (!Dialog.class.isAssignableFrom(f.getType())) continue;
                try {
                    f.setAccessible(true);
                    return (Dialog) f.get(s);
                } catch (ReflectiveOperationException | RuntimeException ignored) {
                    // try the next field
                }
            }
            DiscMakerClient.LOG.warn("Cannot read the dialog of {}", s.getClass().getName(), e);
            return null;
        }
    }

    static boolean isDelete(String label) {
        String l = label.trim().toLowerCase(Locale.ROOT);
        return l.contains("✘") || l.contains("✗") || l.contains("❌") || l.contains("✖") || l.equals("×") || l.equals("x")
                || l.contains("удалить") || l.contains("delete");
    }

    static String trackName(String label) {
        return label.replaceFirst("^[\\s♪♫🎵🎶]+", "").trim();
    }

    private static Library parse(DialogScreen<?> s) {
        return parse(dialogOf(s), s);
    }

    /** null when the dialog is not the /music library. */
    static Library parse(Dialog d, DialogScreen<?> s) {
        if (!(d instanceof MultiActionDialog m)) return null;
        String title = m.common().title().getString().toLowerCase(Locale.ROOT);
        if (!title.contains("библиотека музыки") && !title.contains("music library")) return null;
        List<ActionButton> actions = m.actions();
        if (s != null) {
            StringBuilder dump = new StringBuilder();
            for (ActionButton a : actions) {
                dump.append(" [").append(a.button().label().getString()).append(" -> ")
                        .append(event(a).map(e -> e.getClass().getSimpleName()).orElse("-")).append("]");
            }
            DiscMakerClient.LOG.info("Library dialog: columns {}, after {}, buttons:{}", m.columns(), m.common().afterAction(), dump);
        }
        List<Track> tracks = new ArrayList<>();
        List<ActionButton> other = new ArrayList<>();
        for (int i = 0; i < actions.size(); i++) {
            ActionButton a = actions.get(i);
            String label = a.button().label().getString();
            if (!isDelete(label) && i + 1 < actions.size() && isDelete(actions.get(i + 1).button().label().getString())) {
                tracks.add(new Track(trackName(label), a, actions.get(i + 1)));
                i++;
            } else {
                other.add(a);
            }
        }
        int total = tracks.size();
        for (DialogBody b : m.common().body()) {
            if (!(b instanceof PlainMessage p)) continue;
            Matcher t = TOTAL.matcher(p.contents().getString());
            if (t.find()) total = Integer.parseInt(t.group(1));
        }
        return new Library(tracks, other, m.exitAction(), total, m.common().afterAction(), s);
    }

    static Optional<ClickEvent> event(ActionButton b) {
        return b.action().flatMap(a -> a.createAction(Map.of()));
    }

    /** A blank music disc or goat horn: an item the server has not written anything onto. */
    static boolean blank(ItemStack s) {
        return (s.has(DataComponents.JUKEBOX_PLAYABLE) || s.is(Items.GOAT_HORN)) && s.getComponentsPatch().isEmpty();
    }

    static boolean writable(ItemStack s) {
        return s.has(DataComponents.JUKEBOX_PLAYABLE) || s.is(Items.GOAT_HORN);
    }

    static int blanksInHotbar() {
        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null) return 0;
        int n = 0;
        for (int i = 0; i < Inventory.getSelectionSize(); i++) if (blank(mc.player.getInventory().getItem(i))) n += 1;
        return n;
    }

    static boolean copying() {
        return copyName != null;
    }

    /** Writes the track onto {@code count} blank discs/horns of the hotbar, one by one. */
    static void startCopies(String name, int count) {
        copyName = name;
        copiesLeft = count;
        copiesDone = 0;
        copyStep = 0;
        copyStatus = "Записываю...";
    }

    static void stopCopies(String why) {
        copyName = null;
        copyStatus = why;
    }

    private static void tickCopies() {
        if (copyName == null) return;
        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null || mc.getConnection() == null) {
            stopCopies("");
            return;
        }
        Inventory inv = mc.player.getInventory();
        long now = System.currentTimeMillis();
        switch (copyStep) {
            case 0 -> { // pick the next blank item
                if (copiesLeft <= 0) {
                    stopCopies("Готово: записано " + copiesDone + " шт.");
                    return;
                }
                int slot = blank(inv.getSelectedItem()) ? inv.getSelectedSlot() : -1;
                for (int i = 0; slot < 0 && i < Inventory.getSelectionSize(); i++) if (blank(inv.getItem(i))) slot = i;
                if (slot < 0) {
                    stopCopies("Записано " + copiesDone + " шт. — в хотбаре кончились пустые пластинки и рога");
                    return;
                }
                inv.setSelectedSlot(slot);
                copySlot = slot;
                copyBefore = inv.getItem(slot).copy();
                copyDeadline = now + 250; // the game sends the new slot to the server on its next tick
                copyStep = 1;
            }
            case 1 -> {
                if (now < copyDeadline) return;
                Track t = find(copyName);
                if (t == null) {
                    stopCopies("Трека «" + copyName + "» нет в библиотеке");
                    return;
                }
                Optional<ClickEvent> e = event(t.write());
                if (e.isEmpty()) {
                    stopCopies("У кнопки трека нет действия");
                    return;
                }
                LibraryScreen.fire(e.get());
                copyDeadline = now + 5000;
                copyStep = 2;
                copyStatus = "Записываю: " + (copiesDone + 1) + " из " + (copiesDone + copiesLeft) + "...";
            }
            default -> { // wait until the server has written the item
                boolean changed = !ItemStack.matches(inv.getItem(copySlot), copyBefore);
                if (!changed && now < copyDeadline) return;
                if (!changed) {
                    stopCopies("Сервер не записал пластинку (записано " + copiesDone + " шт.)");
                    return;
                }
                TrackBook.addWritten(copyName);
                copiesDone++;
                copiesLeft--;
                copyStep = 0;
            }
        }
    }

    static Track find(String name) {
        Library lib = current;
        if (lib == null) return null;
        for (Track t : lib.tracks()) if (t.name().equalsIgnoreCase(name)) return t;
        return null;
    }
}
