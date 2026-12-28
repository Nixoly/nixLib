package dev.nixoly.nixlib.utils;

import org.bukkit.Particle;

import java.util.HashMap;
import java.util.Locale;
import java.util.Map;

public final class ParticleUtils {

    private static final String[][] RENAMED = {
            {"EXPLOSION_NORMAL", "POOF"},
            {"EXPLOSION_LARGE", "EXPLOSION"},
            {"EXPLOSION_HUGE", "EXPLOSION_EMITTER"},
            {"FIREWORKS_SPARK", "FIREWORK"},
            {"WATER_BUBBLE", "BUBBLE"},
            {"WATER_SPLASH", "SPLASH"},
            {"WATER_WAKE", "FISHING"},
            {"WATER_DROP", "RAIN"},
            {"SUSPENDED", "UNDERWATER"},
            {"SUSPENDED_DEPTH", "UNDERWATER"},
            {"CRIT_MAGIC", "ENCHANTED_HIT"},
            {"SMOKE_NORMAL", "SMOKE"},
            {"SMOKE_LARGE", "LARGE_SMOKE"},
            {"SPELL", "EFFECT"},
            {"SPELL_INSTANT", "INSTANT_EFFECT"},
            {"SPELL_MOB", "ENTITY_EFFECT"},
            {"SPELL_MOB_AMBIENT", "ENTITY_EFFECT"},
            {"SPELL_WITCH", "WITCH"},
            {"DRIP_WATER", "DRIPPING_WATER"},
            {"DRIP_LAVA", "DRIPPING_LAVA"},
            {"VILLAGER_ANGRY", "ANGRY_VILLAGER"},
            {"VILLAGER_HAPPY", "HAPPY_VILLAGER"},
            {"TOWN_AURA", "MYCELIUM"},
            {"ENCHANTMENT_TABLE", "ENCHANT"},
            {"REDSTONE", "DUST"},
            {"SNOWBALL", "ITEM_SNOWBALL"},
            {"SNOW_SHOVEL", "ITEM_SNOWBALL"},
            {"SLIME", "ITEM_SLIME"},
            {"ITEM_CRACK", "ITEM"},
            {"BLOCK_CRACK", "BLOCK"},
            {"BLOCK_DUST", "BLOCK"},
            {"MOB_APPEARANCE", "ELDER_GUARDIAN"},
            {"TOTEM", "TOTEM_OF_UNDYING"}
    };
    private static final Map<String, Particle> BY_NAME = index();

    private ParticleUtils() {}

    /** Accepts the names used before and after Minecraft 1.20.5 on every version, so {@code REDSTONE} and {@code DUST} are the same. */
    public static Particle parseParticle(String name) {
        if (name == null || name.isBlank()) return null;
        String key = name.trim().toUpperCase(Locale.ROOT);
        if (key.startsWith("MINECRAFT:")) {
            key = key.substring("MINECRAFT:".length());
        }
        return BY_NAME.get(key.replace('-', '_'));
    }

    public static Particle parseParticle(String name, Particle fallback) {
        Particle particle = parseParticle(name);
        return particle == null ? fallback : particle;
    }

    private static Map<String, Particle> index() {
        Map<String, Particle> out = new HashMap<>();
        for (Particle particle : Particle.values()) {
            out.put(particle.name(), particle);
        }
        for (String[] names : RENAMED) {
            Particle old = out.get(names[0]);
            Particle current = out.get(names[1]);
            if (old == null && current != null) {
                out.put(names[0], current);
            } else if (current == null && old != null) {
                out.put(names[1], old);
            }
        }
        return out;
    }
}
