package dev.nixoly.nixlib.menu;

import dev.nixoly.nixlib.NixLib;
import dev.nixoly.nixlib.concurrent.ThreadGuard;
import dev.nixoly.nixlib.config.yaml.YamlReader;
import dev.nixoly.nixlib.gui.Gui;
import dev.nixoly.nixlib.gui.PagedGui;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.BiFunction;
import java.util.function.Function;
import java.util.logging.Level;
import java.util.stream.Stream;

public final class MenuRegistry {

    private final ActionRegistry actions;
    private final RequirementRegistry requirements;
    private final Map<String, Function<Player, List<Map<String, String>>>> providers = new ConcurrentHashMap<>();
    private volatile Map<String, ConfigMenu> menus = Map.of();
    private volatile BiFunction<Player, String, String> placeholders =
            (player, text) -> Integrations.placeholdersAvailable() ? Integrations.parsePlaceholders(player, text) : text;

    private MenuRegistry(ActionRegistry actions, RequirementRegistry requirements) {
        this.actions = actions;
        this.requirements = requirements;
        actions.register("openguimenu", (ctx, arg) -> openFromAction(ctx, arg));
        actions.register("openmenu", (ctx, arg) -> openFromAction(ctx, arg));
        actions.register("refresh", (ctx, arg) -> {
            Gui gui = ctx.gui();
            if (gui instanceof MenuView view) {
                view.render();
            } else if (gui instanceof PagedGui paged) {
                paged.refresh();
            }
        });
    }

    public static MenuRegistry create(Plugin plugin) {
        return new MenuRegistry(ActionRegistry.createDefault(plugin), RequirementRegistry.createDefault());
    }

    public static MenuRegistry create(ActionRegistry actions, RequirementRegistry requirements) {
        return new MenuRegistry(Objects.requireNonNull(actions, "actions"), Objects.requireNonNull(requirements, "requirements"));
    }

    public ActionRegistry actions() {
        return actions;
    }

    public RequirementRegistry requirements() {
        return requirements;
    }

    public MenuRegistry placeholders(BiFunction<Player, String, String> resolver) {
        this.placeholders = Objects.requireNonNull(resolver, "resolver");
        return this;
    }

    public MenuRegistry provider(String name, Function<Player, List<Map<String, String>>> provider) {
        providers.put(name.toLowerCase(Locale.ROOT), Objects.requireNonNull(provider, "provider"));
        return this;
    }

    public ConfigMenu register(String id, Map<?, ?> root) {
        ConfigMenu menu = ConfigMenu.parse(id, root, this);
        synchronized (this) {
            Map<String, ConfigMenu> next = new HashMap<>(menus);
            next.put(key(id), menu);
            menus = Map.copyOf(next);
        }
        return menu;
    }

    public ConfigMenu get(String id) {
        return menus.get(key(id));
    }

    public Collection<ConfigMenu> all() {
        return menus.values();
    }

    public boolean open(Player player, String id) {
        return open(player, id, Map.of());
    }

    public boolean open(Player player, String id, Map<String, String> args) {
        ConfigMenu menu = get(id);
        if (menu == null) {
            NixLib.logger().warning("No menu called '" + id + "'");
            return false;
        }
        return menu.open(player, args);
    }

    public int loadFolder(Path folder) {
        ThreadGuard.blocking("MenuRegistry.loadFolder");
        Loaded loaded = read(folder);
        swap(loaded);
        return loaded.menus.size();
    }

    public CompletableFuture<Integer> loadFolderAsync(Path folder) {
        return CompletableFuture.supplyAsync(() -> read(folder), NixLib.get().io()).thenApply(loaded -> {
            swap(loaded);
            return loaded.menus.size();
        });
    }

    String resolve(Player player, Map<String, String> args, String text) {
        if (text == null || text.isEmpty()) {
            return "";
        }
        String out = text;
        if (out.indexOf('{') >= 0) {
            out = out.replace("{player}", player.getName());
            for (Map.Entry<String, String> arg : args.entrySet()) {
                out = out.replace("{" + arg.getKey() + "}", arg.getValue());
            }
        }
        return out.indexOf('%') >= 0 ? placeholders.apply(player, out) : out;
    }

    List<Map<String, String>> content(String provider, Player player) {
        Function<Player, List<Map<String, String>>> source = providers.get(provider.toLowerCase(Locale.ROOT));
        if (source == null) {
            NixLib.logger().warning("Menu content provider '" + provider + "' is not registered");
            return List.of();
        }
        return source.apply(player);
    }

    private void openFromAction(ActionContext ctx, String arg) {
        String[] parts = arg.trim().split("\\s+");
        if (parts.length == 0 || parts[0].isEmpty()) {
            return;
        }
        Map<String, String> args = new LinkedHashMap<>();
        for (int i = 1; i < parts.length; i++) {
            int eq = parts[i].indexOf('=');
            if (eq > 0) {
                args.put(parts[i].substring(0, eq), parts[i].substring(eq + 1));
            } else {
                args.put(String.valueOf(i - 1), parts[i]);
            }
        }
        open(ctx.player(), parts[0], args);
    }

    private Loaded read(Path folder) {
        Map<String, ConfigMenu> parsed = new HashMap<>();
        if (!Files.isDirectory(folder)) {
            return new Loaded(parsed);
        }
        try (Stream<Path> files = Files.list(folder)) {
            for (Path file : files.filter(f -> f.getFileName().toString().endsWith(".yml")).sorted().toList()) {
                String name = file.getFileName().toString();
                String id = name.substring(0, name.length() - 4);
                try {
                    Map<String, Object> root = YamlReader.read(Files.readString(file, StandardCharsets.UTF_8));
                    parsed.put(key(id), ConfigMenu.parse(id, root, this));
                } catch (IOException | RuntimeException e) {
                    NixLib.logger().log(Level.SEVERE, "Could not load menu " + name + ": " + e.getMessage());
                }
            }
        } catch (IOException e) {
            NixLib.logger().log(Level.SEVERE, "Could not list menus in " + folder, e);
        }
        return new Loaded(parsed);
    }

    private synchronized void swap(Loaded loaded) {
        menus = Map.copyOf(loaded.menus);
    }

    private static String key(String id) {
        return id.trim().toLowerCase(Locale.ROOT);
    }

    private record Loaded(Map<String, ConfigMenu> menus) {
    }
}
