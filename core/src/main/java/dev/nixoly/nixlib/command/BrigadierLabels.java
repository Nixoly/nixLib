package dev.nixoly.nixlib.command;

import org.bukkit.command.Command;
import org.bukkit.command.CommandMap;
import org.bukkit.command.PluginCommand;
import org.bukkit.command.PluginIdentifiableCommand;
import org.bukkit.help.HelpMap;
import org.bukkit.help.HelpTopic;
import org.bukkit.plugin.Plugin;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.BiConsumer;
import java.util.function.Predicate;

final class BrigadierLabels {

    private final Map<String, NixCommand> live = new LinkedHashMap<>();
    private final Map<String, NixCommand> published = new HashMap<>();
    private final Predicate<Command> brigadier;

    BrigadierLabels(Predicate<Command> brigadier) {
        this.brigadier = brigadier;
    }

    synchronized boolean claim(Plugin plugin, CommandMap map, NixCommand command) {
        Map<String, Command> known = map.getKnownCommands();
        String label = key(command.getName());
        Map<String, Command> taken = new HashMap<>();
        List<String> names = new ArrayList<>(command.getAliases());
        names.add(label);
        for (String name : names) {
            Command current = known.get(name);
            if (current instanceof PluginIdentifiableCommand owned && owned.getPlugin() != plugin && brigadier.test(current)) {
                taken.put(name, current);
            }
        }
        boolean primary = map.register(CommandRegistrar.fallbackPrefix(plugin), command);
        known.putAll(taken);
        live.put(label, command);
        return primary && !taken.containsKey(label);
    }

    synchronized boolean remove(String label) {
        NixCommand gone = live.remove(key(label));
        return published.values().removeIf(command -> command == gone);
    }

    synchronized boolean isEmpty() {
        return live.isEmpty();
    }

    synchronized void publish(Plugin plugin, CommandMap map, BiConsumer<NixCommand, List<String>> registrar) {
        Map<String, Command> known = map.getKnownCommands();
        String prefix = CommandRegistrar.fallbackPrefix(plugin);
        for (NixCommand command : live.values()) {
            String label = key(command.getName());
            boolean ownPluginYml = known.get(label) instanceof PluginCommand declared && declared.getPlugin() == plugin;
            if (ownPluginYml || holds(known, label, command)) {
                published.put(label, command);
                registrar.accept(command, claimAliases(known, prefix, command));
            } else if (published.get(label) == command) {
                map.register(prefix, command);
            }
        }
    }

    synchronized void restrictHelp(Plugin plugin, HelpMap help) {
        String prefix = CommandRegistrar.fallbackPrefix(plugin);
        published.forEach((name, command) -> {
            restrict(help.getHelpTopic("/" + name), command.getPermission());
            restrict(help.getHelpTopic("/" + prefix + ":" + name), prefix + ".help");
        });
    }

    private static void restrict(HelpTopic topic, String permission) {
        if (topic != null && permission != null) {
            topic.amendCanSee(permission);
        }
    }

    private List<String> claimAliases(Map<String, Command> known, String prefix, NixCommand command) {
        List<String> aliases = new ArrayList<>();
        for (String alias : command.getAliases()) {
            if (holds(known, alias, command)) {
                known.remove(alias);
                known.remove(prefix + ":" + alias);
                published.put(alias, command);
            }
            if (published.get(alias) == command) {
                aliases.add(alias);
            }
        }
        return aliases;
    }

    private boolean holds(Map<String, Command> known, String label, NixCommand command) {
        Command current = known.get(label);
        return current == command
                || published.get(label) == command && (current == null || brigadier.test(current));
    }

    private static String key(String label) {
        return label.toLowerCase(Locale.ROOT);
    }
}
