package dev.nixoly.nixlib.menu;

import dev.nixoly.nixlib.gui.ClickContext;
import dev.nixoly.nixlib.gui.ConfirmGui;
import dev.nixoly.nixlib.items.ConfigItem;
import dev.nixoly.nixlib.utils.Warnings;

import java.util.Arrays;
import java.util.Map;
import java.util.Objects;
import java.util.function.Consumer;
import java.util.function.UnaryOperator;

public final class ConfirmMenu {

    private ConfirmMenu() {
    }

    public static ConfirmGui.Builder from(Map<String, Object> config, ActionRegistry actions, UnaryOperator<String> text) {
        Objects.requireNonNull(config, "config");
        Objects.requireNonNull(actions, "actions");
        Objects.requireNonNull(text, "text");
        int rows = Math.max(1, Math.min(6, number(config.get("rows"), 3)));
        int size = rows * 9;
        ConfirmGui.Builder builder = ConfirmGui.builder().rows(rows);
        if (config.get("title") != null) {
            builder.title(text.apply(String.valueOf(config.get("title"))));
        }
        if (config.get("filler") instanceof Map<?, ?> filler && !filler.isEmpty()) {
            builder.filler(ConfigItem.build(ConfigMenu.itemSection(filler), text), slots(filler, size));
        }
        if (config.get("question") instanceof Map<?, ?> question) {
            int[] slots = slots(question, size);
            if (slots.length > 0) {
                builder.question(ConfigItem.build(ConfigMenu.itemSection(question), text), slots[0]);
            }
        }
        if (config.get("confirm") instanceof Map<?, ?> confirm) {
            builder.yes(ConfigItem.build(ConfigMenu.itemSection(confirm), text), slots(confirm, size));
            builder.onYesClick(handler(confirm, actions, text));
        }
        if (config.get("cancel") instanceof Map<?, ?> cancel) {
            builder.no(ConfigItem.build(ConfigMenu.itemSection(cancel), text), slots(cancel, size));
            builder.onNoClick(handler(cancel, actions, text));
        }
        return builder;
    }

    private static Consumer<ClickContext> handler(Map<?, ?> section, ActionRegistry actions, UnaryOperator<String> text) {
        ClickActions parsed = ConfigMenu.actions(section);
        return parsed.isEmpty() ? null : parsed.toHandler(actions, text);
    }

    private static int[] slots(Map<?, ?> section, int size) {
        Object raw = ConfigMenu.first(section, "slots", "slot");
        if (raw == null) {
            return new int[0];
        }
        int[] all;
        try {
            all = ConfigMenu.slots(raw, 54);
        } catch (IllegalArgumentException invalid) {
            Warnings.once("confirm-menu:slots:" + raw, "Ignoring slots " + raw + " in a confirm menu: " + invalid.getMessage());
            return new int[0];
        }
        return Arrays.stream(all).filter(slot -> slot < size).toArray();
    }

    private static int number(Object raw, int fallback) {
        try {
            return ConfigMenu.integer(raw, fallback);
        } catch (NumberFormatException invalid) {
            Warnings.once("confirm-menu:rows:" + raw, "'" + raw + "' is not a row count for a confirm menu, using " + fallback + ".");
            return fallback;
        }
    }
}
