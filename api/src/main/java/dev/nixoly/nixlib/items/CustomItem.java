package dev.nixoly.nixlib.items;

import dev.nixoly.nixlib.NixLib;
import dev.nixoly.nixlib.data.PdcKey;
import dev.nixoly.nixlib.utils.ColorUtils;
import dev.nixoly.nixlib.utils.Cooldown;
import dev.nixoly.nixlib.utils.TimeUtils;
import net.kyori.adventure.text.Component;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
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
    private final int maxCharges;
    private final String chargesLore;
    private final Pattern chargesLine;
    private final Consumer<ItemContext> onDepleted;
    private final boolean cooldownOverlay;
    private final boolean keepOnDeath;
    private final boolean unplaceable;
    private final boolean uncraftable;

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
        this.maxCharges = builder.maxCharges;
        this.chargesLore = builder.chargesLore;
        this.chargesLine = chargesLore == null ? null : Pattern.compile(Pattern.quote(ColorUtils.stripColor(chargesLore))
                .replace("{charges}", "\\E\\d+\\Q").replace("{max}", "\\E\\d+\\Q"));
        this.onDepleted = builder.onDepleted;
        this.cooldownOverlay = builder.cooldownOverlay;
        this.keepOnDeath = builder.keepOnDeath;
        this.unplaceable = builder.unplaceable;
        this.uncraftable = builder.uncraftable;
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
        if (maxCharges > 0) {
            setCharges(stack, maxCharges);
        }
        return stack;
    }

    public boolean matches(ItemStack stack) {
        return CustomItems.of(stack) == this;
    }

    public boolean undroppable() {
        return undroppable;
    }

    public boolean keepOnDeath() {
        return keepOnDeath;
    }

    public boolean unplaceable() {
        return unplaceable;
    }

    public boolean uncraftable() {
        return uncraftable;
    }

    public int maxCharges() {
        return maxCharges;
    }

    public int charges(ItemStack stack) {
        if (maxCharges <= 0) {
            return 0;
        }
        Integer stored = CustomItems.chargesKey().get(stack);
        return stored == null ? maxCharges : stored;
    }

    public void setCharges(ItemStack stack, int charges) {
        if (maxCharges <= 0) {
            throw new IllegalStateException(id + " has no charges");
        }
        int value = Math.max(0, Math.min(maxCharges, charges));
        ItemMeta meta = stack.getItemMeta();
        boolean existing = CustomItems.chargesKey().has(meta);
        CustomItems.chargesKey().set(meta, value);
        PdcKey<UUID> use = PdcKey.uuid(NixLib.get().plugin(), "item-use");
        if (value < maxCharges) {
            use.set(meta, UUID.randomUUID());
        } else {
            use.remove(meta);
        }
        if (chargesLore != null) {
            List<Component> lore = meta.lore() == null ? new ArrayList<>() : new ArrayList<>(meta.lore());
            Component line = ColorUtils.translate(chargesLore.replace("{charges}", Integer.toString(value))
                    .replace("{max}", Integer.toString(maxCharges)));
            int at = existing ? lore.size() - 1 : -1;
            while (at >= 0 && !chargesLine.matcher(ColorUtils.stripColor(lore.get(at))).matches()) {
                at--;
            }
            if (at >= 0) {
                lore.set(at, line);
            } else {
                lore.add(line);
            }
            meta.lore(lore);
        }
        stack.setItemMeta(meta);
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
        if (maxCharges > 0 && charges(ctx.item()) <= 0) {
            return;
        }
        if (cooldown != null && !cooldowns.tryAcquire(ctx.player().getUniqueId(), cooldown)) {
            if (onCooldown != null) {
                onCooldown.accept(ctx);
            }
            return;
        }
        handler.accept(ctx);
        if (cooldown != null && cooldownOverlay) {
            ctx.player().setCooldown(ctx.item().getType(), (int) Math.min(Integer.MAX_VALUE, TimeUtils.toTicks(cooldown)));
        }
        if (maxCharges > 0 && ctx.hand() != null) {
            spendCharge(ctx);
        }
    }

    private void spendCharge(ItemContext ctx) {
        Player player = ctx.player();
        ItemStack stack = player.getInventory().getItem(ctx.hand());
        if (stack == null || CustomItems.of(stack) != this) {
            return;
        }
        int left = charges(stack) - 1;
        if (left > 0) {
            setCharges(stack, left);
        } else if (stack.getAmount() > 1) {
            stack.setAmount(stack.getAmount() - 1);
            setCharges(stack, maxCharges);
        } else {
            player.getInventory().setItem(ctx.hand(), null);
        }
        if (left <= 0 && onDepleted != null) {
            onDepleted.accept(ctx);
        }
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
        private int maxCharges;
        private String chargesLore;
        private Consumer<ItemContext> onDepleted;
        private boolean cooldownOverlay;
        private boolean keepOnDeath;
        private boolean unplaceable;
        private boolean uncraftable;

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

        public Builder charges(int max, String loreLine, Consumer<ItemContext> onDepleted) {
            if (max < 1) {
                throw new IllegalArgumentException("charges must be at least 1");
            }
            this.maxCharges = max;
            this.chargesLore = loreLine;
            this.onDepleted = onDepleted;
            return this;
        }

        public Builder cooldownOverlay() {
            this.cooldownOverlay = true;
            return this;
        }

        public Builder keepOnDeath() {
            this.keepOnDeath = true;
            return this;
        }

        public Builder unplaceable() {
            this.unplaceable = true;
            return this;
        }

        public Builder uncraftable() {
            this.uncraftable = true;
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
