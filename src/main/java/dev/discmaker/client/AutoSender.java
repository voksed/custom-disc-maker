package dev.discmaker.client;

import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.message.v1.ClientReceiveMessageEvents;
import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.core.component.DataComponents;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.Style;
import net.minecraft.world.item.ItemStack;

import java.util.Locale;
import java.util.Optional;

/**
 * Sends the server commands by itself when a disc is ready:
 * 1) /cd download ..., then waits for the server's "файл успешно загружен ... <file>" reply
 *    (skipped when the server already has the song, see {@link Library});
 * 2) /customdisc create ... as soon as a music disc is in the main hand, as many times as copies were ordered:
 *    after each one the player takes the next blank disc.
 * Everything runs on the client thread.
 */
public final class AutoSender {

    private enum Phase { IDLE, WAIT_DOWNLOAD, WAIT_DISC, WAIT_SYNC, WAIT_NEXT }

    private static final long DOWNLOAD_TIMEOUT_MS = 180_000;
    private static final long DISC_TIMEOUT_MS = 180_000;
    private static final long REMIND_EVERY_MS = 20_000;
    /** How long the server may take to turn the held disc into the written one. */
    private static final long SYNC_MS = 4_000;
    /** Server errors within this time after /customdisc create belong to that command. */
    private static final long CREATE_REPLY_MS = 6_000;

    private static Phase phase = Phase.IDLE;
    private static DiscJob.Disc disc;
    private static int copies = 1;
    private static int written;
    private static long deadline;
    private static long nextReminder;
    /** Main hand right before /customdisc create, then right after the server changed it. */
    private static ItemStack before = ItemStack.EMPTY;
    private static ItemStack after = ItemStack.EMPTY;
    private static int afterSlot = -1;
    /** The last /customdisc create, to catch "file not found" for songs from the library. */
    private static DiscJob.Disc lastCreated;
    private static int lastCreatedCopies;
    private static long lastCreatedAt;
    private static boolean lastCreatedHorn;
    /** A server error after /customdisc create, confirmed only if the held item stays unchanged. */
    private static DiscJob.Disc pendingErrorDisc;
    private static String pendingErrorText = "";
    private static long pendingErrorAt;
    private static int createdSlot = -1;
    /** Status line for the menu; empty when idle. */
    public static volatile String status = "";

    private AutoSender() {
    }

    public static void register() {
        ClientTickEvents.END_CLIENT_TICK.register(mc -> tick());
        ClientReceiveMessageEvents.GAME.register((message, overlay) -> {
            if (!overlay) onChat(message);
        });
    }

    public static boolean busy() {
        return phase != Phase.IDLE;
    }

    /** Called on the client thread when a disc is ready. */
    public static void begin(DiscJob.Disc d, int copyCount) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null || mc.getConnection() == null) {
            status = "";
            DiscJob.notifyError(DiscError.Code.DM_501, "");
            return;
        }
        disc = d;
        copies = Math.max(1, copyCount);
        written = 0;
        if (d.cached()) {
            waitForDisc();
            return;
        }
        mc.getConnection().sendCommand(d.downloadCommand());
        phase = Phase.WAIT_DOWNLOAD;
        deadline = System.currentTimeMillis() + DOWNLOAD_TIMEOUT_MS;
        status = DiscSettings.music() ? "Авто: /music upload отправлено, жду ответа сервера..."
                : "Авто: /cd download отправлено, жду ответа сервера...";
    }

    public static void stop() {
        phase = Phase.IDLE;
        disc = null;
        status = "";
    }

    private static String copyTag() {
        return copies > 1 ? " (" + (written + 1) + "/" + copies + ")" : "";
    }

    private static void waitForDisc() {
        phase = Phase.WAIT_DISC;
        deadline = System.currentTimeMillis() + DISC_TIMEOUT_MS;
        nextReminder = 0;
        status = "Авто: файл на сервере, жду пластинку или козий рог в руке" + copyTag() + "...";
    }

    private static boolean isSuccess(String t) {
        return t.contains("успешно") || t.contains("загружен") || t.contains("success") || t.contains("downloaded");
    }

    private static boolean isError(String t) {
        return t.contains("ошибк") || t.contains("не удалось") || t.contains("error") || t.contains("failed")
                || t.contains("неверн") || t.contains("invalid") || t.contains("не найден") || t.contains("not found")
                || t.contains("не существует") || t.contains("does not exist") || t.contains("no such");
    }

    private static boolean isUnknownCommand(String t) {
        return t.contains("unknown command") || t.contains("unknown or incomplete command")
                || t.contains("неизвестная команда") || t.contains("неизвестная или неполная команда");
    }

    private static boolean isNoPermission(String t) {
        return t.contains("permission") || t.contains("нет прав") || t.contains("недостаточно прав")
                || t.contains("нет разрешения") || t.contains("not allowed");
    }

    /** The server's "[Открыть библиотеку]" button from the last upload reply, for the "2. Записать" button. */
    public static volatile ClickEvent library;

    /** The /music plugin's line: starts with its "Музыка" tag. */
    private static boolean fromMusic(String t) {
        int i = t.indexOf("музыка");
        return i >= 0 && i <= 4 && !t.contains("»");
    }

    private static ClickEvent findClick(Component message) {
        Optional<ClickEvent> e = message.visit((style, part) -> Optional.ofNullable(style.getClickEvent()), Style.EMPTY);
        return e.orElse(null);
    }

    private static void onChat(Component message) {
        String text = message.getString();
        if (text.startsWith("[Пластинки]")) return;
        String t = text.toLowerCase(Locale.ROOT);
        if (DiscSettings.music()) {
            onMusicReply(message, text, t);
            return;
        }
        boolean ourCommandJustSent = phase == Phase.WAIT_DOWNLOAD
                || lastCreated != null && System.currentTimeMillis() - lastCreatedAt < CREATE_REPLY_MS;
        if (ourCommandJustSent && !t.contains("»") && (isUnknownCommand(t) || isNoPermission(t))) {
            stop();
            lastCreated = null;
            DiscJob.notifyError(isUnknownCommand(t) ? DiscError.Code.DM_507 : DiscError.Code.DM_508, text);
            return;
        }

        // the server confirmed a file (auto or the "1. Загрузить" button): remember the song
        if (isSuccess(t)) {
            synchronized (DiscJob.history) {
                for (DiscJob.Disc h : DiscJob.history) {
                    if (t.contains(h.fileName().toLowerCase(Locale.ROOT))) Library.put(h);
                }
            }
        }

        // a song from the library whose file the server no longer has: make it again
        if (lastCreated != null && System.currentTimeMillis() - lastCreatedAt < CREATE_REPLY_MS && isError(t)
                && (t.contains(lastCreated.fileName().toLowerCase(Locale.ROOT)) || t.contains("не найден")
                || t.contains("not found") || t.contains("не существует") || t.contains("does not exist"))) {
            DiscJob.Disc d = lastCreated;
            int left = lastCreatedCopies;
            lastCreated = null;
            Library.remove(d.server(), d.videoId());
            String again = d.source() != null && !d.source().isBlank() ? d.source()
                    : d.videoId() != null && !d.videoId().startsWith("file-") ? "https://www.youtube.com/watch?v=" + d.videoId()
                    : null;
            if (d.cached() && again != null) {
                stop();
                notify(DiscError.Code.DM_504.id() + ": файла «" + d.title() + "» больше нет на сервере — делаю его заново...",
                        ChatFormatting.YELLOW);
                DiscJob.start(again, d.title(), left, true);
                return;
            }
        }

        // any other error right after /customdisc create: the item was not written
        // ("»" = a player chat line on many servers, not a server reply)
        if (lastCreated != null && System.currentTimeMillis() - lastCreatedAt < CREATE_REPLY_MS && !t.contains("»")
                && (isError(t) || t.contains("непредвиденн") || t.contains("unexpected"))) {
            // some CustomDiscs versions show an error for goat horns but still writes them,
            // so the error only counts when the held item did not change (checked in tick)
            pendingErrorDisc = lastCreated;
            pendingErrorText = text;
            pendingErrorAt = System.currentTimeMillis();
            lastCreated = null;
            return;
        }

        if (phase != Phase.WAIT_DOWNLOAD || disc == null) return;
        String file = disc.fileName().toLowerCase(Locale.ROOT);
        if (t.contains(file) && isSuccess(t)) {
            Library.put(disc);
            // the server has the file now, so the Filebin copy is no longer needed
            DiscJob.deleteFromFilebin(disc);
            waitForDisc();
            return;
        }
        boolean fromPlugin = t.contains("пластинк") || t.contains("customdisc") || t.contains("disc");
        if (fromPlugin && isError(t)) {
            String name = disc.title();
            stop();
            DiscJob.notifyError(DiscError.Code.DM_503, "«" + name + "»: " + text);
        }
    }

    /** /music upload: "Загрузка трека началась...", then "Трек X загружен в библиотеку. [Открыть библиотеку]" or a red error. */
    private static void onMusicReply(Component message, String text, String t) {
        if (fromMusic(t) && t.contains("в библиотек")) {
            ClickEvent e = findClick(message);
            if (e != null) {
                library = e;
                String saved = LibraryOpener.save(e);
                if (!saved.isEmpty() && !saved.equals(DiscSettings.libraryOpener)) {
                    DiscSettings.libraryOpener = saved;
                    DiscSettings.save();
                }
            }
        }
        if (phase != Phase.WAIT_DOWNLOAD || disc == null) return;
        if (!t.contains("»") && (isUnknownCommand(t) || isNoPermission(t))) {
            stop();
            DiscJob.notifyError(isUnknownCommand(t) ? DiscError.Code.DM_507 : DiscError.Code.DM_508, text);
            return;
        }
        if (!fromMusic(t)) return;
        if (t.contains("началась") || t.contains("started")) {
            deadline = System.currentTimeMillis() + DOWNLOAD_TIMEOUT_MS;
            status = "Авто: сервер скачивает трек...";
            return;
        }
        String name = disc.title();
        DiscJob.Disc d = disc;
        stop();
        if (t.contains("загружен в библиотек") || t.contains("uploaded")) {
            DiscJob.deleteFromFilebin(d);
            TrackBook.setOwner(name, DiscSettings.forClient ? TrackBook.Owner.CLIENT : TrackBook.Owner.MY);
            notify("«" + name + "» в библиотеке. Возьмите пластинку или рог и нажмите на трек", ChatFormatting.GREEN);
            Minecraft mc = Minecraft.getInstance();
            ClickEvent e = library;
            if (e != null && (mc.gui.screen() == null || mc.gui.screen() instanceof DiscMakerScreen)) {
                mc.execute(() -> DiscMakerScreen.click(e));
            }
        } else {
            DiscJob.notifyError(DiscError.Code.DM_503, "«" + name + "»: " + text);
        }
    }

    /** A disc in the main hand that has not just been written by us. */
    private static boolean blankDiscInHand(Minecraft mc) {
        ItemStack hand = mc.player.getMainHandItem();
        // CustomDiscs writes goat horns with the same command, so a horn counts too
        if (!hand.has(DataComponents.JUKEBOX_PLAYABLE) && !hand.is(net.minecraft.world.item.Items.GOAT_HORN)) return false;
        if (phase != Phase.WAIT_NEXT) return true;
        // the next copy needs another disc: other slot, or the held one replaced
        return mc.player.getInventory().getSelectedSlot() != afterSlot || !ItemStack.matches(hand, after);
    }

    private static void tick() {
        Minecraft mc = Minecraft.getInstance();
        long now = System.currentTimeMillis();
        if (pendingErrorDisc != null && now - pendingErrorAt > 2_500) {
            DiscJob.Disc d = pendingErrorDisc;
            pendingErrorDisc = null;
            boolean changed = mc.player != null
                    && (mc.player.getInventory().getSelectedSlot() != createdSlot
                    || !ItemStack.matches(mc.player.getMainHandItem(), before));
            if (!changed) {
                stop();
                DiscJob.notifyError(DiscError.Code.DM_505, "«" + d.title() + "»: " + pendingErrorText);
            } else {
                DiscMakerClient.LOG.info("Server error after create, but the held item changed: {}", pendingErrorText);
            }
        }
        if (phase == Phase.IDLE) return;
        if (mc.player == null || mc.getConnection() == null) {
            stop();
            return;
        }
        if (phase == Phase.WAIT_DOWNLOAD) {
            if (now > deadline) {
                stop();
                DiscJob.notifyError(DiscError.Code.DM_502, "");
            }
            return;
        }
        if (phase == Phase.WAIT_SYNC) {
            // wait until the server has turned the held disc into the written one
            ItemStack hand = mc.player.getMainHandItem();
            if (!ItemStack.matches(hand, before) || now > deadline) {
                after = hand.copy();
                afterSlot = mc.player.getInventory().getSelectedSlot();
                phase = Phase.WAIT_NEXT;
                deadline = now + DISC_TIMEOUT_MS;
                nextReminder = 0;
                status = "Авто: возьмите следующую пустую пластинку или рог" + copyTag() + "...";
            }
            return;
        }
        // WAIT_DISC / WAIT_NEXT
        if (blankDiscInHand(mc)) {
            DiscJob.Disc d = disc;
            before = mc.player.getMainHandItem().copy();
            mc.getConnection().sendCommand(d.createCommand());
            lastCreated = d;
            lastCreatedAt = now;
            lastCreatedHorn = before.is(net.minecraft.world.item.Items.GOAT_HORN);
            createdSlot = mc.player.getInventory().getSelectedSlot();
            written++;
            lastCreatedCopies = Math.max(1, copies - written + 1);
            if (written >= copies) {
                stop();
                notify((lastCreatedHorn ? "Рог «" + d.title() + "» записан" : "Пластинка «" + d.title() + "» записана")
                        + (copies > 1 ? " — все " + copies + " шт." : "")
                        + " (" + d.fileName() + ")", ChatFormatting.GREEN);
            } else {
                notify("Записано " + written + "/" + copies + " — возьмите следующую пустую пластинку или рог",
                        ChatFormatting.GREEN);
                phase = Phase.WAIT_SYNC;
                deadline = now + SYNC_MS;
            }
            return;
        }
        if (now > deadline) {
            stop();
            DiscJob.notifyError(DiscError.Code.DM_506, "");
            return;
        }
        if (now >= nextReminder) {
            nextReminder = now + REMIND_EVERY_MS;
            mc.player.sendOverlayMessage(Component.literal(phase == Phase.WAIT_NEXT
                            ? "Возьмите следующую пустую пластинку или рог" + copyTag()
                            : "Возьмите в руку пластинку или козий рог — запишется само" + copyTag())
                    .withStyle(ChatFormatting.GOLD));
        }
    }

    private static void notify(String msg, ChatFormatting color) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.player != null) mc.player.sendSystemMessage(Component.literal("[Пластинки] " + msg).withStyle(color));
    }
}
