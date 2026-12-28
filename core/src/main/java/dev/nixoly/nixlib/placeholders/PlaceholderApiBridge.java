package dev.nixoly.nixlib.placeholders;

import me.clip.placeholderapi.expansion.PlaceholderExpansion;
import org.bukkit.Bukkit;
import org.bukkit.OfflinePlayer;
import org.bukkit.plugin.Plugin;

import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;

public final class PlaceholderApiBridge {

    private static final Map<String, Expansion> REGISTERED = new ConcurrentHashMap<>();

    private PlaceholderApiBridge() {}

    public static boolean isPresent() {
        return Bukkit.getPluginManager().getPlugin("PlaceholderAPI") != null;
    }

    public static boolean register(Plugin plugin, String identifier, PlaceholderRegistry registry) {
        if (!isPresent()) return false;
        Expansion expansion = new Expansion(plugin, identifier, registry);
        if (!expansion.register()) return false;
        REGISTERED.put(expansion.getIdentifier(), expansion);
        return true;
    }

    /** Call it before your classes go away, otherwise PlaceholderAPI keeps asking the old plugin after a reload. */
    public static void unregister(String identifier) {
        Expansion expansion = REGISTERED.remove(identifier.toLowerCase(Locale.ROOT));
        if (expansion != null) {
            expansion.unregister();
        }
    }

    private static final class Expansion extends PlaceholderExpansion {

        private final Plugin plugin;
        private final String identifier;
        private final PlaceholderRegistry registry;

        Expansion(Plugin plugin, String identifier, PlaceholderRegistry registry) {
            this.plugin = Objects.requireNonNull(plugin);
            this.identifier = identifier.toLowerCase(Locale.ROOT);
            this.registry = registry;
        }

        @Override
        public String getIdentifier() {
            return identifier;
        }

        @Override
        public String getAuthor() {
            return String.join(",", plugin.getDescription().getAuthors());
        }

        @Override
        public String getVersion() {
            return plugin.getDescription().getVersion();
        }

        @Override
        public boolean persist() {
            return true;
        }

        @Override
        public String onRequest(OfflinePlayer player, String params) {
            return registry.resolve(player, params);
        }
    }
}
