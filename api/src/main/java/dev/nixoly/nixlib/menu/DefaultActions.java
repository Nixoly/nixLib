package dev.nixoly.nixlib.menu;

import dev.nixoly.nixlib.NixLib;
import dev.nixoly.nixlib.gui.ConfirmGui;
import dev.nixoly.nixlib.gui.Gui;
import dev.nixoly.nixlib.gui.GuiNavigation;
import dev.nixoly.nixlib.gui.PagedGui;
import dev.nixoly.nixlib.utils.ChatUtils;
import dev.nixoly.nixlib.utils.ColorUtils;
import dev.nixoly.nixlib.utils.SoundUtils;
import dev.nixoly.nixlib.utils.Warnings;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.serializer.gson.GsonComponentSerializer;
import org.bukkit.Bukkit;
import org.bukkit.NamespacedKey;
import org.bukkit.entity.Player;
import org.bukkit.persistence.PersistentDataContainer;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.Plugin;

import java.util.Collection;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;

final class DefaultActions {

    private static final int MAX_EXP = 1_000_000;
    private static final Pattern SPACES = Pattern.compile("\\s+");

    private DefaultActions() {
    }

    static void install(ActionRegistry registry, Plugin plugin) {
        Integrations.registerBungee(plugin);

        registry.register("player", (ctx, arg) -> ctx.player().performCommand(stripSlash(arg)));
        registry.register("commandevent", (ctx, arg) -> ctx.player().performCommand(stripSlash(arg)));
        registry.register("console", (ctx, arg) -> console(stripSlash(arg)));
        registry.register("chat", (ctx, arg) -> ctx.player().chat(singleLine(arg)));

        registry.register("message", (ctx, arg) -> ctx.player().sendMessage(ColorUtils.translate(arg)));
        registry.register("minimessage", (ctx, arg) -> ctx.player().sendMessage(ColorUtils.translate(arg)));
        registry.register("broadcast", (ctx, arg) -> ChatUtils.broadcast(ColorUtils.translate(arg)));
        registry.register("minibroadcast", (ctx, arg) -> ChatUtils.broadcast(ColorUtils.translate(arg)));

        registry.register("json", (ctx, arg) -> ctx.player().sendMessage(json(arg)));
        registry.register("jsonbroadcast", (ctx, arg) -> Bukkit.getServer().sendMessage(json(arg)));

        registry.register("placeholder", (ctx, arg) -> Integrations.parsePlaceholders(ctx.player(), arg));

        registry.register("sound", (ctx, arg) -> playSound(List.of(ctx.player()), arg));
        registry.register("broadcastsound", (ctx, arg) -> playSound(Bukkit.getOnlinePlayers(), arg));
        registry.register("broadcastsoundworld", (ctx, arg) -> playSound(ctx.player().getWorld().getPlayers(), arg));

        registry.register("confirm", (ctx, arg) -> ConfirmGui.answer(ctx.gui(), ctx.player(), true));
        registry.register("cancel", (ctx, arg) -> ConfirmGui.answer(ctx.gui(), ctx.player(), false));
        registry.register("close", (ctx, arg) -> {
            GuiNavigation.suppressBack(ctx.player().getUniqueId());
            GuiNavigation.close(ctx.player());
        });
        registry.register("refresh", (ctx, arg) -> {
        });
        registry.register("openguimenu", (ctx, arg) -> {
        });
        registry.register("nextpage", (ctx, arg) -> {
            Gui gui = ctx.gui();
            if (gui instanceof PagedGui paged) {
                paged.nextPage();
            }
        });
        registry.register("prevpage", (ctx, arg) -> {
            Gui gui = ctx.gui();
            if (gui instanceof PagedGui paged) {
                paged.previousPage();
            }
        });
        registry.register("previouspage", (ctx, arg) -> {
            Gui gui = ctx.gui();
            if (gui instanceof PagedGui paged) {
                paged.previousPage();
            }
        });

        registry.register("connect", (ctx, arg) -> Integrations.connect(plugin, ctx.player(), arg));

        registry.register("givemoney", (ctx, arg) -> {
            double amount = positiveAmount(arg, "givemoney");
            if (amount <= 0 || !Integrations.money(ctx.player(), amount, true)) {
                ctx.halt();
            }
        });
        registry.register("takemoney", (ctx, arg) -> {
            double amount = positiveAmount(arg, "takemoney");
            if (amount <= 0 || !Integrations.money(ctx.player(), amount, false)) {
                ctx.halt();
            }
        });
        registry.register("givepermission", (ctx, arg) -> Integrations.permission(ctx.player(), arg.trim(), true));
        registry.register("takepermission", (ctx, arg) -> Integrations.permission(ctx.player(), arg.trim(), false));

        registry.register("giveexp", (ctx, arg) -> exp(ctx.player(), arg, true));
        registry.register("takeexp", (ctx, arg) -> exp(ctx.player(), arg, false));

        registry.register("meta", (ctx, arg) -> meta(plugin, ctx.player(), arg));
    }

    private static void console(String command) {
        Runnable dispatch = () -> Bukkit.dispatchCommand(Bukkit.getConsoleSender(), command);
        if (NixLib.isBootstrapped() && NixLib.get().scheduler().isRegionThreaded()) {
            NixLib.get().scheduler().runGlobal(dispatch);
        } else {
            dispatch.run();
        }
    }

    private static String stripSlash(String command) {
        String trimmed = singleLine(command).trim();
        return trimmed.startsWith("/") ? trimmed.substring(1) : trimmed;
    }

    static String singleLine(String text) {
        StringBuilder out = null;
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (c < 0x20 || c == 0x7f) {
                if (out == null) {
                    out = new StringBuilder(text.length()).append(text, 0, i);
                }
                out.append(' ');
            } else if (out != null) {
                out.append(c);
            }
        }
        return out == null ? text : out.toString();
    }

    private static Component json(String value) {
        try {
            return GsonComponentSerializer.gson().deserialize(value);
        } catch (RuntimeException invalidJson) {
            return ColorUtils.translate(value);
        }
    }

    private static void playSound(Collection<? extends Player> players, String arg) {
        String[] parts = SPACES.split(arg.trim());
        if (parts.length == 0 || parts[0].isEmpty()) {
            return;
        }
        float volume = parts.length > 1 ? parseFloat(parts[1], 1.0f) : 1.0f;
        float pitch = parts.length > 2 ? parseFloat(parts[2], 1.0f) : 1.0f;
        for (Player player : players) {
            SoundUtils.playSound(player, parts[0], volume, pitch);
        }
    }

    private static void exp(Player player, String arg, boolean give) {
        String value = arg.trim();
        boolean levels = value.toLowerCase(Locale.ROOT).endsWith("l");
        if (levels) {
            value = value.substring(0, value.length() - 1).trim();
        }
        double parsed = parseDouble(value, 0);
        if (!(parsed >= 1) || parsed > MAX_EXP) {
            Warnings.once("exp-amount","Ignoring exp action with invalid amount '" + value + "'.");
            return;
        }
        int amount = (int) parsed;
        int signed = give ? amount : -amount;
        if (levels) {
            player.giveExpLevels(signed);
        } else {
            player.giveExp(signed);
        }
    }

    private static void meta(Plugin plugin, Player player, String arg) {
        String[] parts = SPACES.split(arg.trim(), 4);
        if (parts.length < 3) {
            return;
        }
        String operation = parts[0].toLowerCase(Locale.ROOT);
        NamespacedKey key = new NamespacedKey(plugin, sanitizeKey(parts[1]));
        String type = parts[2].toLowerCase(Locale.ROOT);
        String value = parts.length > 3 ? parts[3] : "";
        PersistentDataContainer pdc = player.getPersistentDataContainer();

        switch (operation) {
            case "remove" -> pdc.remove(key);
            case "switch" -> {
                Byte current = pdc.get(key, PersistentDataType.BYTE);
                pdc.set(key, PersistentDataType.BYTE, (byte) (current == null || current == 0 ? 1 : 0));
            }
            case "set" -> setMeta(pdc, key, type, value);
            case "add", "subtract" -> adjustMeta(pdc, key, type, value, operation.equals("subtract"));
            default -> {
            }
        }
    }

    private static void setMeta(PersistentDataContainer pdc, NamespacedKey key, String type, String value) {
        switch (type) {
            case "int", "integer" -> pdc.set(key, PersistentDataType.INTEGER, (int) parseDouble(value, 0));
            case "long" -> pdc.set(key, PersistentDataType.LONG, (long) parseDouble(value, 0));
            case "double" -> pdc.set(key, PersistentDataType.DOUBLE, parseDouble(value, 0));
            case "boolean", "bool" -> pdc.set(key, PersistentDataType.BYTE, (byte) (Boolean.parseBoolean(value.trim()) ? 1 : 0));
            default -> pdc.set(key, PersistentDataType.STRING, value);
        }
    }

    private static void adjustMeta(PersistentDataContainer pdc, NamespacedKey key, String type,
                                   String value, boolean subtract) {
        double parsed = parseDouble(value, 0);
        if (!Double.isFinite(parsed)) {
            return;
        }
        double delta = parsed * (subtract ? -1 : 1);
        switch (type) {
            case "long" -> {
                long current = pdc.has(key, PersistentDataType.LONG) ? pdc.get(key, PersistentDataType.LONG) : 0L;
                pdc.set(key, PersistentDataType.LONG, current + (long) delta);
            }
            case "double" -> {
                double current = pdc.has(key, PersistentDataType.DOUBLE) ? pdc.get(key, PersistentDataType.DOUBLE) : 0d;
                pdc.set(key, PersistentDataType.DOUBLE, current + delta);
            }
            default -> {
                int current = pdc.has(key, PersistentDataType.INTEGER) ? pdc.get(key, PersistentDataType.INTEGER) : 0;
                pdc.set(key, PersistentDataType.INTEGER, current + (int) delta);
            }
        }
    }

    private static String sanitizeKey(String raw) {
        char[] key = raw.trim().toLowerCase(Locale.ROOT).toCharArray();
        for (int i = 0; i < key.length; i++) {
            char c = key[i];
            if (!((c >= 'a' && c <= 'z') || (c >= '0' && c <= '9') || c == '_' || c == '.' || c == '/' || c == '-')) {
                key[i] = '_';
            }
        }
        return key.length == 0 ? "meta" : new String(key);
    }

    static double positiveAmount(String arg, String action) {
        double amount = parseDouble(arg, 0);
        if (!Double.isFinite(amount) || amount <= 0) {
            Warnings.once(action + "-amount",
                    "Menu action [" + action + "] needs a positive amount, got '" + arg + "'; stopping the action list.");
            return 0;
        }
        return amount;
    }

    private static float parseFloat(String value, float fallback) {
        try {
            return Float.parseFloat(value.trim());
        } catch (NumberFormatException ignored) {
            return fallback;
        }
    }

    private static double parseDouble(String value, double fallback) {
        try {
            return Double.parseDouble(value.trim());
        } catch (NumberFormatException ignored) {
            return fallback;
        }
    }
}
