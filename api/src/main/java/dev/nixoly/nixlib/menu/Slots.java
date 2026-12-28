package dev.nixoly.nixlib.menu;

import dev.nixoly.nixlib.utils.Warnings;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;

public final class Slots {

    private Slots() {
    }

    /** Reads {@code 4}, {@code "0-8, 13"} or a list of those. Throws when a slot is not a number or outside the menu. */
    public static int[] parse(Object raw, int size) {
        int[] slots = read(raw);
        for (int slot : slots) {
            if (slot < 0 || slot >= size) {
                throw new IllegalArgumentException("slot " + slot + " is outside the menu (size " + size + ")");
            }
        }
        return slots;
    }

    private static int[] read(Object raw) {
        List<Integer> out = new ArrayList<>();
        List<?> parts = raw instanceof List<?> list ? list : List.of(raw);
        for (Object part : parts) {
            for (String piece : String.valueOf(part).split(",")) {
                String text = piece.trim();
                if (text.isEmpty()) {
                    continue;
                }
                int dash = text.indexOf('-', 1);
                int from = Integer.parseInt(dash < 0 ? text : text.substring(0, dash).trim());
                int to = dash < 0 ? from : Integer.parseInt(text.substring(dash + 1).trim());
                for (int slot = Math.min(from, to); slot <= Math.max(from, to); slot++) {
                    out.add(slot);
                }
            }
        }
        return out.stream().mapToInt(Integer::intValue).toArray();
    }

    /** The {@code slots} or {@code slot} of an item section. Slots outside the menu are left out, unreadable ones are logged once. */
    public static int[] of(Map<?, ?> section, int size) {
        Object raw = section == null ? null : ConfigMenu.first(section, "slots", "slot");
        if (raw == null) {
            return new int[0];
        }
        try {
            return Arrays.stream(read(raw)).filter(slot -> slot >= 0 && slot < size).toArray();
        } catch (NumberFormatException invalid) {
            Warnings.once("menu:slots:" + raw, "Ignoring slots " + raw + " in a menu: " + invalid.getMessage());
            return new int[0];
        }
    }
}
