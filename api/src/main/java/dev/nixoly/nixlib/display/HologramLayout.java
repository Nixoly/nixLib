package dev.nixoly.nixlib.display;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.JoinConfiguration;
import org.bukkit.inventory.ItemStack;

import java.util.ArrayList;
import java.util.List;

final class HologramLayout {

    private static final double TEXT_HEIGHT = 0.25;
    private static final double ITEM_HEIGHT = 0.5;

    private HologramLayout() {
    }

    sealed interface Part {

        double offset();
    }

    record TextPart(Component text, double offset) implements Part {
    }

    record ItemPart(ItemStack item, double offset) implements Part {
    }

    static double height(List<HologramLine> lines, double scale) {
        double height = 0;
        for (HologramLine line : lines) {
            height += line instanceof HologramLine.Text ? TEXT_HEIGHT : ITEM_HEIGHT;
        }
        return height * scale;
    }

    static List<Part> layout(List<HologramLine> lines, double scale) {
        List<Part> parts = new ArrayList<>();
        List<Component> block = new ArrayList<>();
        double y = height(lines, scale);
        for (HologramLine line : lines) {
            if (line instanceof HologramLine.Text text) {
                block.add(text.text());
                y -= TEXT_HEIGHT * scale;
            } else if (line instanceof HologramLine.Item item) {
                closeBlock(parts, block, y);
                y -= ITEM_HEIGHT * scale;
                parts.add(new ItemPart(item.item(), y + ITEM_HEIGHT * scale / 2));
            }
        }
        closeBlock(parts, block, y);
        return parts;
    }

    private static void closeBlock(List<Part> parts, List<Component> block, double y) {
        if (!block.isEmpty()) {
            parts.add(new TextPart(Component.join(JoinConfiguration.newlines(), block), y));
            block.clear();
        }
    }
}
