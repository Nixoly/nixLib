package dev.nixoly.nixlib.display;

import net.kyori.adventure.text.Component;
import org.bukkit.inventory.ItemStack;

import java.util.Objects;

public sealed interface HologramLine {

    static HologramLine text(Component text) {
        return new Text(text);
    }

    static HologramLine item(ItemStack item) {
        return new Item(item.clone());
    }

    record Text(Component text) implements HologramLine {

        public Text {
            Objects.requireNonNull(text, "text");
        }
    }

    record Item(ItemStack item) implements HologramLine {
    }
}
