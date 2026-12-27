package dev.nixoly.nixlib.command;

import com.mojang.brigadier.StringReader;
import com.mojang.brigadier.arguments.ArgumentType;
import dev.nixoly.nixlib.world.WorldThreadAccess;
import io.papermc.paper.command.brigadier.CommandSourceStack;
import io.papermc.paper.command.brigadier.argument.CustomArgumentType;
import io.papermc.paper.plugin.lifecycle.event.types.LifecycleEvents;
import org.bukkit.Bukkit;
import org.bukkit.plugin.Plugin;

import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

final class PaperCommands implements CommandBackend {

    private final Map<String, NixCommand> live = new ConcurrentHashMap<>();
    private boolean listening;
    private volatile boolean published;

    @Override
    public synchronized boolean register(Plugin plugin, NixCommand command) {
        if (published || serverStarted()) {
            return false;
        }
        if (!listening) {
            try {
                plugin.getLifecycleManager().registerEventHandler(LifecycleEvents.COMMANDS, event -> {
                    published = true;
                    for (NixCommand each : live.values()) {
                        var node = new BrigadierTree<>(each, CommandSourceStack::getSender, Word::new).build();
                        event.registrar().register(node, each.getDescription(),
                                each.getAliases().stream().map(PaperCommands::key).toList());
                    }
                });
            } catch (IllegalStateException pluginAlreadyEnabled) {
                return false;
            }
            listening = true;
        }
        live.put(key(command.getName()), command);
        return true;
    }

    @Override
    public synchronized boolean unregister(String label) {
        return live.remove(key(label)) != null;
    }

    private static boolean serverStarted() {
        if (!WorldThreadAccess.isMultithreadedServer()) {
            return Bukkit.getCurrentTick() > 0;
        }
        try {
            return (boolean) Bukkit.class.getMethod("isGlobalTickThread").invoke(null) || Bukkit.getCurrentTick() > 0;
        } catch (ReflectiveOperationException | IllegalStateException notTicking) {
            return false;
        }
    }

    private static String key(String label) {
        return label.toLowerCase(Locale.ROOT);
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
