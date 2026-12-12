package dev.nixoly.nixlib.gui;

import dev.nixoly.nixlib.items.ItemBuilder;
import dev.nixoly.nixlib.utils.ColorUtils;
import net.kyori.adventure.text.Component;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;

import java.util.Objects;
import java.util.function.Consumer;

public final class ConfirmGui {

    private ConfirmGui() {
    }

    public static Builder builder() {
        return new Builder();
    }

    public static final class Builder {

        private Component title = ColorUtils.translate("&8Are you sure?");
        private int rows = 3;
        private ItemStack question;
        private int questionSlot = 13;
        private ItemStack yes = ItemBuilder.of(Material.LIME_STAINED_GLASS_PANE).name("&aConfirm").build();
        private ItemStack no = ItemBuilder.of(Material.RED_STAINED_GLASS_PANE).name("&cCancel").build();
        private int[] yesSlots = {10, 11, 12};
        private int[] noSlots = {14, 15, 16};
        private ItemStack filler;
        private boolean closeCountsAsNo = true;
        private Consumer<Player> onConfirm;
        private Consumer<Player> onDeny;

        private Builder() {
        }

        public Builder title(String title) {
            this.title = ColorUtils.translate(title);
            return this;
        }

        public Builder title(Component title) {
            this.title = Objects.requireNonNull(title, "title");
            return this;
        }

        public Builder rows(int rows) {
            this.rows = rows;
            return this;
        }

        public Builder question(ItemStack item, int slot) {
            this.question = item;
            this.questionSlot = slot;
            return this;
        }

        public Builder yes(ItemStack item, int... slots) {
            this.yes = Objects.requireNonNull(item, "item");
            this.yesSlots = slots;
            return this;
        }

        public Builder no(ItemStack item, int... slots) {
            this.no = Objects.requireNonNull(item, "item");
            this.noSlots = slots;
            return this;
        }

        public Builder filler(ItemStack item) {
            this.filler = item;
            return this;
        }

        public Builder closeCountsAsNo(boolean enabled) {
            this.closeCountsAsNo = enabled;
            return this;
        }

        public Builder onConfirm(Consumer<Player> handler) {
            this.onConfirm = handler;
            return this;
        }

        public Builder onDeny(Consumer<Player> handler) {
            this.onDeny = handler;
            return this;
        }

        public Gui open(Player player) {
            Gui gui = build();
            gui.open(player);
            return gui;
        }

        public Gui build() {
            Objects.requireNonNull(onConfirm, "onConfirm");
            Gui gui = new Gui(title, rows);
            boolean[] answered = new boolean[1];
            Consumer<ClickContext> confirm = ctx -> {
                if (!answered[0]) {
                    answered[0] = true;
                    ctx.close();
                    onConfirm.accept(ctx.player());
                }
            };
            Consumer<ClickContext> deny = ctx -> {
                if (!answered[0]) {
                    answered[0] = true;
                    ctx.close();
                    if (onDeny != null) {
                        onDeny.accept(ctx.player());
                    }
                }
            };
            for (int slot : yesSlots) {
                gui.setItem(slot, yes, confirm);
            }
            for (int slot : noSlots) {
                gui.setItem(slot, no, deny);
            }
            if (question != null) {
                gui.setItem(questionSlot, question);
            }
            if (filler != null) {
                gui.fill(filler);
            }
            gui.onClose(event -> {
                if (!answered[0] && closeCountsAsNo && event.getPlayer() instanceof Player player) {
                    answered[0] = true;
                    if (onDeny != null) {
                        onDeny.accept(player);
                    }
                }
            });
            return gui;
        }
    }
}
