package dev.discmaker.client;

import com.mojang.blaze3d.platform.InputConstants;
import dev.discmaker.core.DiscNames;
import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.FormattedText;
import net.minecraft.util.FormattedCharSequence;

import java.util.ArrayList;
import java.util.List;

/**
 * Numpad 9 menu: link, song name or file from this PC + title -> a music disc or goat horn,
 * then one click per server command (or automatic sending).
 */
public class DiscMakerScreen extends Screen {

    private static String savedUrl = "";
    private static String savedTitle = "";
    private static int savedCopies = 1;
    private static final int MAX_COPIES = 16;
    /** Disc whose commands are shown; null = the newest one. */
    private static DiscJob.Disc chosen;

    private EditBox url;
    private EditBox title;
    private Button create;
    private Button cancel;
    private Button sendDownload;
    private Button sendCreate;
    private Button copy;
    private Button dice;
    private Button auto;
    private Button copiesButton;
    private Button hostButton;
    private Button browse;
    private Button hideNotice;
    /** The region notice was closed for this game session. */
    private static boolean noticeClosed;
    private final List<Button> historyButtons = new ArrayList<>();
    private final List<DiscJob.Disc> historyShown = new ArrayList<>();
    private String note = "";
    private long noteUntil;

    public DiscMakerScreen() {
        super(Component.literal("Custom Disc Maker"));
    }

    private int panelW() {
        return Math.min(380, width - 20);
    }

    private int x0() {
        return (width - panelW()) / 2;
    }

    @Override
    protected void init() {
        int x = x0(), w = panelW();

        Region.checkAsync();
        url = new EditBox(font, x, 42, w - 24, 18, Component.literal("Ссылка, название или файл"));
        url.setMaxLength(1000);
        url.setHint(Component.literal("https://youtu.be/...  /  Wham Last Christmas  /  файл с ПК")
                .withStyle(ChatFormatting.DARK_GRAY));
        if (savedUrl.isEmpty()) {
            String clip = minecraft.keyboardHandler.getClipboard().trim();
            if (!clip.contains("\n") && (clip.contains("youtu") || DiscJob.localFile(clip) != null)) savedUrl = clip;
        }
        url.setValue(savedUrl);
        url.setResponder(s -> savedUrl = s);
        addRenderableWidget(url);
        browse = addRenderableWidget(Button.builder(Component.literal("📁"), b -> pickFile())
                .bounds(x + w - 20, 41, 20, 20)
                .tooltip(Tooltip.create(Component.literal(
                        "Выбрать аудио или видео с компьютера (mp3, wav, ogg, flac, m4a, mp4...).\n"
                                + "Ещё можно просто перетащить файл в окно игры")))
                .build());

        title = new EditBox(font, x, 76, w - 24, 18, Component.literal("Название"));
        title.setMaxLength(100);
        title.setHint(Component.literal("пусто = случайное название").withStyle(ChatFormatting.DARK_GRAY));
        title.setValue(savedTitle);
        title.setResponder(s -> savedTitle = s);
        addRenderableWidget(title);
        dice = addRenderableWidget(Button.builder(Component.literal("🎲"), b -> title.setValue(DiscNames.randomTitle()))
                .bounds(x + w - 20, 75, 20, 20)
                .tooltip(Tooltip.create(Component.literal("Случайное название")))
                .build());

        create = addRenderableWidget(Button.builder(Component.literal("Создать"), b -> startJob())
                .bounds(x, 100, w - (DiscSettings.music() ? 280 : 216), 20)
                .tooltip(Tooltip.create(Component.literal("Сделать пластинку или козий рог (Enter)")))
                .build());
        if (DiscSettings.music()) {
            addRenderableWidget(Button.builder(forLabel(), b -> {
                        DiscSettings.forClient = !DiscSettings.forClient;
                        DiscSettings.save();
                        b.setMessage(forLabel());
                    })
                    .bounds(x + w - 276, 100, 60, 20)
                    .tooltip(Tooltip.create(Component.literal(
                            "В какую вкладку библиотеки попадёт новый трек: «Моё» или «Клиенты».\n"
                                    + "Перенести потом можно стрелкой в библиотеке")))
                    .build());
            addRenderableWidget(Button.builder(Component.literal("Библиотека"), b -> openLibrary())
                    .bounds(x + w - 80, 20, 80, 18)
                    .tooltip(Tooltip.create(Component.literal("Ваша библиотека /music: вкладки «Моё» и «Клиенты»")))
                    .build());
        }
        copiesButton = addRenderableWidget(Button.builder(copiesLabel(), b -> {
                    if (DiscSettings.music()) {
                        DiscSettings.source = switch (DiscSettings.source) {
                            case "auto" -> "youtube";
                            case "youtube" -> "yandex";
                            default -> "auto";
                        };
                        DiscSettings.save();
                        b.setMessage(copiesLabel());
                        return;
                    }
                    boolean back = minecraft.hasShiftDown();
                    savedCopies = back ? (savedCopies <= 1 ? MAX_COPIES : savedCopies - 1)
                            : (savedCopies >= MAX_COPIES ? 1 : savedCopies + 1);
                    b.setMessage(copiesLabel());
                })
                .bounds(x + w - 212, 100, 60, 20)
                .tooltip(Tooltip.create(Component.literal(DiscSettings.music()
                        ? "Где искать песню по названию:\nАвто — YouTube, а если он не работает (РФ) — Яндекс Музыка\n"
                        + "YouTube — только YouTube\nЯндекс — только Яндекс Музыка\nСсылки и файлы работают при любом выборе" :
                        "Сколько одинаковых пластинок записать (Shift+клик — меньше).\n"
                                + "После каждой возьмите в руку следующую пустую пластинку")))
                .build());
        hostButton = addRenderableWidget(Button.builder(hostLabel(), b -> {
                    DiscSettings.host = Hosts.next(DiscSettings.host);
                    DiscSettings.save();
                    b.setMessage(hostLabel());
                    if (DiscSettings.host.equals("custom") && DiscSettings.customUrl.isBlank()) {
                        flash("Свой хост: заполните custom_upload_url в config/discmaker/settings.properties");
                    }
                })
                .bounds(x + w - 148, 100, 64, 20)
                .tooltip(Tooltip.create(Component.literal(
                        "Куда загружать MP3, чтобы сервер его скачал:\n"
                                + "Filebin — временно, мод удаляет файл после загрузки на сервер\n"
                                + "Свой — ваш хост из settings.properties (custom_upload_url)")))
                .build());
        auto = addRenderableWidget(Button.builder(autoLabel(), b -> {
                    DiscSettings.autoSend = !DiscSettings.autoSend;
                    DiscSettings.save();
                    b.setMessage(autoLabel());
                    if (!DiscSettings.autoSend) AutoSender.stop();
                })
                .bounds(x + w - 80, 100, 80, 20)
                .tooltip(Tooltip.create(Component.literal(
                        "Когда трек готов, мод сам отправит его на сервер и откроет библиотеку "
                                + "(или, на старом плагине, сам запишет пластинку в руке)")))
                .build());
        cancel = addRenderableWidget(Button.builder(Component.literal("Отмена"), b -> DiscJob.cancel())
                .bounds(x, 100, w, 20).build());

        hideNotice = addRenderableWidget(Button.builder(Component.literal("✕"), b -> {
                    noticeClosed = true;
                    if (Region.likelyRussia() && Region.youtube != Region.Youtube.UNREACHABLE) {
                        DiscSettings.regionNoticeHidden = true;
                        DiscSettings.save();
                    }
                })
                .bounds(x + w - 14, 125, 14, 14)
                .tooltip(Tooltip.create(Component.literal("Скрыть")))
                .build());

        int third = (w - 8) / 3;
        int by = 210;
        sendDownload = addRenderableWidget(Button.builder(Component.literal("1. Загрузить"), b -> send(true))
                .bounds(x, by, third, 20)
                .tooltip(Tooltip.create(Component.literal("Отправить трек на сервер")))
                .build());
        sendCreate = addRenderableWidget(Button.builder(Component.literal("2. Записать"), b -> send(false))
                .bounds(x + third + 4, by, third, 20)
                .tooltip(Tooltip.create(Component.literal(
                        "Записать: с /music открывает библиотеку\nВозьмите в руку пластинку или козий рог")))
                .build());
        copy = addRenderableWidget(Button.builder(Component.literal("Копировать"), b -> copyCommands())
                .bounds(x + 2 * (third + 4), by, w - 2 * (third + 4), 20)
                .tooltip(Tooltip.create(Component.literal("Скопировать обе команды в буфер обмена")))
                .build());

        historyButtons.clear();
        for (int i = 0; i < 5; i++) {
            int idx = i;
            Button hb = addRenderableWidget(Button.builder(Component.empty(), b -> {
                if (idx < historyShown.size()) chosen = historyShown.get(idx);
            }).bounds(x, 256 + i * 20, w, 18).build());
            historyButtons.add(hb);
        }

        if (DiscJob.state != DiscJob.State.RUNNING) setInitialFocus(url.getValue().isEmpty() ? url : title);
        updateWidgets();
    }

    private static Component copiesLabel() {
        if (DiscSettings.music()) {
            return Component.literal(switch (DiscSettings.source) {
                case "youtube" -> "YouTube";
                case "yandex" -> "Яндекс";
                default -> "Авто";
            }).withStyle(DiscSettings.source.equals("auto") ? ChatFormatting.WHITE : ChatFormatting.AQUA);
        }
        return Component.literal("Копий: " + savedCopies)
                .withStyle(savedCopies > 1 ? ChatFormatting.AQUA : ChatFormatting.WHITE);
    }

    private static Component hostLabel() {
        return Component.literal("Хост: " + Hosts.label(DiscSettings.host));
    }

    private static Component forLabel() {
        return Component.literal(DiscSettings.forClient ? "Клиенту" : "Себе")
                .withStyle(DiscSettings.forClient ? ChatFormatting.AQUA : ChatFormatting.WHITE);
    }

    private void openLibrary() {
        if (!openLibraryNow()) flash("Загрузите один трек — после этого кнопка «Библиотека» заработает");
    }

    /** Asks the server for the library window; false when the mod does not know how yet. */
    static boolean openLibraryNow() {
        net.minecraft.network.chat.ClickEvent e = AutoSender.library != null ? AutoSender.library
                : LibraryOpener.load(DiscSettings.libraryOpener);
        if (e == null) return false;
        click(e);
        return true;
    }

    private static Component autoLabel() {
        return Component.literal("Авто: " + (DiscSettings.autoSend ? "ВКЛ" : "ВЫКЛ"))
                .withStyle(DiscSettings.autoSend ? ChatFormatting.GREEN : ChatFormatting.GRAY);
    }

    private DiscJob.Disc current() {
        if (chosen != null) return chosen;
        return DiscJob.last;
    }

    private void pickFile() {
        if (DiscJob.state == DiscJob.State.RUNNING) return;
        flash("Открываю окно выбора файла... (оно может появиться за окном игры)");
        FilePicker.pick(this::setFile, e -> flash(e.code.id() + ": " + e.code.title + " — перетащите файл в окно игры"));
    }

    /** A file from this PC: its path goes into the link field, its name becomes the title if none. */
    private void setFile(String path) {
        if (DiscJob.state == DiscJob.State.RUNNING) return;
        url.setValue(path);
        if (title.getValue().isBlank()) title.setValue(defaultTitle(path));
        flash("Файл выбран — нажмите «Создать»");
    }

    private static String defaultTitle(String path) {
        String n = java.nio.file.Path.of(path).getFileName().toString();
        int dot = n.lastIndexOf('.');
        if (dot > 0) n = n.substring(0, dot);
        n = DiscNames.quoteSafe(n.replace('_', ' '));
        return n.length() > 100 ? n.substring(0, 100) : n;
    }

    @Override
    public void onFilesDrop(java.util.List<java.nio.file.Path> files) {
        if (files.isEmpty()) return;
        java.nio.file.Path p = files.getFirst();
        if (!java.nio.file.Files.isRegularFile(p)) {
            flash("Перетащите файл, а не папку");
            return;
        }
        setFile(p.toString());
    }

    private void startJob() {
        String u = url.getValue().trim();
        String t = title.getValue().trim();
        if (u.isEmpty()) {
            flash("Вставьте ссылку на YouTube, напишите название песни или выберите файл 📁");
            return;
        }
        if (DiscJob.looksLikePath(u) && DiscJob.localFile(u) == null) {
            flash(DiscError.Code.DM_601.id() + ": файл не найден — проверьте путь");
            return;
        }
        if (t.isEmpty() && DiscJob.localFile(u) != null) {
            t = defaultTitle(DiscJob.localFile(u).toString());
            title.setValue(t);
        }
        if (t.isEmpty()) {
            t = DiscNames.randomTitle();
            title.setValue(t);
        }
        chosen = null;
        DiscJob.start(u, t, savedCopies, false);
    }

    private void send(boolean download) {
        DiscJob.Disc d = current();
        if (d == null || minecraft.player == null) return;
        if (!download && DiscSettings.music()) {
            openLibrary();
            return;
        }
        String cmd = download ? d.downloadCommand() : d.createCommand();
        minecraft.player.connection.sendCommand(cmd);
        if (!download) DiscJob.deleteFromFilebin(d);
        if (DiscSettings.music()) {
            flash("Отправлено: /music upload — дождитесь ответа сервера");
            return;
        }
        flash(download ? "Отправлено: /cd download — дождитесь ответа сервера, затем шаг 2"
                : "Отправлено: /customdisc create");
    }

    private void copyCommands() {
        DiscJob.Disc d = current();
        if (d == null) return;
        minecraft.keyboardHandler.setClipboard("/" + d.downloadCommand() + (DiscSettings.music() ? "" : "\n/" + d.createCommand()));
        flash("Команды скопированы");
    }

    private void flash(String s) {
        note = s;
        noteUntil = System.currentTimeMillis() + 5000;
    }

    private void updateWidgets() {
        boolean running = DiscJob.state == DiscJob.State.RUNNING;
        create.visible = !running;
        cancel.visible = running;
        url.setEditable(!running);
        title.setEditable(!running);
        dice.active = !running;
        copiesButton.active = !running;
        browse.active = !running && !FilePicker.isOpen();
        hostButton.active = !running;
        hideNotice.visible = !noticeClosed && notice() != null && AutoSender.status.isEmpty()
                && (DiscJob.state == DiscJob.State.IDLE || DiscJob.state == DiscJob.State.DONE);
        DiscJob.Disc d = current();
        boolean has = d != null;
        sendDownload.visible = sendCreate.visible = copy.visible = has;
        sendDownload.active = sendCreate.active = minecraft.player != null;

        historyShown.clear();
        synchronized (DiscJob.history) {
            historyShown.addAll(DiscJob.history);
        }
        boolean showHistory = historyShown.size() > 1;
        int fit = Math.max(0, (height - 256 - 4) / 20);
        for (int i = 0; i < historyButtons.size(); i++) {
            Button b = historyButtons.get(i);
            b.visible = showHistory && i < historyShown.size() && i < fit;
            if (b.visible) {
                DiscJob.Disc h = historyShown.get(i);
                b.setMessage(Component.literal((h == d ? "▶ " : "") + h.title() + "  (" + h.fileName() + ")"));
            }
        }
    }

    @Override
    public void tick() {
        super.tick();
        updateWidgets();
    }

    @Override
    public void extractRenderState(GuiGraphicsExtractor g, int mouseX, int mouseY, float delta) {
        int x = x0(), w = panelW();
        g.fill(x - 8, 8, x + w + 8, height - 6, 0xA0000000);
        super.extractRenderState(g, mouseX, mouseY, delta);

        g.centeredText(font, "Пластинка или козий рог — из YouTube или файла", width / 2, 14, 0xFFFFC857);
        g.text(font, "Ссылка на YouTube, название песни или файл с ПК", x, 32, 0xFFE0E0E0);
        g.text(font, "Название (как будет в игре, можно пусто)", x, 66, 0xFFE0E0E0);

        // status
        int y = 126;
        DiscJob.State st = DiscJob.state;
        if (!AutoSender.status.isEmpty() && st != DiscJob.State.RUNNING) {
            wrap(g, AutoSender.status, x, y, w, 0xFFFFC857);
        } else if (st == DiscJob.State.RUNNING) {
            g.text(font, DiscJob.stage, x, y, 0xFFFFFFFF);
            double p = DiscJob.progress;
            int barY = y + 11;
            g.fill(x, barY, x + w, barY + 5, 0xFF303030);
            if (p >= 0) {
                g.fill(x, barY, x + (int) (w * Math.min(1, p)), barY + 5, 0xFF55C855);
            } else {
                int seg = w / 5;
                int pos = (int) ((System.currentTimeMillis() / 6) % (w + seg)) - seg;
                g.fill(x + Math.max(0, pos), barY, x + Math.min(w, pos + seg), barY + 5, 0xFF55C855);
            }
            g.text(font, "Можно закрыть меню — по готовности придёт сообщение в чат", x, barY + 9, 0xFF808080);
        } else if (st == DiscJob.State.FAILED) {
            int ey = wrap(g, "Ошибка " + DiscJob.error, x, y, w, 0xFFFF6060);
            if (DiscJob.errorCode != null && current() == null) {
                wrap(g, "Что делать: " + DiscJob.errorCode.hint, x, ey + 2, w, 0xFFB0B0B0);
            }
        } else if (st == DiscJob.State.CANCELLED) {
            g.text(font, "Отменено", x, y, 0xFFB0B0B0);
        } else {
            String n = noticeClosed ? null : notice();
            if (n != null) y = wrap(g, n, x, y, w - 18, 0xFFFFAA33) + 4;
            if (current() == null) {
                wrap(g, "Вставьте ссылку, название песни или выберите файл 📁 и нажмите «Создать». "
                        + "Получится пластинка или козий рог — что будет в руке. "
                        + "Мод сожмёт звук в MP3 до " + DiscSettings.maxSizeMb + " МБ, загрузит на "
                        + Hosts.label(DiscSettings.host)
                        + (DiscSettings.autoSend ? " и сам отправит команды на сервер." : "."), x, y, w, 0xFF909090);
            }
        }

        // result
        DiscJob.Disc d = current();
        if (d != null) {
            int ry = 160;
            if (d.bitrate() == 0) {
                ry = wrap(g, "«" + d.title() + "»  ·  Яндекс Музыка" + (d.durationSec() > 0 ? ", " + DiscJob.formatTime(d.durationSec()) : ""),
                        x, ry, w, 0xFF55FF55) + 2;
            } else
            ry = wrap(g, "«" + d.title() + "»  ·  " + d.fileName() + "  ·  "
                    + (d.cached() ? "уже на сервере, " : "")
                    + String.format("%.2f МБ, %d кбит/с, %s", d.sizeMb(), d.bitrate(), DiscJob.formatTime(d.durationSec())),
                    x, ry, w, d.cached() ? 0xFF55FFFF : 0xFF55FF55) + 2;
            ry = wrap(g, "/" + d.downloadCommand(), x, ry, w, 0xFFB0B0B0);
            if (!DiscSettings.music()) wrap(g, "/" + d.createCommand(), x, ry, w, 0xFFB0B0B0);
            g.text(font, DiscSettings.music() ? "Шаг 2 откроет библиотеку: возьмите пластинку или рог и нажмите на трек"
                    : "Перед шагом 2 возьмите в руку пластинку или козий рог", x, 234, 0xFF909090);
            if (historyShown.size() > 1 && height > 270) g.text(font, "Недавние:", x, 246, 0xFFE0E0E0);
        }

        if (!note.isEmpty() && System.currentTimeMillis() < noteUntil) {
            g.centeredText(font, note, width / 2, height - 18, 0xFFFFFF55);
        }
    }

    private static String notice() {
        if (DiscJob.state == DiscJob.State.RUNNING) return null;
        return Region.notice();
    }

    private int wrap(GuiGraphicsExtractor g, String text, int x, int y, int w, int color) {
        for (FormattedCharSequence line : font.split(FormattedText.of(text), w)) {
            g.text(font, line, x, y, color);
            y += 10;
        }
        return y;
    }

    @Override
    public boolean keyPressed(KeyEvent event) {
        if ((event.key() == InputConstants.KEY_RETURN || event.key() == InputConstants.KEY_NUMPADENTER)
                && DiscJob.state != DiscJob.State.RUNNING) {
            startJob();
            return true;
        }
        if (event.key() == InputConstants.KEY_NUMPAD9 && getFocused() != url && getFocused() != title) {
            onClose();
            return true;
        }
        return super.keyPressed(event);
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }

    /** Runs a server chat button (e.g. "[Открыть библиотеку]") as if it was clicked. */
    static void click(net.minecraft.network.chat.ClickEvent e) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.player != null) defaultHandleGameClickEvent(e, mc, null);
    }
}
