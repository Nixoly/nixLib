package dev.nixoly.nixlib.items;

import be.seeseemelk.mockbukkit.MockBukkit;
import dev.nixoly.nixlib.NixLib;
import dev.nixoly.nixlib.utils.Warnings;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.inventory.meta.Damageable;
import org.bukkit.inventory.meta.PotionMeta;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.potion.PotionEffectType;
import org.bukkit.inventory.ItemFlag;
import org.bukkit.inventory.ItemStack;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.function.UnaryOperator;

import static org.assertj.core.api.Assertions.assertThat;

class ConfigItemTest {

    @BeforeEach
    void setUp() {
        MockBukkit.mock();
    }

    @AfterEach
    void tearDown() {
        MockBukkit.unmock();
    }

    @Test
    void hideTooltipKeyIsHandledGracefully() {
        ItemStack item = ConfigItem.build(Map.of(
                "material", "BLACK_STAINED_GLASS_PANE",
                "name", " ",
                "hide-tooltip", true,
                "item-flags", List.of("HIDE_ATTRIBUTES")
        ));

        assertThat(item.getType()).isEqualTo(Material.BLACK_STAINED_GLASS_PANE);
        assertThat(item.getItemMeta().getItemFlags()).contains(ItemFlag.HIDE_ATTRIBUTES);
    }

    @Test
    void aliasKeysAreAccepted() {
        ItemStack item = ConfigItem.build(Map.of(
                "material", "PAPER",
                "hidetooltip", "true",
                "itemflags", List.of("HIDE_ATTRIBUTES")
        ));

        assertThat(item.getType()).isEqualTo(Material.PAPER);
        assertThat(item.getItemMeta().getItemFlags()).contains(ItemFlag.HIDE_ATTRIBUTES);
    }

    @Test
    void reopenedSectionGetsItsOwnStack() {
        Map<String, Object> section = Map.of("material", "ENDER_PEARL", "name", "Teleport", "lore", List.of("to %player%"));
        UnaryOperator<String> text = line -> line.replace("%player%", "Nixoly");

        ItemStack first = ConfigItem.build(section, text);
        first.setAmount(5);
        ItemStack second = ConfigItem.build(section, text);

        assertThat(second).isNotSameAs(first);
        assertThat(second.getAmount()).isEqualTo(1);
        assertThat(plain(second.getItemMeta().lore().get(0))).isEqualTo("to Nixoly");
    }

    @Test
    void changedPlaceholderRendersAgain() {
        Map<String, Object> section = Map.of("material", "PAPER", "name", "Ping %ping%");

        ItemStack low = ConfigItem.build(section, line -> line.replace("%ping%", "20"));
        ItemStack high = ConfigItem.build(section, line -> line.replace("%ping%", "180"));

        assertThat(plain(low.getItemMeta().displayName())).isEqualTo("Ping 20");
        assertThat(plain(high.getItemMeta().displayName())).isEqualTo("Ping 180");
    }

    private static String plain(Component component) {
        return PlainTextComponentSerializer.plainText().serialize(component);
    }

    @Test
    void unknownMaterialFallsBackToStone() {
        ItemStack item = ConfigItem.build(Map.of("material", "NOT_A_THING"));

        assertThat(item.getType()).isEqualTo(Material.STONE);
    }

    @Test
    void oneWrongValueKeepsTheRestOfTheItem() {
        ItemStack helmet = ConfigItem.build(Map.of("material", "LEATHER_HELMET", "name", "Hat", "color", "#-12345", "damage", -5));
        ItemStack potion = ConfigItem.build(Map.of("material", "POTION", "name", "Brew",
                "potion-effects", List.of("fire resistance:1:30", ":", "speed:1:30")));

        assertThat(plain(helmet.getItemMeta().displayName())).isEqualTo("Hat");
        assertThat(((Damageable) helmet.getItemMeta()).getDamage()).isZero();
        assertThat(plain(potion.getItemMeta().displayName())).isEqualTo("Brew");
        assertThat(((PotionMeta) potion.getItemMeta()).getCustomEffects()).hasSize(1);
    }

    @Test
    void longEffectsDoNotOverflow() {
        ItemStack item = ConfigItem.build(Map.of("material", "POTION", "potion-effects", List.of("speed:1:999999999")));

        assertThat(((PotionMeta) item.getItemMeta()).getCustomEffects().get(0).getDuration()).isEqualTo(Integer.MAX_VALUE);
    }

    @Test
    void modelDataCanBeAFloatList() {
        ItemStack item = ConfigItem.build(Map.of("material", "PAPER", "custom-model-data", Map.of("floats", List.of(1001.0))));

        assertThat(item.getItemMeta().getCustomModelData()).isEqualTo(1001);
    }

    @Test
    void unreadableColorIsReported() {
        ConfigItem.build(Map.of("material", "LEATHER_BOOTS", "color", "dark red"));

        assertThat(Warnings.once("config-item:color:dark red", "")).isFalse();
    }

    @Test
    void customItemKeyStartsFromTheRegisteredItem() {
        NixLib.bootstrap(MockBukkit.createMockPlugin("nixlib"));
        CustomItems.register(CustomItem.builder("ruby").item(() -> new ItemStack(Material.RED_DYE)).build());
        try {
            ItemStack item = ConfigItem.build(Map.of("custom-item", "ruby", "name", "&cRuby"));

            assertThat(CustomItems.of(item)).isNotNull();
            assertThat(item.getType()).isEqualTo(Material.RED_DYE);
        } finally {
            CustomItems.unregisterAll();
            NixLib.shutdown();
        }
    }

    @Test
    void pdcAndPotionEffectsAreWritten() {
        ItemStack item = ConfigItem.build(Map.of(
                "material", "POTION",
                "potion-effects", List.of("speed:2:30"),
                "pdc", Map.of("shop:price", 25, "shop:tag", "vip")));

        PotionMeta meta = (PotionMeta) item.getItemMeta();
        assertThat(meta.getCustomEffects()).singleElement().satisfies(effect -> {
            assertThat(effect.getType()).isEqualTo(PotionEffectType.SPEED);
            assertThat(effect.getAmplifier()).isEqualTo(1);
            assertThat(effect.getDuration()).isEqualTo(600);
        });
        assertThat(meta.getPersistentDataContainer().get(NamespacedKey.fromString("shop:price"), PersistentDataType.INTEGER)).isEqualTo(25);
        assertThat(meta.getPersistentDataContainer().get(NamespacedKey.fromString("shop:tag"), PersistentDataType.STRING)).isEqualTo("vip");
    }
}
