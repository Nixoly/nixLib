package dev.nixoly.nixlib.items;

import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.entity.Player;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;

import java.util.Collection;
import java.util.Map;
import java.util.Objects;

public final class InventoryUtils {

    private InventoryUtils() {
    }

    public static boolean isEmpty(ItemStack item) {
        return item == null || item.getType().isAir() || item.getAmount() <= 0;
    }

    public static int giveOrDrop(Player player, Collection<ItemStack> items) {
        return addOrDrop(player.getInventory(), items, player.getLocation());
    }

    public static int addOrDrop(Inventory inventory, Collection<ItemStack> items, Location dropAt) {
        Objects.requireNonNull(dropAt, "dropAt");
        World world = Objects.requireNonNull(dropAt.getWorld(), "dropAt world");
        int dropped = 0;
        for (ItemStack item : items) {
            if (isEmpty(item)) {
                continue;
            }
            Map<Integer, ItemStack> left = inventory.addItem(item.clone());
            for (ItemStack rest : left.values()) {
                int max = rest.getMaxStackSize();
                for (int amount = rest.getAmount(); amount > 0; amount -= max) {
                    ItemStack part = rest.clone();
                    part.setAmount(Math.min(amount, max));
                    world.dropItem(dropAt, part);
                    dropped++;
                }
            }
        }
        return dropped;
    }
}
