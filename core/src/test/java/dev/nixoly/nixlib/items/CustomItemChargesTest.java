package dev.nixoly.nixlib.items;

import be.seeseemelk.mockbukkit.MockBukkit;
import be.seeseemelk.mockbukkit.ServerMock;
import be.seeseemelk.mockbukkit.entity.PlayerMock;
import dev.nixoly.nixlib.NixLib;
import dev.nixoly.nixlib.utils.ColorUtils;
import net.kyori.adventure.text.Component;
import org.bukkit.Material;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.event.block.Action;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;

class CustomItemChargesTest {

    private ServerMock server;
    private PlayerMock player;

    @BeforeEach
    void setUp() {
        server = MockBukkit.mock();
        NixLib.bootstrap(MockBukkit.createMockPlugin("nixlib"));
        player = server.addPlayer();
    }

    @AfterEach
    void tearDown() {
        CustomItems.unregisterAll();
        NixLib.shutdown();
        MockBukkit.unmock();
    }

    @Test
    void chargesRunOutAndRemoveTheItem() {
        AtomicInteger casts = new AtomicInteger();
        AtomicInteger depleted = new AtomicInteger();
        CustomItem wand = CustomItems.register(CustomItem.builder("wand")
                .item(() -> ItemBuilder.of(Material.BLAZE_ROD).lore("&7A small wand").build())
                .onRightClick(ctx -> casts.incrementAndGet())
                .charges(3, "&7Charges: &f{charges}/{max}", ctx -> depleted.incrementAndGet())
                .build());
        ItemStack stack = wand.create();
        assertThat(lore(stack)).containsExactly("A small wand", "Charges: 3/3");
        player.getInventory().setItemInMainHand(stack);

        click();
        ItemStack held = player.getInventory().getItemInMainHand();
        assertThat(wand.charges(held)).isEqualTo(2);
        assertThat(lore(held)).containsExactly("A small wand", "Charges: 2/3");

        click();
        click();
        click();

        assertThat(casts).hasValue(3);
        assertThat(depleted).hasValue(1);
        assertThat(player.getInventory().getItemInMainHand().getType()).isEqualTo(Material.AIR);
    }

    @Test
    void stackedItemsRefillWhenOneRunsOut() {
        CustomItem charm = CustomItems.register(CustomItem.builder("charm")
                .item(() -> new ItemStack(Material.EMERALD))
                .onRightClick(ctx -> { })
                .charges(1, null, null)
                .build());
        player.getInventory().setItemInMainHand(charm.create(2));

        click();

        ItemStack held = player.getInventory().getItemInMainHand();
        assertThat(held.getAmount()).isEqualTo(1);
        assertThat(charm.charges(held)).isEqualTo(1);
    }

    @Test
    void usedItemsDoNotStackToWinChargesBack() {
        CustomItem wand = wand(2, null);
        player.getInventory().setItemInMainHand(wand.create());
        click();
        ItemStack first = player.getInventory().getItemInMainHand();
        player.getInventory().setItemInMainHand(wand.create());
        click();
        ItemStack second = player.getInventory().getItemInMainHand();

        assertThat(wand.charges(first)).isEqualTo(1);
        assertThat(wand.charges(second)).isEqualTo(1);
        assertThat(first.isSimilar(second)).isFalse();

        wand.setCharges(first, 2);
        assertThat(first.isSimilar(wand.create())).isTrue();
    }

    @Test
    void chargesLineIsFoundAmongOtherLore() {
        CustomItem wand = wand(3, "&7Charges: &f{charges}/{max}");
        ItemStack stack = wand.create();
        ItemMeta meta = stack.getItemMeta();
        List<Component> lore = new ArrayList<>(meta.lore());
        lore.add(Component.text("Soulbound"));
        meta.lore(lore);
        stack.setItemMeta(meta);
        player.getInventory().setItemInMainHand(stack);

        click();

        assertThat(lore(player.getInventory().getItemInMainHand())).containsExactly("Charges: 2/3", "Soulbound");
    }

    @Test
    void reloredItemsKeepTheirOwnLines() {
        CustomItem wand = wand(3, "&7Charges: &f{charges}/{max}");
        ItemStack stack = wand.create();
        ItemMeta meta = stack.getItemMeta();
        meta.lore(List.of(Component.text("Forged by Steve")));
        stack.setItemMeta(meta);
        player.getInventory().setItemInMainHand(stack);

        click();
        click();

        assertThat(lore(player.getInventory().getItemInMainHand())).containsExactly("Forged by Steve", "Charges: 1/3");
    }

    @Test
    void spendingAChargeKeepsTheStackInHand() {
        CustomItem wand = wand(3, null);
        player.getInventory().setItemInMainHand(wand.create(2));
        ItemStack held = player.getInventory().getItemInMainHand();

        click();

        assertThat(player.getInventory().getItemInMainHand()).isSameAs(held);
        assertThat(wand.charges(held)).isEqualTo(2);
    }

    @Test
    void cooldownOverlayUsesVanillaCooldown() {
        CustomItem pearl = CustomItems.register(CustomItem.builder("pearl")
                .item(() -> new ItemStack(Material.ENDER_PEARL))
                .onRightClick(ctx -> { })
                .cooldown(Duration.ofSeconds(2), null)
                .cooldownOverlay()
                .build());
        CooldownPlayer thrower = new CooldownPlayer(server);
        server.addPlayer(thrower);
        player = thrower;
        player.getInventory().setItemInMainHand(pearl.create());

        click();
        click();

        assertThat(thrower.cooldowns).containsExactly(Material.ENDER_PEARL + "=40");
    }

    @Test
    void flagsBlockPlacingAndKeepItemsOnDeath() {
        CustomItem totem = CustomItems.register(CustomItem.builder("totem")
                .item(() -> new ItemStack(Material.OBSIDIAN))
                .unplaceable()
                .keepOnDeath()
                .build());
        ItemStack stack = totem.create();
        Block block = player.getWorld().getBlockAt(0, 5, 0);
        BlockPlaceEvent place = new BlockPlaceEvent(block, block.getState(), block.getRelative(BlockFace.DOWN), stack,
                player, true, EquipmentSlot.HAND);
        server.getPluginManager().callEvent(place);

        List<ItemStack> drops = new ArrayList<>(List.of(stack, new ItemStack(Material.DIRT)));
        PlayerDeathEvent death = new PlayerDeathEvent(player, drops, 0, "died");
        server.getPluginManager().callEvent(death);

        assertThat(place.isCancelled()).isTrue();
        assertThat(death.getDrops()).extracting(ItemStack::getType).containsExactly(Material.DIRT);
        assertThat(death.getItemsToKeep()).containsExactly(stack);
    }

    private static final class CooldownPlayer extends PlayerMock {
        final List<String> cooldowns = new ArrayList<>();

        CooldownPlayer(ServerMock server) {
            super(server, "Thrower");
        }

        @Override
        public void setCooldown(Material material, int ticks) {
            cooldowns.add(material + "=" + ticks);
        }
    }

    private static CustomItem wand(int charges, String lore) {
        return CustomItems.register(CustomItem.builder("wand")
                .item(() -> new ItemStack(Material.BLAZE_ROD))
                .onRightClick(ctx -> { })
                .charges(charges, lore, null)
                .build());
    }

    private void click() {
        ItemStack hand = player.getInventory().getItemInMainHand();
        server.getPluginManager().callEvent(new PlayerInteractEvent(player, Action.RIGHT_CLICK_AIR, hand, null,
                BlockFace.UP, EquipmentSlot.HAND));
    }

    private static List<String> lore(ItemStack stack) {
        List<String> out = new ArrayList<>();
        stack.getItemMeta().lore().forEach(line -> out.add(ColorUtils.stripColor(line)));
        return out;
    }
}
