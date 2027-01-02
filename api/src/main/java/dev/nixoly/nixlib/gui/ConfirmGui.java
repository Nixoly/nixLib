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

    public static boolean answer(Gui gui, Player player, boolean confirmed) {
        return gui instanceof Prompt prompt && prompt.answer(player, confirmed);
    }

    private static final class Prompt extends Gui {

        private final Consumer<Player> onConfirm;
        private final Consumer<Player> onDeny;
        private final boolean closeOnAnswer;
        private boolean answered;

        Prompt(Component title, int rows, Consumer<Player> onConfirm, Consumer<Player> onDeny, boolean closeOnAnswer) {
            super(title, rows);
            this.onConfirm = onConfirm;
            this.onDeny = onDeny;
            this.closeOnAnswer = closeOnAnswer;
        }

        boolean answer(Player player, boolean confirmed) {
            if (answered) {
                return false;
            }
            answered = true;
            if (closeOnAnswer) {
                GuiNavigation.close(player);
            }
            finish(player, confirmed);
            return true;
        }

        void closed(Player player) {
            if (!answered) {
                answered = true;
                finish(player, false);
            }
        }

        private void finish(Player player, boolean confirmed) {
            Consumer<Player> handler = confirmed ? onConfirm : onDeny;
            if (handler != null) {
                handler.accept(player);
            }
        }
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
        private int[] fillerSlots = {};
        private Consumer<ClickContext> yesClick;
        private Consumer<ClickContext> noClick;
        private boolean closeCountsAsNo = true;
        private boolean closeOnAnswer = true;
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
            return filler(item, new int[0]);
        }

        public Builder filler(ItemStack item, int... slots) {
            this.filler = item;
            this.fillerSlots = slots;
            return this;
        }

        public Builder onYesClick(Consumer<ClickContext> handler) {
            this.yesClick = handler;
            return this;
        }

        public Builder onNoClick(Consumer<ClickContext> handler) {
            this.noClick = handler;
            return this;
        }

        public Builder closeOnAnswer(boolean enabled) {
            this.closeOnAnswer = enabled;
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
            Prompt gui = new Prompt(title, rows, onConfirm, onDeny, closeOnAnswer);
            Consumer<ClickContext> confirm = yesClick != null ? yesClick : ctx -> gui.answer(ctx.player(), true);
            Consumer<ClickContext> deny = noClick != null ? noClick : ctx -> gui.answer(ctx.player(), false);
            for (int slot : fillerSlots) {
                gui.setItem(slot, filler);
            }
            for (int slot : yesSlots) {
                if (slot < gui.size()) {
                    gui.setItem(slot, yes, confirm);
                }
            }
            for (int slot : noSlots) {
                if (slot < gui.size()) {
                    gui.setItem(slot, no, deny);
                }
            }
            if (question != null) {
                gui.setItem(questionSlot, question);
            }
            if (filler != null && fillerSlots.length == 0) {
                gui.fill(filler);
            }
            if (closeCountsAsNo) {
                gui.onClose(event -> {
                    if (event.getPlayer() instanceof Player player) {
                        gui.closed(player);
                    }
                });
            }
            return gui;
        }
    }
}
