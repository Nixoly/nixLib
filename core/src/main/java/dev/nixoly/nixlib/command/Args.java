package dev.nixoly.nixlib.command;

import dev.nixoly.nixlib.utils.TimeUtils;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.OfflinePlayer;
import org.bukkit.World;
import org.bukkit.entity.Player;
import org.jetbrains.annotations.NotNull;

import java.time.Duration;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Locale;
import java.util.function.BiFunction;

public final class Args {

    private static final List<String> BOOLEANS = List.of("true", "false");
    private static final List<String> DURATION_HINTS = List.of("30s", "5m", "1h", "1d");
    private static volatile List<String> materialNames;

    private Args() {
    }

    public static ArgumentType<Player> player() {
        return of((ctx, input) -> {
            Player player = Bukkit.getPlayerExact(input);
            if (player == null || !visible(ctx, player)) {
                throw problem("Player not found: " + input);
            }
            return player;
        }, Args::visiblePlayerNames);
    }

    public static ArgumentType<OfflinePlayer> offlinePlayer() {
        return of((ctx, input) -> {
            Player online = Bukkit.getPlayerExact(input);
            if (online != null) {
                return online;
            }
            OfflinePlayer cached = Bukkit.getOfflinePlayerIfCached(input);
            if (cached == null) {
                throw problem("Unknown player: " + input);
            }
            return cached;
        }, Args::visiblePlayerNames);
    }

    public static ArgumentType<Integer> integer() {
        return integer(Integer.MIN_VALUE, Integer.MAX_VALUE);
    }

    public static ArgumentType<Integer> integer(int min, int max) {
        if (min > max) {
            throw new IllegalArgumentException("min > max");
        }
        return of((ctx, input) -> {
            int value;
            try {
                value = Integer.parseInt(input);
            } catch (NumberFormatException e) {
                throw problem("Not a whole number: " + input);
            }
            if (value < min || value > max) {
                throw problem("Must be between " + min + " and " + max + ": " + input);
            }
            return value;
        }, null);
    }

    public static ArgumentType<Double> decimal() {
        return decimal(-Double.MAX_VALUE, Double.MAX_VALUE);
    }

    public static ArgumentType<Double> decimal(double min, double max) {
        if (min > max) {
            throw new IllegalArgumentException("min > max");
        }
        return of((ctx, input) -> {
            double value;
            try {
                value = Double.parseDouble(input);
            } catch (NumberFormatException e) {
                throw problem("Not a number: " + input);
            }
            if (!Double.isFinite(value)) {
                throw problem("Not a number: " + input);
            }
            if (value < min || value > max) {
                throw problem("Must be between " + trim(min) + " and " + trim(max) + ": " + input);
            }
            return value;
        }, null);
    }

    public static ArgumentType<Boolean> bool() {
        return of((ctx, input) -> switch (input.toLowerCase(Locale.ROOT)) {
            case "true", "yes", "on" -> true;
            case "false", "no", "off" -> false;
            default -> throw problem("Expected true or false: " + input);
        }, ctx -> BOOLEANS);
    }

    public static ArgumentType<String> word() {
        return of((ctx, input) -> input, null);
    }

    public static ArgumentType<String> greedyString() {
        return new Simple<>((ctx, input) -> input, null, true);
    }

    public static ArgumentType<String> choice(@NotNull Collection<String> options) {
        List<String> snapshot = List.copyOf(options);
        if (snapshot.isEmpty()) {
            throw new IllegalArgumentException("options must not be empty");
        }
        return of((ctx, input) -> {
            for (String option : snapshot) {
                if (option.equalsIgnoreCase(input)) {
                    return option;
                }
            }
            throw problem("Expected one of " + String.join(", ", snapshot) + ": " + input);
        }, ctx -> snapshot);
    }

    public static <E extends Enum<E>> ArgumentType<E> enumValue(@NotNull Class<E> type) {
        E[] constants = type.getEnumConstants();
        List<String> names = new ArrayList<>(constants.length);
        for (E constant : constants) {
            names.add(constant.name().toLowerCase(Locale.ROOT));
        }
        List<String> suggestions = List.copyOf(names);
        return of((ctx, input) -> {
            String wanted = input.replace('-', '_');
            for (E constant : constants) {
                if (constant.name().equalsIgnoreCase(wanted)) {
                    return constant;
                }
            }
            throw problem("Unknown " + type.getSimpleName().toLowerCase(Locale.ROOT) + ": " + input);
        }, ctx -> suggestions);
    }

    public static ArgumentType<World> world() {
        return of((ctx, input) -> {
            World world = Bukkit.getWorld(input);
            if (world == null) {
                throw problem("Unknown world: " + input);
            }
            return world;
        }, ctx -> {
            List<String> names = new ArrayList<>();
            for (World world : Bukkit.getWorlds()) {
                names.add(world.getName());
            }
            return names;
        });
    }

    public static ArgumentType<Material> material() {
        return of((ctx, input) -> {
            Material material = Material.matchMaterial(input);
            if (material == null || material.isLegacy()) {
                throw problem("Unknown material: " + input);
            }
            return material;
        }, ctx -> materialNames());
    }

    public static ArgumentType<Duration> duration() {
        return of((ctx, input) -> {
            try {
                return TimeUtils.parse(input);
            } catch (IllegalArgumentException e) {
                throw problem("Not a duration (try 30s, 5m, 1h30m): " + input);
            }
        }, ctx -> DURATION_HINTS);
    }

    private static <T> ArgumentType<T> of(BiFunction<CommandContext, String, T> parser, SuggestionProvider suggestions) {
        return new Simple<>(parser, suggestions, false);
    }

    private static ArgumentException problem(String text) {
        return new ArgumentException(Component.text(text, NamedTextColor.RED));
    }

    private static boolean visible(CommandContext ctx, Player target) {
        return !(ctx.sender() instanceof Player viewer) || viewer.canSee(target);
    }

    private static List<String> visiblePlayerNames(CommandContext ctx) {
        List<String> names = new ArrayList<>();
        for (Player online : Bukkit.getOnlinePlayers()) {
            if (visible(ctx, online)) {
                names.add(online.getName());
            }
        }
        return names;
    }

    private static List<String> materialNames() {
        List<String> names = materialNames;
        if (names == null) {
            List<String> out = new ArrayList<>();
            for (Material material : Material.values()) {
                if (!material.isLegacy()) {
                    out.add(material.name().toLowerCase(Locale.ROOT));
                }
            }
            names = List.copyOf(out);
            materialNames = names;
        }
        return names;
    }

    private static String trim(double value) {
        return value == Math.rint(value) && Math.abs(value) < 1e15 ? Long.toString((long) value) : Double.toString(value);
    }

    private record Simple<T>(BiFunction<CommandContext, String, T> parser, SuggestionProvider suggestions,
                             boolean greedy) implements ArgumentType<T> {

        @Override
        public T parse(@NotNull CommandContext context, @NotNull String input) {
            return parser.apply(context, input);
        }

        @Override
        public @NotNull List<String> suggest(@NotNull CommandContext context) {
            return suggestions == null ? List.of() : suggestions.suggest(context);
        }
    }
}
