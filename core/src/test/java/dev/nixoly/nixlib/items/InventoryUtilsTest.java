package dev.nixoly.nixlib.items;

import be.seeseemelk.mockbukkit.MockBukkit;
import be.seeseemelk.mockbukkit.WorldMock;
import be.seeseemelk.mockbukkit.inventory.ChestInventoryMock;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.entity.Item;
import org.bukkit.inventory.ItemStack;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class InventoryUtilsTest {

    private WorldMock world;
    private Location location;

    @BeforeEach
    void setUp() {
        world = MockBukkit.mock().addSimpleWorld("world");
        location = new Location(world, 0, 64, 0);
    }

    @AfterEach
    void tearDown() {
        MockBukkit.unmock();
    }

    @Test
    void aListCanBeGivenAgainAndAgain() {
        List<ItemStack> kit = List.of(new ItemStack(Material.DIAMOND, 50), new ItemStack(Material.STONE, 200));

        for (int i = 0; i < 2; i++) {
            ServerInventory inventory = new ServerInventory();
            inventory.setItem(0, new ItemStack(Material.DIAMOND, 30));
            assertThat(InventoryUtils.addOrDrop(inventory, kit, location)).isZero();
            assertThat(amount(inventory, Material.DIAMOND)).isEqualTo(80);
            assertThat(amount(inventory, Material.STONE)).isEqualTo(200);
        }

        assertThat(kit).extracting(ItemStack::getAmount).containsExactly(50, 200);
    }

    @Test
    void whatDoesNotFitIsDroppedInNormalStacks() {
        List<ItemStack> items = List.of(new ItemStack(Material.DIAMOND, 200), new ItemStack(Material.ENDER_PEARL, 20));

        assertThat(InventoryUtils.addOrDrop(full(), items, location)).isEqualTo(6);

        assertThat(dropped()).containsExactlyInAnyOrder(
                new ItemStack(Material.DIAMOND, 64), new ItemStack(Material.DIAMOND, 64),
                new ItemStack(Material.DIAMOND, 64), new ItemStack(Material.DIAMOND, 8),
                new ItemStack(Material.ENDER_PEARL, 16), new ItemStack(Material.ENDER_PEARL, 4));
        assertThat(items).extracting(ItemStack::getAmount).containsExactly(200, 20);
    }

    @Test
    void dropsFollowTheMaximumStackSizeOfTheItem() {
        ItemStack custom = new ItemStack(Material.DIAMOND_SWORD, 25) {
            @Override
            public int getMaxStackSize() {
                return 10;
            }
        };

        assertThat(InventoryUtils.addOrDrop(full(), List.of(custom), location)).isEqualTo(3);

        assertThat(dropped()).extracting(ItemStack::getAmount).containsExactlyInAnyOrder(10, 10, 5);
    }

    private List<ItemStack> dropped() {
        return world.getEntitiesByClass(Item.class).stream().map(Item::getItemStack).toList();
    }

    private static ServerInventory full() {
        ServerInventory inventory = new ServerInventory();
        for (int slot = 0; slot < inventory.getSize(); slot++) {
            inventory.setItem(slot, new ItemStack(Material.DIRT, 64));
        }
        return inventory;
    }

    private static int amount(ServerInventory inventory, Material material) {
        int amount = 0;
        for (ItemStack item : inventory.getContents()) {
            if (item != null && item.getType() == material) {
                amount += item.getAmount();
            }
        }
        return amount;
    }

    private static final class ServerInventory extends ChestInventoryMock {

        private ServerInventory() {
            super(null, 9);
        }

        @Override
        public HashMap<Integer, ItemStack> addItem(ItemStack... items) {
            HashMap<Integer, ItemStack> left = new HashMap<>();
            for (int i = 0; i < items.length; i++) {
                if (!store(items[i])) {
                    left.put(i, items[i]);
                }
            }
            return left;
        }

        private boolean store(ItemStack item) {
            for (int slot = 0; slot < getSize(); slot++) {
                ItemStack present = getItem(slot);
                if (present != null && !present.isSimilar(item)) {
                    continue;
                }
                int amount = present == null ? 0 : present.getAmount();
                int added = Math.min(item.getAmount(), item.getMaxStackSize() - amount);
                ItemStack stored = item.clone();
                stored.setAmount(amount + added);
                setItem(slot, stored);
                if (added == item.getAmount()) {
                    return true;
                }
                item.setAmount(item.getAmount() - added);
            }
            return false;
        }
    }
}
