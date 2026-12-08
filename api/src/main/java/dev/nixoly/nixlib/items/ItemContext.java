package dev.nixoly.nixlib.items;

import org.bukkit.block.Block;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.event.Cancellable;
import org.bukkit.event.Event;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

public record ItemContext(@NotNull CustomItem customItem, @NotNull Player player, @NotNull ItemStack item,
                          @Nullable EquipmentSlot hand, @Nullable Entity target, @Nullable Block block,
                          @NotNull Event event) {

    public void cancel() {
        if (event instanceof Cancellable cancellable) {
            cancellable.setCancelled(true);
        }
    }
}
