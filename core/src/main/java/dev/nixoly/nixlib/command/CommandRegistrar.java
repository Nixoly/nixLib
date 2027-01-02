package dev.nixoly.nixlib.command;

import dev.nixoly.nixlib.scheduler.SchedulerProvider;
import dev.nixoly.nixlib.utils.ReflectionUtils;
import org.bukkit.Bukkit;
import org.bukkit.command.Command;
import org.bukkit.command.CommandMap;
import org.bukkit.command.PluginIdentifiableCommand;
import org.bukkit.plugin.Plugin;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.WeakHashMap;

public final class CommandRegistrar {

    private static final Map<Plugin, CommandBackend> PAPER = new WeakHashMap<>();
    private static boolean outdated;

    private CommandRegistrar() {
    }

    public static synchronized boolean register(@NotNull Plugin plugin, @NotNull CommandSpec spec) {
        CommandMap map = commandMap(plugin);
        if (map == null) {
            plugin.getLogger().warning("Could not resolve the server command map; /" + spec.label()
                    + " was not registered.");
            return false;
        }
        CommandBackend paper = PAPER.computeIfAbsent(plugin, CommandRegistrar::paperCommands);
        removeExisting(map, plugin, spec.label(), spec.aliases(), paper.unregister(spec.label()));
        boolean primary = paper.register(plugin, map, new NixCommand(spec));
        if (!primary) {
            plugin.getLogger().info("/" + spec.label() + " was already taken; it is also reachable as /"
                    + fallbackPrefix(plugin) + ":" + spec.label() + ".");
        }
        outdated = true;
        resend(plugin);
        return true;
    }

    public static void unregister(@NotNull Plugin plugin, @NotNull CommandSpec spec) {
        unregister(plugin, spec.label(), spec.aliases());
    }

    public static synchronized void unregister(@NotNull Plugin plugin, @NotNull String label, @NotNull List<String> aliases) {
        CommandMap map = commandMap(plugin);
        CommandBackend paper = PAPER.get(plugin);
        boolean brigadier = paper != null && paper.unregister(label);
        outdated |= map != null && removeExisting(map, plugin, label, aliases, brigadier);
        if (outdated && (plugin.isEnabled() || paper == null || paper.isEmpty())) {
            resend(plugin);
        }
    }

    private static void resend(Plugin plugin) {
        if (plugin.isEnabled()) {
            try {
                SchedulerProvider.create(plugin).runGlobal(CommandRegistrar::resendNow);
                return;
            } catch (UnsupportedOperationException foliaModuleMissing) {
            }
        }
        resendNow();
    }

    private static synchronized void resendNow() {
        if (outdated && !stopping()) {
            outdated = false;
            syncCommands();
        }
    }

    private static boolean stopping() {
        try {
            return Bukkit.isStopping();
        } catch (NoSuchMethodError | RuntimeException unsupported) {
            return false;
        }
    }

    private static boolean removeExisting(@NotNull CommandMap map, @NotNull Plugin plugin,
                                          @NotNull String label, @NotNull List<String> aliases,
                                          boolean brigadier) {
        Map<String, Command> known = knownCommands(map);
        if (known == null) {
            return false;
        }
        String prefix = fallbackPrefix(plugin);
        boolean removed = false;
        for (String name : labels(label, aliases)) {
            removed |= removeIfOurs(known, name, brigadier ? plugin : null);
            removed |= removeIfOurs(known, prefix + ":" + name, brigadier ? plugin : null);
        }
        return removed;
    }

    private static List<String> labels(String label, List<String> aliases) {
        List<String> labels = new ArrayList<>();
        labels.add(label.toLowerCase(Locale.ROOT));
        for (String alias : aliases) {
            labels.add(alias.toLowerCase(Locale.ROOT));
        }
        return labels;
    }

    private static boolean removeIfOurs(@NotNull Map<String, Command> known, @NotNull String key,
                                        @Nullable Plugin brigadierOwner) {
        Command existing = known.get(key);
        boolean ours = existing instanceof NixCommand
                || brigadierOwner != null && existing instanceof PluginIdentifiableCommand owned
                && owned.getPlugin() == brigadierOwner;
        if (!ours) {
            return false;
        }
        known.remove(key);
        existing.unregister(null);
        return true;
    }

    private static CommandBackend paperCommands(Plugin plugin) {
        if (!ReflectionUtils.classExists("io.papermc.paper.command.brigadier.Commands")) {
            return CommandBackend.NONE;
        }
        try {
            return (CommandBackend) Class.forName("dev.nixoly.nixlib.command.PaperCommands")
                    .getDeclaredConstructor().newInstance();
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException("Paper command support is missing from the nixLib core jar", e);
        }
    }

    static String fallbackPrefix(@NotNull Plugin plugin) {
        return plugin.getName().toLowerCase(Locale.ROOT);
    }

    private static CommandMap commandMap(@NotNull Plugin plugin) {
        try {
            Method getter = Bukkit.getServer().getClass().getMethod("getCommandMap");
            Object result = getter.invoke(Bukkit.getServer());
            if (result instanceof CommandMap map) {
                return map;
            }
        } catch (Throwable ignored) {
        }
        try {
            Field field = Bukkit.getPluginManager().getClass().getDeclaredField("commandMap");
            field.setAccessible(true);
            Object result = field.get(Bukkit.getPluginManager());
            if (result instanceof CommandMap map) {
                return map;
            }
        } catch (Throwable t) {
            plugin.getLogger().warning("Command map lookup failed: " + t.getMessage());
        }
        return null;
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Command> knownCommands(@NotNull CommandMap map) {
        Class<?> type = map.getClass();
        while (type != null) {
            try {
                Field field = type.getDeclaredField("knownCommands");
                field.setAccessible(true);
                Object value = field.get(map);
                if (value instanceof Map<?, ?>) {
                    return (Map<String, Command>) value;
                }
            } catch (NoSuchFieldException ignored) {
                type = type.getSuperclass();
            } catch (Throwable t) {
                return null;
            }
        }
        return null;
    }

    private static void syncCommands() {
        try {
            Bukkit.getServer().getClass().getMethod("syncCommands").invoke(Bukkit.getServer());
        } catch (Throwable ignored) {
        }
    }
}
