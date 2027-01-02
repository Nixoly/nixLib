package dev.nixoly.nixlib.command;

import org.bukkit.command.CommandMap;
import org.bukkit.plugin.Plugin;

interface CommandBackend {

    CommandBackend NONE = new CommandBackend() {
        @Override
        public boolean register(Plugin plugin, CommandMap map, NixCommand command) {
            return map.register(CommandRegistrar.fallbackPrefix(plugin), command);
        }

        @Override
        public boolean unregister(String label) {
            return false;
        }

        @Override
        public boolean isEmpty() {
            return true;
        }
    };

    boolean register(Plugin plugin, CommandMap map, NixCommand command);

    boolean unregister(String label);

    boolean isEmpty();
}
