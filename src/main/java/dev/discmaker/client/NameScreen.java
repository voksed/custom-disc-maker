package dev.discmaker.client;

import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

import java.util.function.Consumer;

/** Asks for a folder name, then goes back to the library. */
final class NameScreen extends Screen {

    private final Screen parent;
    private final String initial;
    private final Consumer<String> done;
    private EditBox box;

    NameScreen(Screen parent, String title, String initial, Consumer<String> done) {
        super(Component.literal(title));
        this.parent = parent;
        this.initial = initial;
        this.done = done;
    }

    @Override
    protected void init() {
        int w = Math.min(220, width - 20), x = (width - w) / 2, y = height / 2 - 20;
        String old = box == null ? initial : box.getValue();
        box = new EditBox(font, x, y, w, 20, Component.literal("Название"));
        box.setMaxLength(32);
        box.setValue(old);
        addRenderableWidget(box);
        setInitialFocus(box);
        addRenderableWidget(Button.builder(Component.literal("Готово"), b -> ok()).bounds(x, y + 26, w / 2 - 2, 20).build());
        addRenderableWidget(Button.builder(Component.literal("Отмена"), b -> onClose()).bounds(x + w / 2 + 2, y + 26, w / 2 - 2, 20).build());
    }

    private void ok() {
        String v = TrackBook.clean(box.getValue());
        if (!v.isEmpty()) done.accept(v);
        onClose();
    }

    @Override
    public boolean keyPressed(net.minecraft.client.input.KeyEvent e) {
        if (e.key() == 257 || e.key() == 335) {
            ok();
            return true;
        }
        return super.keyPressed(e);
    }

    @Override
    public void onClose() {
        minecraft.gui.setScreen(parent);
    }

    @Override
    public void extractRenderState(GuiGraphicsExtractor g, int mouseX, int mouseY, float delta) {
        super.extractRenderState(g, mouseX, mouseY, delta);
        g.centeredText(font, title.getString(), width / 2, height / 2 - 36, 0xFFFFC857);
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }
}
