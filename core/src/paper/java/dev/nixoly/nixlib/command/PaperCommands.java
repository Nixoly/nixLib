package dev.nixoly.nixlib.command;

import com.mojang.brigadier.StringReader;
import com.mojang.brigadier.arguments.ArgumentType;
import io.papermc.paper.command.brigadier.CommandSourceStack;
import io.papermc.paper.command.brigadier.Commands;
import io.papermc.paper.command.brigadier.argument.CustomArgumentType;
import io.papermc.paper.plugin.lifecycle.event.types.LifecycleEvents;
import org.bukkit.Bukkit;
import org.bukkit.command.Command;
import org.bukkit.command.CommandMap;
import org.bukkit.plugin.Plugin;

final class PaperCommands implements CommandBackend {

    private final BrigadierLabels labels = new BrigadierLabels(Command::canBeOverriden);
    private boolean listening;

    @Override
    public boolean register(Plugin plugin, CommandMap map, NixCommand command) {
        if (!listening) {
            try {
                plugin.getLifecycleManager().registerEventHandler(LifecycleEvents.COMMANDS,
                        event -> publish(plugin, map, event.registrar()));
                listening = true;
            } catch (IllegalStateException pluginAlreadyEnabled) {
            }
        }
        return labels.claim(plugin, map, command);
    }

    @Override
    public boolean unregister(String label) {
        return labels.remove(label);
    }

    @Override
    public boolean isEmpty() {
        return labels.isEmpty();
    }

    private void publish(Plugin plugin, CommandMap map, Commands registrar) {
        labels.publish(plugin, map, (command, aliases) -> registrar.register(
                new BrigadierTree<>(command, CommandSourceStack::getSender, Word::new).build(),
                command.getDescription(), aliases));
        if (plugin.isEnabled()) {
            Bukkit.getGlobalRegionScheduler().execute(plugin, () -> labels.restrictHelp(plugin, Bukkit.getHelpMap()));
        }
    }

    private record Word<N>(ArgumentType<N> nativeType) implements CustomArgumentType<String, N> {

        @Override
        public String parse(StringReader reader) {
            int start = reader.getCursor();
            while (reader.canRead() && reader.peek() != ' ') {
                reader.skip();
            }
            return reader.getString().substring(start, reader.getCursor());
        }

        @Override
        public ArgumentType<N> getNativeType() {
            return nativeType;
        }
    }
}
