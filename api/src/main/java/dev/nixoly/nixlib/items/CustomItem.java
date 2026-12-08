package dev.nixoly.nixlib.items;

import dev.nixoly.nixlib.utils.Cooldown;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;

import java.time.Duration;
import java.util.Objects;
import java.util.UUID;
import java.util.function.Consumer;
import java.util.function.Supplier;
import java.util.regex.Pattern;

public final class CustomItem {

    private static final Pattern ID = Pattern.compile("[a-z0-9_.-]+");

    private final String id;
    private final Supplier<ItemStack> factory;
    private final Consumer<ItemContext> onRightClick;
    private final Consumer<ItemContext> onLeftClick;
    private final Consumer<ItemContext> onConsume;
    private final Consumer<ItemContext> onAttack;
    private final Consumer<ItemContext> onBreakBlock;
    private final Duration cooldown;
    private final Consumer<ItemContext> onCooldown;
    private final Cooldown<UUID> cooldowns = Cooldown.create();
    private final boolean undroppable;

    private CustomItem(Builder builder) {
        this.id = builder.id;
        this.factory = builder.factory;
        this.onRightClick = builder.onRightClick;
        this.onLeftClick = builder.onLeftClick;
        this.onConsume = builder.onConsume;
        this.onAttack = builder.onAttack;
        this.onBreakBlock = builder.onBreakBlock;
        this.cooldown = builder.cooldown;
        this.onCooldown = builder.onCooldown;
        this.undroppable = builder.undroppable;
    }

    public static Builder builder(String id) {
        if (id == null || !ID.matcher(id).matches()) {
            throw new IllegalArgumentException("item id must match [a-z0-9_.-]+: " + id);
        }
        return new Builder(id);
    }

    public String id() {
        return id;
    }

    public ItemStack create() {
        return create(1);
    }

    public ItemStack create(int amount) {
        if (amount < 1) {
            throw new IllegalArgumentException("amount must be at least 1");
        }
        ItemStack stack = Objects.requireNonNull(factory.get(), "item factory returned null for " + id).clone();
        stack.setAmount(amount);
        if (!CustomItems.key().set(stack, id)) {
            throw new IllegalStateException(stack.getType() + " cannot carry item data (" + id + ")");
        }
        return stack;
    }

    public boolean matches(ItemStack stack) {
        return CustomItems.of(stack) == this;
    }

    public boolean undroppable() {
        return undroppable;
    }

    public long cooldownRemainingMillis(Player player) {
        return cooldowns.remainingMillis(player.getUniqueId());
    }

    public void resetCooldown(Player player) {
        cooldowns.remove(player.getUniqueId());
    }

    void rightClick(ItemContext ctx) {
        run(onRightClick, ctx);
    }

    void leftClick(ItemContext ctx) {
        run(onLeftClick, ctx);
    }

    void consume(ItemContext ctx) {
        run(onConsume, ctx);
    }

    void attack(ItemContext ctx) {
        run(onAttack, ctx);
    }

    void breakBlock(ItemContext ctx) {
        run(onBreakBlock, ctx);
    }

    private void run(Consumer<ItemContext> handler, ItemContext ctx) {
        if (handler == null) {
            return;
        }
        if (cooldown != null && !cooldowns.tryAcquire(ctx.player().getUniqueId(), cooldown)) {
            if (onCooldown != null) {
                onCooldown.accept(ctx);
            }
            return;
        }
        handler.accept(ctx);
    }

    @Override
    public String toString() {
        return "CustomItem[" + id + "]";
    }

    public static final class Builder {

        private final String id;
        private Supplier<ItemStack> factory;
        private Consumer<ItemContext> onRightClick;
        private Consumer<ItemContext> onLeftClick;
        private Consumer<ItemContext> onConsume;
        private Consumer<ItemContext> onAttack;
        private Consumer<ItemContext> onBreakBlock;
        private Duration cooldown;
        private Consumer<ItemContext> onCooldown;
        private boolean undroppable;

        private Builder(String id) {
            this.id = id;
        }

        public Builder item(Supplier<ItemStack> factory) {
            this.factory = Objects.requireNonNull(factory, "factory");
            return this;
        }

        public Builder onRightClick(Consumer<ItemContext> handler) {
            this.onRightClick = handler;
            return this;
        }

        public Builder onLeftClick(Consumer<ItemContext> handler) {
            this.onLeftClick = handler;
            return this;
        }

        public Builder onConsume(Consumer<ItemContext> handler) {
            this.onConsume = handler;
            return this;
        }

        public Builder onAttack(Consumer<ItemContext> handler) {
            this.onAttack = handler;
            return this;
        }

        public Builder onBreakBlock(Consumer<ItemContext> handler) {
            this.onBreakBlock = handler;
            return this;
        }

        public Builder cooldown(Duration cooldown, Consumer<ItemContext> onCooldown) {
            if (cooldown.isNegative() || cooldown.isZero()) {
                throw new IllegalArgumentException("cooldown must be positive");
            }
            this.cooldown = cooldown;
            this.onCooldown = onCooldown;
            return this;
        }

        public Builder undroppable() {
            this.undroppable = true;
            return this;
        }

        public CustomItem build() {
            if (factory == null) {
                throw new IllegalStateException("item(...) is required for " + id);
            }
            return new CustomItem(this);
        }
    }
}
