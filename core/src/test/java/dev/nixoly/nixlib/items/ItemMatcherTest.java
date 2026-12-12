package dev.nixoly.nixlib.items;

import be.seeseemelk.mockbukkit.MockBukkit;
import be.seeseemelk.mockbukkit.ServerMock;
import be.seeseemelk.mockbukkit.entity.PlayerMock;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.enchantments.Enchantment;
import org.bukkit.inventory.ItemStack;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class ItemMatcherTest {

    private ServerMock server;

    @BeforeEach
    void setUp() {
        server = MockBukkit.mock();
    }

    @AfterEach
    void tearDown() {
        MockBukkit.unmock();
    }

    @Test
    void wildcardMaterialAndNameRules() {
        ItemMatcher swords = ItemMatcher.builder()
                .config(Map.of("material", "*_SWORD", "name-contains", "&6Excalibur", "enchants", List.of("sharpness:3")))
                .build();
        Enchantment sharpness = Enchantment.getByKey(NamespacedKey.minecraft("sharpness"));
        ItemStack good = ItemBuilder.of(Material.DIAMOND_SWORD).name("&6The Excalibur").unsafeEnchant(sharpness, 4).build();
        ItemStack weak = ItemBuilder.of(Material.IRON_SWORD).name("Excalibur").unsafeEnchant(sharpness, 1).build();
        ItemStack axe = ItemBuilder.of(Material.DIAMOND_AXE).name("Excalibur").unsafeEnchant(sharpness, 5).build();

        assertThat(swords.test(good)).isTrue();
        assertThat(swords.test(weak)).isFalse();
        assertThat(swords.test(axe)).isFalse();
        assertThat(swords.test(null)).isFalse();
    }

    @Test
    void takeRemovesAcrossStacksOnlyWhenEnoughExist() {
        PlayerMock player = server.addPlayer();
        player.getInventory().addItem(new ItemStack(Material.GOLD_INGOT, 64), new ItemStack(Material.GOLD_INGOT, 10),
                ItemBuilder.of(Material.GOLD_INGOT, 5).name("Fake gold").build());
        ItemMatcher plainGold = ItemMatcher.builder().material(Material.GOLD_INGOT).loreContains("never").build();
        ItemMatcher gold = ItemMatcher.builder().material(Material.GOLD_INGOT).build();

        assertThat(plainGold.count(player.getInventory())).isZero();
        assertThat(gold.count(player.getInventory())).isEqualTo(79);
        assertThat(gold.take(player.getInventory(), 100)).isFalse();
        assertThat(gold.count(player.getInventory())).isEqualTo(79);
        assertThat(gold.take(player.getInventory(), 70)).isTrue();
        assertThat(gold.count(player.getInventory())).isEqualTo(9);
    }
}
