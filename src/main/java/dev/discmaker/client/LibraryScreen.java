package dev.discmaker.client;

import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.screens.ConfirmScreen;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.server.dialog.ActionButton;
import net.minecraft.world.item.ItemStack;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;

/**
 * The /music library, made comfortable: own music and clients' orders on separate tabs, search,
 * how many discs each track is on, several copies at once, and a warning before deleting a track
 * that discs were written with (they would go silent).
 */
final class LibraryScreen extends Screen {

    private static final int LIMIT = 1000;
    private static final int ROW = 22;
    private static final int LIST_TOP = 62;

    private static TrackBook.Owner tab = TrackBook.Owner.MY;
    private static String query = "";
    private static int scroll;
    private static int copies = 1;

    private EditBox search;
    private final List<LibraryHook.Track> shown = new ArrayList<>();
    private String note = "";
    private int lastBlanks = -1;
    private long noteUntil;

    LibraryScreen() {
        super(Component.literal("Библиотека музыки"));
    }

    private int panelW() {
        return Math.min(440, width - 16);
    }

    private int x0() {
        return (width - panelW()) / 2;
    }

    private int rows() {
        return Math.max(1, (height - LIST_TOP - 52) / ROW);
    }

    /** Presses a button of the server's window. */
    static void fire(ClickEvent e) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.player != null) defaultHandleGameClickEvent(e, mc, mc.gui.screen());
    }

    private static void press(ActionButton b) {
        LibraryHook.event(b).ifPresent(LibraryScreen::fire);
    }

    @Override
    protected void init() {
        if (search == null) {
            search = new EditBox(font, 0, 0, 10, 18, Component.literal("Поиск"));
            search.setHint(Component.literal("поиск").withStyle(ChatFormatting.DARK_GRAY));
            search.setValue(query);
            search.setResponder(s -> {
                query = s;
                scroll = 0;
                rebuild();
            });
        }
        rebuild();
    }

    private void rebuild() {
        boolean searchFocused = getFocused() == search;
        clearWidgets();
        LibraryHook.Library lib = LibraryHook.current;
        int x = x0(), w = panelW();
        if (lib == null) {
            addRenderableWidget(Button.builder(Component.literal("Закрыть"), b -> onClose()).bounds(x, height - 26, w, 20).build());
            return;
        }

        int my = 0, client = 0;
        for (LibraryHook.Track t : lib.tracks()) {
            if (TrackBook.owner(t.name()) == TrackBook.Owner.CLIENT) client++;
            else my++;
        }
        addRenderableWidget(tabButton("Моё (" + my + ")", TrackBook.Owner.MY, x, 100));
        addRenderableWidget(tabButton("Клиенты (" + client + ")", TrackBook.Owner.CLIENT, x + 104, 110));
        search.setX(x + 218);
        search.setY(21);
        search.setWidth(w - 218 - 48);
        addRenderableWidget(search);
        if (searchFocused) setFocused(search);
        int blanks = LibraryHook.blanksInHotbar();
        addRenderableWidget(Button.builder(Component.literal("×" + copies), b -> {
                    copies = copies >= Math.max(1, Math.min(9, blanks)) ? 1 : copies + 1;
                    rebuild();
                }).bounds(x + w - 44, 20, 44, 20)
                .tooltip(Tooltip.create(Component.literal("Сколько копий записать за один клик по треку.\n"
                        + "Мод сам берёт пустые пластинки и рога из хотбара (сейчас там " + blanks + ")")))
                .build());

        shown.clear();
        String q = query.trim().toLowerCase(Locale.ROOT);
        for (LibraryHook.Track t : lib.tracks()) {
            if (TrackBook.owner(t.name()) != tab) continue;
            if (!q.isEmpty() && !t.name().toLowerCase(Locale.ROOT).contains(q)) continue;
            shown.add(t);
        }
        scroll = Math.clamp(scroll, 0, Math.max(0, shown.size() - rows()));
        for (int i = 0; i < rows() && scroll + i < shown.size(); i++) {
            LibraryHook.Track t = shown.get(scroll + i);
            int y = LIST_TOP + i * ROW;
            int n = TrackBook.written(t.name());
            addRenderableWidget(Button.builder(Component.literal("♪ " + t.name() + (n > 0 ? "  ·  " + n + " шт." : "")),
                            b -> write(t))
                    .bounds(x, y, w - 48, 20)
                    .tooltip(Tooltip.create(Component.literal("Записать на пластинку или рог"
                            + (copies > 1 ? " — " + copies + " шт. подряд" : "") + "\nЗаписано всего: " + n)))
                    .build());
            boolean toClient = tab == TrackBook.Owner.MY;
            addRenderableWidget(Button.builder(Component.literal(toClient ? "→" : "←"), b -> {
                        TrackBook.setOwner(t.name(), toClient ? TrackBook.Owner.CLIENT : TrackBook.Owner.MY);
                        rebuild();
                    }).bounds(x + w - 44, y, 20, 20)
                    .tooltip(Tooltip.create(Component.literal(toClient ? "Перенести в «Клиенты»" : "Перенести в «Моё»")))
                    .build());
            addRenderableWidget(Button.builder(Component.literal("✘").withStyle(ChatFormatting.RED), b -> askDelete(t))
                    .bounds(x + w - 20, y, 20, 20)
                    .tooltip(Tooltip.create(Component.literal("Удалить трек с сервера")))
                    .build());
        }

        // bottom row: new track, the server's own buttons (e.g. "+", pages), its window as it is, close
        List<Button> bottom = new ArrayList<>();
        bottom.add(Button.builder(Component.literal("Новый трек"), b -> minecraft.gui.setScreen(new DiscMakerScreen()))
                .tooltip(Tooltip.create(Component.literal("Меню Нум 9: YouTube, Яндекс Музыка или файл с ПК"))).build());
        for (ActionButton a : lib.other()) {
            bottom.add(Button.builder(a.button().label(), b -> press(a))
                    .tooltip(a.button().tooltip().map(Tooltip::create).orElse(null)).build());
        }
        bottom.add(Button.builder(Component.literal("Окно сервера"), b -> LibraryHook.openOriginal())
                .tooltip(Tooltip.create(Component.literal("Показать обычное окно библиотеки"))).build());
        bottom.add(Button.builder(Component.literal("Закрыть"), b -> onClose()).build());
        int bw = (w - 4 * (bottom.size() - 1)) / bottom.size();
        for (int i = 0; i < bottom.size(); i++) {
            Button b = bottom.get(i);
            b.setX(x + i * (bw + 4));
            b.setY(height - 26);
            b.setWidth(bw);
            addRenderableWidget(b);
        }
    }

    private Button tabButton(String text, TrackBook.Owner owner, int x, int w) {
        Button b = Button.builder(Component.literal(text).withStyle(tab == owner ? ChatFormatting.YELLOW : ChatFormatting.GRAY), btn -> {
            tab = owner;
            scroll = 0;
            rebuild();
        }).bounds(x, 20, w, 20).build();
        b.active = tab != owner;
        return b;
    }

    private void write(LibraryHook.Track t) {
        if (LibraryHook.copying()) {
            flash("Подождите, ещё идёт запись");
            return;
        }
        ItemStack hand = minecraft.player.getMainHandItem();
        if (copies == 1 && LibraryHook.writable(hand) && !LibraryHook.blank(hand)) {
            // a written disc in hand: the player wants to write it over
            Optional<ClickEvent> e = LibraryHook.event(t.write());
            e.ifPresent(LibraryScreen::fire);
            TrackBook.addWritten(t.name());
            flash("Записываю «" + t.name() + "»");
            return;
        }
        if (LibraryHook.blanksInHotbar() == 0) {
            flash("Положите в хотбар пустую пластинку или козий рог");
            return;
        }
        LibraryHook.startCopies(t.name(), copies);
    }

    private void askDelete(LibraryHook.Track t) {
        int n = TrackBook.written(t.name());
        boolean client = TrackBook.owner(t.name()) == TrackBook.Owner.CLIENT;
        Component msg = Component.literal((n > 0 ? "С этим треком записано пластинок и рогов: " + n + ". " : "")
                + (client ? "Это трек клиента. " : "")
                + "После удаления все пластинки с ним замолчат, в том числе проданные. Вернуть нельзя.");
        minecraft.gui.setScreen(new ConfirmScreen(yes -> {
            if (yes) {
                press(t.delete());
                TrackBook.remove(t.name());
                LibraryHook.Library lib = LibraryHook.current;
                if (lib != null) lib.tracks().remove(t);
            }
            minecraft.gui.setScreen(this);
        }, Component.literal("Удалить «" + t.name() + "»?").withStyle(n > 0 || client ? ChatFormatting.RED : ChatFormatting.WHITE),
                msg, Component.literal("Удалить"), Component.literal("Отмена")));
    }

    private void flash(String s) {
        note = s;
        noteUntil = System.currentTimeMillis() + 5000;
    }

    @Override
    public boolean mouseScrolled(double mx, double my, double h, double v) {
        int before = scroll;
        scroll = Math.clamp(scroll - (int) Math.signum(v), 0, Math.max(0, shown.size() - rows()));
        if (scroll != before) rebuild();
        return true;
    }

    @Override
    public void extractRenderState(GuiGraphicsExtractor g, int mouseX, int mouseY, float delta) {
        int x = x0(), w = panelW();
        g.fill(x - 6, 2, x + w + 6, height - 2, 0xC0000000);
        super.extractRenderState(g, mouseX, mouseY, delta);
        LibraryHook.Library lib = LibraryHook.current;
        int total = lib == null ? 0 : lib.total();
        g.centeredText(font, "Библиотека музыки · " + total + " / " + LIMIT, width / 2, 7,
                total >= LIMIT * 0.9 ? 0xFFFF5555 : 0xFFFFC857);
        String status;
        int color;
        if (System.currentTimeMillis() < noteUntil) {
            status = note;
            color = 0xFFFFFF55;
        } else if (LibraryHook.copying() || !LibraryHook.copyStatus.isEmpty()) {
            status = LibraryHook.copyStatus;
            color = 0xFF55FF55;
        } else {
            ItemStack hand = minecraft.player == null ? ItemStack.EMPTY : minecraft.player.getMainHandItem();
            int blanks = LibraryHook.blanksInHotbar();
            boolean ready = LibraryHook.writable(hand) || blanks > 0;
            status = ready ? "Нажмите на трек — запишется на пластинку или рог (пустых в хотбаре: " + blanks + ")"
                    : "Положите в хотбар пустую пластинку или козий рог";
            color = ready ? 0xFF909090 : 0xFFFFAA33;
        }
        g.centeredText(font, status, width / 2, 47, color);
        if (lib != null && shown.isEmpty()) {
            g.centeredText(font, query.isBlank() ? (tab == TrackBook.Owner.MY ? "Здесь пока пусто"
                            : "Здесь пока пусто. Стрелка → у трека переносит его сюда")
                    : "Ничего не найдено", width / 2, LIST_TOP + 20, 0xFF909090);
        }
        if (shown.size() > rows()) {
            g.text(font, (scroll + 1) + "–" + Math.min(shown.size(), scroll + rows()) + " из " + shown.size()
                    + " (колесо мыши)", x, height - 38, 0xFF707070);
        }
    }

    @Override
    public void tick() {
        super.tick();
        // keep the "×N" hint and status in step with the hotbar
        int blanks = LibraryHook.blanksInHotbar();
        if (blanks != lastBlanks && getFocused() != search) {
            lastBlanks = blanks;
            rebuild();
        }
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }
}
