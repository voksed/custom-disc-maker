package dev.discmaker.client;

import net.minecraft.ChatFormatting;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

import java.util.ArrayList;
import java.util.List;

/** Picks the folder for one track. */
final class FolderPickScreen extends Screen {

    private final Screen parent;
    private final String track;
    private int scroll;

    FolderPickScreen(Screen parent, String track) {
        super(Component.literal("Куда перенести"));
        this.parent = parent;
        this.track = track;
    }

    private int perColumn() {
        return Math.max(1, (height - 40 - 56) / 22);
    }

    @Override
    protected void init() {
        clearWidgets();
        String now = TrackBook.folder(track);
        List<String> items = new ArrayList<>();
        items.add("");
        items.addAll(TrackBook.folders());
        int cols = items.size() > perColumn() ? 2 : 1;
        int bw = 150, gap = 6, total = cols * bw + (cols - 1) * gap, x0 = (width - total) / 2;
        int fit = perColumn() * cols;
        scroll = Math.clamp(scroll, 0, Math.max(0, items.size() - fit));
        for (int i = 0; i < fit && scroll + i < items.size(); i++) {
            String f = items.get(scroll + i);
            boolean cur = f.equalsIgnoreCase(now);
            Button b = Button.builder(Component.literal(f.isEmpty() ? "Без папки" : f)
                            .withStyle(cur ? ChatFormatting.YELLOW : f.isEmpty() ? ChatFormatting.GRAY : ChatFormatting.WHITE),
                    btn -> {
                        TrackBook.setFolder(track, f);
                        onClose();
                    }).bounds(x0 + (i / perColumn()) * (bw + gap), 40 + (i % perColumn()) * 22, bw, 20).build();
            b.active = !cur;
            addRenderableWidget(b);
        }
        int y = height - 30;
        addRenderableWidget(Button.builder(Component.literal("+ Новая папка"), b -> minecraft.gui.setScreen(new NameScreen(parent,
                "Новая папка для «" + track + "»", "", name -> TrackBook.setFolder(track, TrackBook.addFolder(name)))))
                .bounds(width / 2 - 152, y, 150, 20).build());
        addRenderableWidget(Button.builder(Component.literal("Отмена"), b -> onClose()).bounds(width / 2 + 2, y, 150, 20).build());
    }

    @Override
    public boolean mouseScrolled(double mx, double my, double h, double v) {
        int before = scroll;
        scroll = Math.max(0, scroll - (int) Math.signum(v) * 2);
        if (scroll != before) init();
        return true;
    }

    @Override
    public void onClose() {
        minecraft.gui.setScreen(parent);
    }

    @Override
    public void extractRenderState(GuiGraphicsExtractor g, int mouseX, int mouseY, float delta) {
        super.extractRenderState(g, mouseX, mouseY, delta);
        g.centeredText(font, "Куда перенести «" + track + "»", width / 2, 18, 0xFFFFC857);
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }
}
