package dev.nixoly.nixlib.bench;

import be.seeseemelk.mockbukkit.MockBukkit;
import dev.nixoly.nixlib.NixLib;
import dev.nixoly.nixlib.data.PdcKey;
import dev.nixoly.nixlib.items.ConfigItem;
import dev.nixoly.nixlib.items.CustomItem;
import dev.nixoly.nixlib.items.CustomItems;
import dev.nixoly.nixlib.items.ItemBuilder;
import org.bukkit.Material;
import org.bukkit.inventory.ItemStack;
import org.openjdk.jmh.annotations.Benchmark;
import org.openjdk.jmh.annotations.BenchmarkMode;
import org.openjdk.jmh.annotations.Mode;
import org.openjdk.jmh.annotations.OutputTimeUnit;
import org.openjdk.jmh.annotations.Scope;
import org.openjdk.jmh.annotations.Setup;
import org.openjdk.jmh.annotations.State;
import org.openjdk.jmh.annotations.TearDown;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;

@State(Scope.Benchmark)
@BenchmarkMode(Mode.AverageTime)
@OutputTimeUnit(TimeUnit.NANOSECONDS)
public class ItemBenchmark {

    private ItemStack customStack;
    private ItemStack plainNamedStack;
    private ItemStack bareStack;
    private PdcKey<Integer> levelKey;
    private Map<String, Object> menuItem;

    @Setup
    public void setUp() {
        MockBukkit.mock();
        NixLib.bootstrap(MockBukkit.createMockPlugin("bench"));
        CustomItem wand = CustomItems.register(CustomItem.builder("wand")
                .item(() -> ItemBuilder.of(Material.BLAZE_ROD).name("&dWand").lore("&7Right click").build())
                .onRightClick(ctx -> {
                })
                .build());
        customStack = wand.create();
        plainNamedStack = ItemBuilder.of(Material.DIAMOND_SWORD).name("&bSword").build();
        bareStack = new ItemStack(Material.STONE, 32);
        levelKey = PdcKey.integer(NixLib.get().plugin(), "level");
        levelKey.set(customStack, 7);
        menuItem = new LinkedHashMap<>();
        menuItem.put("material", "DIAMOND");
        menuItem.put("name", "&b%player% &7- &fShop");
        menuItem.put("lore", List.of("&7Balance: &e%balance%", "", "&aClick to open"));
        menuItem.put("glow", true);
    }

    @TearDown
    public void tearDown() {
        CustomItems.unregisterAll();
        NixLib.shutdown();
        MockBukkit.unmock();
    }

    @Benchmark
    public CustomItem customItemLookupHit() {
        return CustomItems.of(customStack);
    }

    @Benchmark
    public CustomItem customItemLookupNamedMiss() {
        return CustomItems.of(plainNamedStack);
    }

    @Benchmark
    public CustomItem customItemLookupBareMiss() {
        return CustomItems.of(bareStack);
    }

    @Benchmark
    public Integer pdcReadFromItem() {
        return levelKey.get(customStack);
    }

    @Benchmark
    public ItemStack configItemRepeatedRender() {
        return ConfigItem.build(menuItem, text -> text.replace("%player%", "Steve").replace("%balance%", "1,250"));
    }

    @Benchmark
    public ItemStack itemBuilderChain() {
        return ItemBuilder.of(Material.DIAMOND_SWORD)
                .name("&bExcalibur")
                .lore("&7Forged by the gods", "&7Right click to use")
                .unbreakable()
                .hideAllFlags()
                .customModelData(12)
                .pdc(levelKey, 7)
                .build();
    }
}
