package dev.nixoly.nixlib.items;

import be.seeseemelk.mockbukkit.MockBukkit;
import be.seeseemelk.mockbukkit.ServerMock;
import be.seeseemelk.mockbukkit.entity.PlayerMock;
import dev.nixoly.nixlib.NixLib;
import org.bukkit.Material;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.entity.Entity;
import org.bukkit.entity.EntityType;
import org.bukkit.entity.Item;
import org.bukkit.event.block.Action;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.player.PlayerDropItemEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class CustomItemsTest {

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
    void stampsIdOnCreate() {
        CustomItem wand = CustomItems.register(CustomItem.builder("wand")
                .item(() -> ItemBuilder.of(Material.BLAZE_ROD).name("&dWand").build())
                .build());

        ItemStack stack = wand.create(3);

        assertThat(stack.getAmount()).isEqualTo(3);
        assertThat(CustomItems.of(stack)).isSameAs(wand);
        assertThat(wand.matches(stack)).isTrue();
        assertThat(CustomItems.of(ItemBuilder.of(Material.BLAZE_ROD).name("&dWand").build())).isNull();
        assertThat(CustomItems.of(null)).isNull();
        assertThat(CustomItems.get("wand")).isSameAs(wand);
    }

    @Test
    void rightClickRunsHandler() {
        AtomicInteger right = new AtomicInteger();
        AtomicInteger left = new AtomicInteger();
        CustomItem wand = CustomItems.register(CustomItem.builder("wand")
                .item(() -> new ItemStack(Material.BLAZE_ROD))
                .onRightClick(ctx -> {
                    right.incrementAndGet();
                    ctx.cancel();
                })
                .onLeftClick(ctx -> left.incrementAndGet())
                .build());
        ItemStack stack = wand.create();
        player.getInventory().setItemInMainHand(stack);
        player.getInventory().setItemInOffHand(wand.create());

        PlayerInteractEvent main = interact(Action.RIGHT_CLICK_AIR, stack, EquipmentSlot.HAND);
        interact(Action.RIGHT_CLICK_AIR, player.getInventory().getItemInOffHand(), EquipmentSlot.OFF_HAND);
        interact(Action.LEFT_CLICK_AIR, stack, EquipmentSlot.HAND);
        interact(Action.RIGHT_CLICK_AIR, new ItemStack(Material.STICK), EquipmentSlot.HAND);

        assertThat(right).hasValue(1);
        assertThat(left).hasValue(1);
        assertThat(main.useItemInHand()).isEqualTo(org.bukkit.event.Event.Result.DENY);
    }

    @Test
    void cooldownBlocksSecondUse() {
        AtomicInteger used = new AtomicInteger();
        List<Long> blocked = new ArrayList<>();
        CustomItem wand = CustomItems.register(CustomItem.builder("wand")
                .item(() -> new ItemStack(Material.BLAZE_ROD))
                .onRightClick(ctx -> used.incrementAndGet())
                .cooldown(Duration.ofSeconds(5), ctx -> blocked.add(ctx.customItem().cooldownRemainingMillis(ctx.player())))
                .build());
        ItemStack stack = wand.create();

        interact(Action.RIGHT_CLICK_AIR, stack, EquipmentSlot.HAND);
        interact(Action.RIGHT_CLICK_BLOCK, stack, EquipmentSlot.HAND);
        wand.resetCooldown(player);
        interact(Action.RIGHT_CLICK_AIR, stack, EquipmentSlot.HAND);

        assertThat(used).hasValue(2);
        assertThat(blocked).hasSize(1);
        assertThat(blocked.get(0)).isPositive();
    }

    @Test
    void undroppableCancelsDrop() {
        CustomItem soulbound = CustomItems.register(CustomItem.builder("soulbound")
                .item(() -> new ItemStack(Material.DIAMOND_SWORD))
                .undroppable()
                .build());
        Item dropped = player.getWorld().dropItem(player.getLocation(), soulbound.create());
        Item plain = player.getWorld().dropItem(player.getLocation(), new ItemStack(Material.DIAMOND_SWORD));

        PlayerDropItemEvent event = new PlayerDropItemEvent(player, dropped);
        PlayerDropItemEvent other = new PlayerDropItemEvent(player, plain);
        server.getPluginManager().callEvent(event);
        server.getPluginManager().callEvent(other);

        assertThat(event.isCancelled()).isTrue();
        assertThat(other.isCancelled()).isFalse();
    }

    @SuppressWarnings({"deprecation", "removal"})
    @Test
    void attackAndBreakSeeTheirTargets() {
        List<Entity> hit = new ArrayList<>();
        List<Block> broken = new ArrayList<>();
        CustomItem pick = CustomItems.register(CustomItem.builder("pick")
                .item(() -> new ItemStack(Material.DIAMOND_PICKAXE))
                .onAttack(ctx -> hit.add(ctx.target()))
                .onBreakBlock(ctx -> broken.add(ctx.block()))
                .build());
        player.getInventory().setItemInMainHand(pick.create());
        Entity zombie = player.getWorld().spawnEntity(player.getLocation(), EntityType.ZOMBIE);
        Block block = player.getWorld().getBlockAt(0, 10, 0);

        server.getPluginManager().callEvent(
                new EntityDamageByEntityEvent(player, zombie, EntityDamageEvent.DamageCause.ENTITY_ATTACK, 2.0));
        server.getPluginManager().callEvent(new BlockBreakEvent(block, player));

        assertThat(hit).containsExactly(zombie);
        assertThat(broken).containsExactly(block);
    }

    @SuppressWarnings({"deprecation", "removal"})
    @Test
    void thornsIsNotAnAttackWithTheItem() {
        List<Entity> hit = new ArrayList<>();
        CustomItem sword = CustomItems.register(CustomItem.builder("sword")
                .item(() -> new ItemStack(Material.DIAMOND_SWORD))
                .onAttack(ctx -> hit.add(ctx.target()))
                .build());
        player.getInventory().setItemInMainHand(sword.create());
        Entity zombie = player.getWorld().spawnEntity(player.getLocation(), EntityType.ZOMBIE);

        server.getPluginManager().callEvent(
                new EntityDamageByEntityEvent(player, zombie, EntityDamageEvent.DamageCause.THORNS, 2.0));

        assertThat(hit).isEmpty();
    }

    @Test
    void giveAndDuplicateIds() {
        CustomItems.register(CustomItem.builder("coin").item(() -> new ItemStack(Material.GOLD_NUGGET)).build());

        assertThat(CustomItems.give(player, "coin", 5)).isZero();
        assertThat(CustomItems.of(player.getInventory().getItem(0))).isNotNull();
        assertThat(player.getInventory().getItem(0).getAmount()).isEqualTo(5);
        assertThatThrownBy(() -> CustomItems.register(
                CustomItem.builder("coin").item(() -> new ItemStack(Material.GOLD_INGOT)).build()))
                .isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> CustomItem.builder("Bad Id")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> CustomItems.give(player, "nope", 1)).isInstanceOf(IllegalArgumentException.class);
    }

    private PlayerInteractEvent interact(Action action, ItemStack item, EquipmentSlot hand) {
        Block clicked = action == Action.RIGHT_CLICK_BLOCK ? player.getWorld().getBlockAt(0, 10, 0) : null;
        PlayerInteractEvent event = new PlayerInteractEvent(player, action, item, clicked, BlockFace.UP, hand);
        server.getPluginManager().callEvent(event);
        return event;
    }
}
