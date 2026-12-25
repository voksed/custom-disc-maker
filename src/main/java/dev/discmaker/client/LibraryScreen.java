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

    /** Sidebar choice: ALL, "" (no folder) or a folder name. */
    private static final String ALL = "\u0000all";
    private static final int SIDE = 118;
    private static String folderSel = ALL;
    private static int folderScroll;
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
        return Math.min(500, width - 16);
    }

    private int x0() {
        return (width - panelW()) / 2;
    }

    private int rows() {
        return Math.max(1, (height - LIST_TOP - 52) / ROW);
    }

    private int listX() {
        return x0() + SIDE + 6;
    }

    private int listW() {
        return panelW() - SIDE - 6;
    }

    /** Folder buttons that fit in the sidebar above its tool row. */
    private int folderRows() {
        return Math.max(1, (height - 52 - 24 - 44) / ROW);
    }

    private static boolean in(LibraryHook.Track t, String sel) {
        return sel.equals(ALL) || TrackBook.folder(t.name()).equalsIgnoreCase(sel);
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
        if (lib == null) {
            int x = x0(), w = panelW();
            addRenderableWidget(Button.builder(Component.literal("Закрыть"), b -> onClose()).bounds(x, height - 26, w, 20).build());
            return;
        }

        int x = listX(), w = listW();
        sidebar(lib);
        search.setX(x);
        search.setY(21);
        search.setWidth(w - 48);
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
            if (!in(t, folderSel)) continue;
            if (!q.isEmpty() && !t.name().toLowerCase(Locale.ROOT).contains(q)) continue;
            shown.add(t);
        }
        scroll = Math.clamp(scroll, 0, Math.max(0, shown.size() - rows()));
        for (int i = 0; i < rows() && scroll + i < shown.size(); i++) {
            LibraryHook.Track t = shown.get(scroll + i);
            int y = LIST_TOP + i * ROW;
            int n = TrackBook.written(t.name());
            String f = TrackBook.folder(t.name());
            String label = "♪ " + t.name() + (n > 0 ? "  ·  " + n + " шт." : "");
            addRenderableWidget(Button.builder(folderSel.equals(ALL) && !f.isEmpty()
                                    ? Component.literal(label).append(Component.literal("  [" + f + "]").withStyle(ChatFormatting.DARK_GRAY))
                                    : Component.literal(label),
                            b -> write(t))
                    .bounds(x, y, w - 48, 20)
                    .tooltip(Tooltip.create(Component.literal("Записать на пластинку или рог"
                            + (copies > 1 ? " — " + copies + " шт. подряд" : "") + "\nЗаписано всего: " + n
                            + "\nПапка: " + (f.isEmpty() ? "нет" : f))))
                    .build());
            addRenderableWidget(Button.builder(Component.literal("→"), b -> minecraft.gui.setScreen(new FolderPickScreen(this, t.name())))
                    .bounds(x + w - 44, y, 20, 20)
                    .tooltip(Tooltip.create(Component.literal("Перенести в папку")))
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
        x = x0();
        w = panelW();
        int bw = (w - 4 * (bottom.size() - 1)) / bottom.size();
        for (int i = 0; i < bottom.size(); i++) {
            Button b = bottom.get(i);
            b.setX(x + i * (bw + 4));
            b.setY(height - 26);
            b.setWidth(bw);
            addRenderableWidget(b);
        }
    }

    private void sidebar(LibraryHook.Library lib) {
        int x = x0();
        List<String> folders = TrackBook.folders();
        if (!folderSel.equals(ALL) && !folderSel.isEmpty() && folders.stream().noneMatch(folderSel::equalsIgnoreCase)) folderSel = ALL;
        List<String> items = new ArrayList<>();
        items.add(ALL);
        items.add("");
        items.addAll(folders);
        int fit = folderRows();
        folderScroll = Math.clamp(folderScroll, 0, Math.max(0, items.size() - fit));
        for (int i = 0; i < fit && folderScroll + i < items.size(); i++) {
            String f = items.get(folderScroll + i);
            int n = 0;
            for (LibraryHook.Track t : lib.tracks()) if (in(t, f)) n++;
            String name = f.equals(ALL) ? "Все" : f.isEmpty() ? "Без папки" : "▸ " + f;
            boolean sel = f.equalsIgnoreCase(folderSel);
            Button b = Button.builder(Component.literal(name + " (" + n + ")")
                            .withStyle(sel ? ChatFormatting.YELLOW : f.equals(ALL) || f.isEmpty() ? ChatFormatting.GRAY : ChatFormatting.WHITE),
                    btn -> {
                        folderSel = f;
                        scroll = 0;
                        rebuild();
                    }).bounds(x, 20 + i * ROW, SIDE, 20).build();
            b.active = !sel;
            addRenderableWidget(b);
        }
        int ty = height - 52 - 22;
        addRenderableWidget(Button.builder(Component.literal("+ Папка"), b -> minecraft.gui.setScreen(new NameScreen(this,
                        "Новая папка", "", name -> {
                            String f = TrackBook.addFolder(name);
                            if (!f.isEmpty()) folderSel = f;
                        })))
                .bounds(x, ty - 22, SIDE, 20)
                .tooltip(Tooltip.create(Component.literal("Папка или альбом. Хранится только у тебя на ПК, на сервер не влияет")))
                .build());
        boolean own = !folderSel.equals(ALL) && !folderSel.isEmpty();
        int bw = (SIDE - 6) / 4;
        Button[] tools = {
                Button.builder(Component.literal("✎"), b -> minecraft.gui.setScreen(new NameScreen(this,
                                "Переименовать папку", folderSel, name -> folderSel = TrackBook.renameFolder(folderSel, name))))
                        .tooltip(Tooltip.create(Component.literal("Переименовать папку"))).build(),
                Button.builder(Component.literal("▲"), b -> {
                    TrackBook.moveFolder(folderSel, -1);
                    rebuild();
                }).tooltip(Tooltip.create(Component.literal("Папку выше"))).build(),
                Button.builder(Component.literal("▼"), b -> {
                    TrackBook.moveFolder(folderSel, 1);
                    rebuild();
                }).tooltip(Tooltip.create(Component.literal("Папку ниже"))).build(),
                Button.builder(Component.literal("✘").withStyle(ChatFormatting.RED), b -> askDeleteFolder())
                        .tooltip(Tooltip.create(Component.literal("Удалить папку. Треки останутся, просто без папки"))).build()
        };
        for (int i = 0; i < tools.length; i++) {
            tools[i].setX(x + i * (bw + 2));
            tools[i].setY(ty);
            tools[i].setWidth(bw);
            tools[i].active = own;
            addRenderableWidget(tools[i]);
        }
    }

    private void askDeleteFolder() {
        String f = folderSel;
        minecraft.gui.setScreen(new ConfirmScreen(yes -> {
            if (yes) {
                TrackBook.removeFolder(f);
                folderSel = ALL;
            }
            minecraft.gui.setScreen(this);
        }, Component.literal("Удалить папку «" + f + "»?"),
                Component.literal("Треки из неё не удалятся — они будут в «Без папки»."),
                Component.literal("Удалить"), Component.literal("Отмена")));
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
        if (mx < listX() - 3) {
            int before = folderScroll;
            folderScroll = Math.max(0, folderScroll - (int) Math.signum(v));
            if (folderScroll != before) rebuild();
            return true;
        }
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
        g.centeredText(font, font.plainSubstrByWidth(status, listW()), listX() + listW() / 2, 47, color);
        if (lib != null && shown.isEmpty()) {
            g.centeredText(font, query.isBlank() ? (folderSel.equals(ALL) ? "Здесь пока пусто"
                            : "Пусто. Стрелка → у трека переносит его в папку")
                    : "Ничего не найдено", listX() + listW() / 2, LIST_TOP + 20, 0xFF909090);
        }
        if (shown.size() > rows()) {
            g.text(font, (scroll + 1) + "–" + Math.min(shown.size(), scroll + rows()) + " из " + shown.size()
                    + " (колесо мыши)", listX(), height - 38, 0xFF707070);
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
