package dev.discmaker.client;

import com.mojang.blaze3d.platform.InputConstants;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.command.v2.ClientCommandRegistrationCallback;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.keymapping.v1.KeyMappingHelper;
import net.minecraft.ChatFormatting;
import net.minecraft.client.KeyMapping;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import static net.fabricmc.fabric.api.client.command.v2.ClientCommands.argument;
import static net.fabricmc.fabric.api.client.command.v2.ClientCommands.literal;

/**
 * Custom Disc Maker: a menu (numpad 9) that turns a YouTube link, a song name or a file from this PC
 * into a CustomDiscs music disc or goat horn.
 * When the disc is ready both server commands are sent automatically (auto_send), or by buttons.
 */
public final class DiscMakerClient implements ClientModInitializer {

    public static final Logger LOG = LoggerFactory.getLogger("DiscMaker");

    private static final KeyMapping.Category CATEGORY =
            KeyMapping.Category.register(Identifier.fromNamespaceAndPath("discmaker", "main"));
    public static final KeyMapping OPEN = new KeyMapping("key.discmaker.open", InputConstants.KEY_NUMPAD9, CATEGORY);

    @Override
    public void onInitializeClient() {
        DiscSettings.load();
        DiscJob.cleanupOldTemp();
        AutoSender.register();
        LibraryHook.register();
        KeyMappingHelper.registerKeyMapping(OPEN);

        ClientTickEvents.END_CLIENT_TICK.register(mc -> {
            while (OPEN.consumeClick()) {
                if (mc.player != null && mc.gui.screen() == null) mc.gui.setScreen(new DiscMakerScreen());
            }
        });

        ClientCommandRegistrationCallback.EVENT.register((d, ctx) -> d.register(literal("discmaker")
                .executes(c -> {
                    c.getSource().sendFeedback(Component.literal(
                            "Custom Disc Maker: Нум 9 — меню. Настройки: config/discmaker/settings.properties, "
                                    + "/discmaker reload — перечитать, /discmaker errors — коды ошибок")
                            .withStyle(ChatFormatting.GOLD));
                    return 1;
                })
                .then(literal("errors").executes(c -> {
                    StringBuilder b = new StringBuilder("Коды ошибок Custom Disc Maker (подробно: /discmaker error DM-201):");
                    for (DiscError.Code code : DiscError.Code.values()) b.append("\n").append(code.id()).append(" — ").append(code.title);
                    c.getSource().sendFeedback(Component.literal(b.toString()).withStyle(ChatFormatting.GOLD));
                    return 1;
                }))
                .then(literal("error").then(argument("code", com.mojang.brigadier.arguments.StringArgumentType.word())
                        .suggests((sctx, sb) -> {
                            for (DiscError.Code code : DiscError.Code.values()) sb.suggest(code.id());
                            return sb.buildFuture();
                        })
                        .executes(c -> {
                            String raw = com.mojang.brigadier.arguments.StringArgumentType.getString(c, "code");
                            DiscError.Code code = DiscError.Code.parse(raw);
                            if (code == null) {
                                c.getSource().sendError(Component.literal("Нет такого кода: " + raw + ". Список: /discmaker errors"));
                                return 0;
                            }
                            c.getSource().sendFeedback(Component.literal(code.id() + ": " + code.title).withStyle(ChatFormatting.GOLD)
                                    .append(Component.literal("\nЧто делать: " + code.hint).withStyle(ChatFormatting.GRAY)));
                            return 1;
                        })))
                .then(literal("reload").executes(c -> {
                    DiscSettings.load();
                    Tools.reset();
                    c.getSource().sendFeedback(Component.literal("Custom Disc Maker: настройки перечитаны, ссылка: "
                            + DiscSettings.link + ", хост " + Hosts.label(DiscSettings.host) + ", лимит "
                            + DiscSettings.maxSizeMb + " МБ"));
                    return 1;
                }))));
    }
}
