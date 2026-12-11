package dev.nixoly.nixlib.gui;

import be.seeseemelk.mockbukkit.ServerMock;
import be.seeseemelk.mockbukkit.inventory.ChestInventoryMock;
import be.seeseemelk.mockbukkit.inventory.InventoryMock;
import net.kyori.adventure.text.Component;
import org.bukkit.event.inventory.InventoryType;
import org.bukkit.inventory.InventoryHolder;

public final class PaperInventoryServerMock extends ServerMock {

    @Override
    public InventoryMock createInventory(InventoryHolder owner, int size, String title) {
        return chest(owner, size);
    }

    @Override
    public InventoryMock createInventory(InventoryHolder owner, int size, Component title) {
        return chest(owner, size);
    }

    @Override
    public InventoryMock createInventory(InventoryHolder owner, InventoryType type, Component title) {
        if (type == InventoryType.HOPPER) {
            return new InventoryMock(owner, InventoryType.HOPPER) {
                @Override
                public InventoryHolder getHolder(boolean useSnapshot) {
                    return getHolder();
                }

                @Override
                public org.bukkit.inventory.Inventory getSnapshot() {
                    return this;
                }
            };
        }
        return super.createInventory(owner, type, title);
    }

    private static InventoryMock chest(InventoryHolder owner, int size) {
        return new ChestInventoryMock(owner, size) {
            @Override
            public InventoryHolder getHolder(boolean useSnapshot) {
                return getHolder();
            }
        };
    }
}
