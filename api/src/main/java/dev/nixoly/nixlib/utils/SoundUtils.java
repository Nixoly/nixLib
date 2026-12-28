package dev.nixoly.nixlib.utils;

import org.bukkit.Keyed;
import org.bukkit.NamespacedKey;
import org.bukkit.Registry;
import org.bukkit.Sound;
import org.bukkit.entity.Player;

import java.util.HashMap;
import java.util.Locale;
import java.util.Map;

public final class SoundUtils {

    private static volatile Map<String, Sound> byName;

    private SoundUtils() {}

    /** Resolves a modern key such as {@code block.note_block.bass} or an enum-style name such as {@code BLOCK_NOTE_BLOCK_BASS}. */
    public static Sound parseSound(String name) {
        if (name == null || name.isBlank()) return null;
        String key = name.trim().toLowerCase(Locale.ROOT);
        if (key.startsWith("minecraft:")) {
            key = key.substring("minecraft:".length());
        }
        return names().get(key.replace('-', '_'));
    }

    public static Sound parseSound(String name, Sound fallback) {
        Sound sound = parseSound(name);
        return sound == null ? fallback : sound;
    }

    private static Map<String, Sound> names() {
        Map<String, Sound> known = byName;
        if (known == null) {
            known = index(Registry.SOUNDS);
            byName = known;
        }
        return known;
    }

    static <T extends Keyed> Map<String, T> index(Iterable<T> sounds) {
        Map<String, T> out = new HashMap<>();
        for (T sound : sounds) {
            NamespacedKey key = ((Keyed) sound).getKey();
            String name = key.getNamespace().equals(NamespacedKey.MINECRAFT) ? key.getKey() : key.toString();
            out.put(name, sound);
            out.putIfAbsent(name.replace('.', '_'), sound);
        }
        return out;
    }

    public static void playSound(Player player, String name, float volume, float pitch) {
        if (player == null) return;
        Sound sound = parseSound(name);
        if (sound != null) {
            player.playSound(player.getLocation(), sound, volume, pitch);
        }
    }
}
