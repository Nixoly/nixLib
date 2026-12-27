package dev.nixoly.nixlib.bench;

import be.seeseemelk.mockbukkit.MockBukkit;
import be.seeseemelk.mockbukkit.ServerMock;
import dev.nixoly.nixlib.NixLib;
import dev.nixoly.nixlib.collection.ExpiringCache;
import dev.nixoly.nixlib.concurrent.Profiler;
import dev.nixoly.nixlib.config.ConfigView;
import dev.nixoly.nixlib.config.yaml.YamlReader;
import dev.nixoly.nixlib.display.TextAnimation;
import dev.nixoly.nixlib.items.ItemBuilder;
import dev.nixoly.nixlib.items.ItemMatcher;
import dev.nixoly.nixlib.math.Expression;
import dev.nixoly.nixlib.serializers.LocationSerializer;
import dev.nixoly.nixlib.world.PlacedBlocks;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;
import org.openjdk.jmh.annotations.Benchmark;
import org.openjdk.jmh.annotations.BenchmarkMode;
import org.openjdk.jmh.annotations.Mode;
import org.openjdk.jmh.annotations.OutputTimeUnit;
import org.openjdk.jmh.annotations.Scope;
import org.openjdk.jmh.annotations.Setup;
import org.openjdk.jmh.annotations.State;
import org.openjdk.jmh.annotations.TearDown;

import java.time.Duration;
import java.util.Map;
import java.util.concurrent.TimeUnit;

@State(Scope.Benchmark)
@BenchmarkMode(Mode.AverageTime)
@OutputTimeUnit(TimeUnit.NANOSECONDS)
public class LogicBenchmark {

    private Expression expression;
    private final Map<String, Double> values = Map.of("%level%", 42D, "%kills%", 17D);
    private ItemMatcher matcher;
    private ItemStack matchingSword;
    private ItemStack otherItem;
    private TextAnimation animation;
    private ExpiringCache<String, String> cache;
    private Profiler.Section section;
    private PlacedBlocks placed;
    private Block placedBlock;
    private Block naturalBlock;
    private long tick;
    private Inventory backpack;
    private ConfigView settings;
    private Location home;
    private String savedHome;

    @Setup
    public void setUp() {
        ServerMock server = MockBukkit.mock();
        NixLib.bootstrap(MockBukkit.createMockPlugin("bench"));
        expression = Expression.compile("%level% * 1.5 + max(%kills%, 10) >= 70 && %level% % 2 == 0");
        matcher = ItemMatcher.builder().config(Map.of("material", "*_SWORD", "name-contains", "Excalibur")).build();
        matchingSword = ItemBuilder.of(Material.DIAMOND_SWORD).name("&6The Excalibur").build();
        otherItem = new ItemStack(Material.DIRT, 64);
        animation = TextAnimation.gradientScroll("&lWELCOME TO THE SERVER", NamedTextColor.GOLD, NamedTextColor.RED, 2);
        cache = ExpiringCache.builder().expireAfterAccess(Duration.ofMinutes(5)).maxSize(1024).build();
        for (int i = 0; i < 1000; i++) {
            cache.put("key-" + i, "value-" + i);
        }
        section = Profiler.create().section("tick");
        World world = server.addSimpleWorld("world");
        placed = PlacedBlocks.track(NixLib.get().plugin());
        for (int i = 0; i < 64; i++) {
            Block block = world.getBlockAt(i % 16, 64 + i / 16, 3);
            block.setType(Material.STONE);
            placed.mark(block);
        }
        placedBlock = world.getBlockAt(7, 65, 3);
        naturalBlock = world.getBlockAt(7, 70, 3);
        backpack = server.createInventory(null, 36);
        for (int slot = 0; slot < 36; slot++) {
            backpack.setItem(slot, slot % 4 == 0 ? matchingSword : slot % 4 == 1 ? new ItemStack(Material.IRON_SWORD) : otherItem);
        }
        settings = new ConfigView(YamlReader.read("shop:\n  limits:\n    daily: 64\n    price: 12.5\n    enabled: true\n"));
        home = new Location(world, 120.53127, 64.0, -88.25, 90.5F, -12.25F);
        savedHome = LocationSerializer.toString(home);
    }

    @TearDown
    public void tearDown() {
        NixLib.shutdown();
        MockBukkit.unmock();
    }

    @Benchmark
    public double expressionWithVariables() {
        return expression.evaluate(values);
    }

    @Benchmark
    public boolean itemMatcherHit() {
        return matcher.test(matchingSword);
    }

    @Benchmark
    public boolean itemMatcherMiss() {
        return matcher.test(otherItem);
    }

    @Benchmark
    public Component textAnimationFrame() {
        return animation.frame(tick++);
    }

    @Benchmark
    public String expiringCacheHit() {
        return cache.get("key-" + (tick++ & 511));
    }

    @Benchmark
    public void profilerRecord() {
        section.record(1234L);
    }

    @Benchmark
    public boolean placedBlockHit() {
        return placed.isPlaced(placedBlock);
    }

    @Benchmark
    public boolean placedBlockMiss() {
        return placed.isPlaced(naturalBlock);
    }

    @Benchmark
    public boolean matcherChecksInventory() {
        return matcher.has(backpack, 3);
    }

    @Benchmark
    public double configReads() {
        return settings.getInt("shop.limits.daily", 1) + settings.getDouble("shop.limits.price", 0D)
                + (settings.getBoolean("shop.limits.enabled", false) ? 1 : 0);
    }

    @Benchmark
    public String locationToText() {
        return LocationSerializer.toString(home);
    }

    @Benchmark
    public Object locationFromText() {
        return LocationSerializer.fromString(savedHome);
    }
}
