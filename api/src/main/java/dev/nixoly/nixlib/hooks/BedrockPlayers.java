package dev.nixoly.nixlib.hooks;

import dev.nixoly.nixlib.utils.Warnings;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.util.UUID;

public final class BedrockPlayers {

    private static volatile Source floodgate;
    private static volatile Source geyser;

    private BedrockPlayers() {
    }

    public static boolean isBedrock(Player player) {
        return isBedrock(player.getUniqueId());
    }

    public static boolean isBedrock(UUID id) {
        return (id.getMostSignificantBits() == 0L && id.getLeastSignificantBits() != 0L) || askFloodgate(id) || askGeyser(id);
    }

    private static boolean askFloodgate(UUID id) {
        if (!enabled("floodgate")) {
            return false;
        }
        Source source = floodgate;
        if (source == null) {
            source = Source.find("org.geysermc.floodgate.api.FloodgateApi", "getInstance", "isFloodgatePlayer");
            floodgate = source;
        }
        return source.knows(id);
    }

    private static boolean askGeyser(UUID id) {
        if (!enabled("Geyser-Spigot")) {
            return false;
        }
        Source source = geyser;
        if (source == null) {
            source = Source.find("org.geysermc.geyser.api.GeyserApi", "api", "isBedrockPlayer");
            geyser = source;
        }
        return source.knows(id);
    }

    private static boolean enabled(String plugin) {
        return Bukkit.getPluginManager().isPluginEnabled(plugin);
    }

    private record Source(String name, Method instance, Method check) {

        static Source find(String className, String accessor, String check) {
            try {
                Class<?> api = Class.forName(className);
                return new Source(className, api.getMethod(accessor), api.getMethod(check, UUID.class));
            } catch (ClassNotFoundException | NoSuchMethodException | LinkageError e) {
                Warnings.once("bedrock:" + className, "Bedrock players cannot be detected through " + className + ": " + e);
                return new Source(className, null, null);
            }
        }

        boolean knows(UUID id) {
            if (instance == null) {
                return false;
            }
            try {
                Object api = instance.invoke(null);
                return api != null && (boolean) check.invoke(api, id);
            } catch (IllegalAccessException | InvocationTargetException e) {
                Warnings.once("bedrock-call:" + name, "Asking " + name + " about a player failed: " + e.getCause());
                return false;
            }
        }
    }
}
