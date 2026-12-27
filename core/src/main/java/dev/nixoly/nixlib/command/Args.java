package dev.nixoly.nixlib.command;

import dev.nixoly.nixlib.items.CustomItem;
import dev.nixoly.nixlib.items.CustomItems;
import dev.nixoly.nixlib.utils.SoundUtils;
import dev.nixoly.nixlib.utils.TimeUtils;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.OfflinePlayer;
import org.bukkit.Registry;
import org.bukkit.Sound;
import org.bukkit.World;
import org.bukkit.command.BlockCommandSender;
import org.bukkit.enchantments.Enchantment;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.jetbrains.annotations.NotNull;

import java.time.Duration;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import java.util.function.BiFunction;

public final class Args {

    private static final List<String> BOOLEANS = List.of("true", "false");
    private static final List<String> DURATION_HINTS = List.of("30s", "5m", "1h", "1d");
    private static final List<String> SELECTORS = List.of("@a", "@p", "@r", "@s", "*");
    private static final List<String> RELATIVE_HINTS = List.of("~", "~1", "~-1");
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
        return of(new ArgumentSyntax.Whole(min, max), (ctx, input) -> {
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
        return of(new ArgumentSyntax.Decimal(min, max), (ctx, input) -> {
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
        return of(ArgumentSyntax.ANY, (ctx, input) -> input, null);
    }

    public static ArgumentType<String> greedyString() {
        return new Simple<>((ctx, input) -> input, null, true, ArgumentSyntax.ANY);
    }

    public static ArgumentType<String> choice(@NotNull Collection<String> options) {
        List<String> snapshot = List.copyOf(options);
        if (snapshot.isEmpty()) {
            throw new IllegalArgumentException("options must not be empty");
        }
        return of(ArgumentSyntax.ANY, (ctx, input) -> {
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
        return of(ArgumentSyntax.ANY, (ctx, input) -> {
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

    public enum Axis {
        X,
        Y,
        Z
    }

    public static ArgumentType<List<Player>> players() {
        return of(ArgumentSyntax.ANY, (ctx, input) -> {
            List<Player> out = new ArrayList<>();
            switch (input.toLowerCase(Locale.ROOT)) {
                case "@a", "*" -> {
                    for (Player online : Bukkit.getOnlinePlayers()) {
                        if (visible(ctx, online)) {
                            out.add(online);
                        }
                    }
                }
                case "@s" -> {
                    if (!(ctx.sender() instanceof Player self)) {
                        throw problem("Only players can use @s");
                    }
                    out.add(self);
                }
                case "@p" -> {
                    Player nearest = nearest(ctx);
                    if (nearest != null) {
                        out.add(nearest);
                    }
                }
                case "@r" -> {
                    List<String> names = visiblePlayerNames(ctx);
                    if (!names.isEmpty()) {
                        out.add(Bukkit.getPlayerExact(names.get(ThreadLocalRandom.current().nextInt(names.size()))));
                    }
                }
                default -> {
                    for (String name : input.split(",")) {
                        Player player = Bukkit.getPlayerExact(name.trim());
                        if (player == null || !visible(ctx, player)) {
                            throw problem("Player not found: " + name.trim());
                        }
                        if (!out.contains(player)) {
                            out.add(player);
                        }
                    }
                }
            }
            if (out.isEmpty()) {
                throw problem("No players matched " + input);
            }
            return out;
        }, ctx -> {
            List<String> names = new ArrayList<>(SELECTORS);
            names.addAll(visiblePlayerNames(ctx));
            return names;
        });
    }

    public static ArgumentType<Double> coordinate(@NotNull Axis axis) {
        return of(ArgumentSyntax.ANY, (ctx, input) -> {
            boolean relative = input.startsWith("~");
            String number = relative ? input.substring(1) : input;
            double offset;
            try {
                offset = number.isEmpty() ? 0D : Double.parseDouble(number);
            } catch (NumberFormatException e) {
                throw problem("Not a coordinate: " + input);
            }
            if (!Double.isFinite(offset)) {
                throw problem("Not a coordinate: " + input);
            }
            if (!relative) {
                return offset;
            }
            Location origin = origin(ctx);
            if (origin == null) {
                throw problem("Relative coordinates need a position: " + input);
            }
            double base = switch (axis) {
                case X -> origin.getX();
                case Y -> origin.getY();
                case Z -> origin.getZ();
            };
            return base + offset;
        }, ctx -> RELATIVE_HINTS);
    }

    public static ArgumentType<ItemStack> item() {
        return of((ctx, input) -> {
            CustomItem custom = CustomItems.get(input.toLowerCase(Locale.ROOT));
            if (custom != null) {
                return custom.create();
            }
            Material material = Material.matchMaterial(input);
            if (material == null || material.isLegacy() || !material.isItem() || material.isAir()) {
                throw problem("Unknown item: " + input);
            }
            return new ItemStack(material);
        }, ctx -> {
            List<String> names = new ArrayList<>(customItemIds());
            names.addAll(materialNames());
            return names;
        });
    }

    public static ArgumentType<CustomItem> customItem() {
        return of((ctx, input) -> {
            CustomItem custom = CustomItems.get(input.toLowerCase(Locale.ROOT));
            if (custom == null) {
                throw problem("Unknown custom item: " + input);
            }
            return custom;
        }, ctx -> customItemIds());
    }

    @SuppressWarnings("deprecation")
    public static ArgumentType<Enchantment> enchantment() {
        return of((ctx, input) -> {
            NamespacedKey key = NamespacedKey.fromString(input.toLowerCase(Locale.ROOT));
            Enchantment enchantment = key == null ? null : Registry.ENCHANTMENT.get(key);
            if (enchantment == null) {
                throw problem("Unknown enchantment: " + input);
            }
            return enchantment;
        }, ctx -> {
            List<String> names = new ArrayList<>();
            for (Enchantment enchantment : Registry.ENCHANTMENT) {
                NamespacedKey key = enchantment.getKey();
                names.add(key.getNamespace().equals(NamespacedKey.MINECRAFT) ? key.getKey() : key.toString());
            }
            return names;
        });
    }

    public static ArgumentType<Sound> sound() {
        return of((ctx, input) -> {
            Sound sound = SoundUtils.parseSound(input);
            if (sound == null) {
                throw problem("Unknown sound: " + input);
            }
            return sound;
        }, null);
    }

    public static ArgumentType<UUID> uuid() {
        return of((ctx, input) -> {
            String text = input.length() == 32 ? input.replaceFirst(
                    "(\\p{XDigit}{8})(\\p{XDigit}{4})(\\p{XDigit}{4})(\\p{XDigit}{4})(\\p{XDigit}{12})", "$1-$2-$3-$4-$5") : input;
            try {
                UUID id = UUID.fromString(text);
                if (!id.toString().equalsIgnoreCase(text)) {
                    throw problem("Not a UUID: " + input);
                }
                return id;
            } catch (IllegalArgumentException e) {
                throw problem("Not a UUID: " + input);
            }
        }, null);
    }

    private static Location origin(CommandContext ctx) {
        if (ctx.sender() instanceof Entity entity) {
            return entity.getLocation();
        }
        if (ctx.sender() instanceof BlockCommandSender block) {
            return block.getBlock().getLocation().add(0.5, 0, 0.5);
        }
        return null;
    }

    private static Player nearest(CommandContext ctx) {
        Location origin = origin(ctx);
        if (origin == null) {
            return null;
        }
        Player best = null;
        double bestDistance = Double.MAX_VALUE;
        for (Player online : origin.getWorld().getPlayers()) {
            if (!visible(ctx, online)) {
                continue;
            }
            double distance = online.getLocation().distanceSquared(origin);
            if (distance < bestDistance) {
                bestDistance = distance;
                best = online;
            }
        }
        return best;
    }

    private static List<String> customItemIds() {
        List<String> ids = new ArrayList<>();
        for (CustomItem custom : CustomItems.all()) {
            ids.add(custom.id());
        }
        return ids;
    }

    private static <T> ArgumentType<T> of(BiFunction<CommandContext, String, T> parser, SuggestionProvider suggestions) {
        return of(ArgumentSyntax.WORD, parser, suggestions);
    }

    private static <T> ArgumentType<T> of(ArgumentSyntax syntax, BiFunction<CommandContext, String, T> parser,
                                          SuggestionProvider suggestions) {
        return new Simple<>(parser, suggestions, false, syntax);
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
                             boolean greedy, ArgumentSyntax syntax) implements ArgumentType<T> {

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
