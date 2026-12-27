package dev.nixoly.nixlib.command;

import org.bukkit.plugin.Plugin;

interface CommandBackend {

    CommandBackend NONE = new CommandBackend() {
        @Override
        public boolean register(Plugin plugin, NixCommand command) {
            return false;
        }

        @Override
        public boolean unregister(String label) {
            return false;
        }
    };

    boolean register(Plugin plugin, NixCommand command);

    boolean unregister(String label);
}
