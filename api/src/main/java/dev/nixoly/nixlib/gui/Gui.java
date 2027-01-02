package dev.nixoly.nixlib.gui;

import dev.nixoly.nixlib.items.InventoryUtils;
import dev.nixoly.nixlib.utils.ColorUtils;
import net.kyori.adventure.text.Component;
import org.bukkit.Bukkit;
import org.bukkit.entity.HumanEntity;
import org.bukkit.entity.Player;
import org.bukkit.event.inventory.InventoryAction;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryCloseEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.event.inventory.InventoryOpenEvent;
import org.bukkit.event.inventory.InventoryType;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;

import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.BitSet;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.function.Consumer;

public class Gui implements InventoryHolder {

    private static final long DEFAULT_CLICK_COOLDOWN_NANOS = Duration.ofMillis(150).toNanos();
    private static final boolean SNAPSHOT_FREE_HOLDER = hasSnapshotFreeHolder();

    private static final Set<InventoryType> SUPPORTED = EnumSet.of(
            InventoryType.CHEST, InventoryType.HOPPER, InventoryType.DISPENSER, InventoryType.DROPPER);

    private final Component title;
    private final int rows;
    private final GuiItem[] items;
    private final Inventory inventory;
    private final BitSet editable = new BitSet();
    private boolean returnEditableOnClose;

    private boolean cancelByDefault = true;
    private long clickCooldownNanos = DEFAULT_CLICK_COOLDOWN_NANOS;
    private Consumer<ClickContext> globalClickHandler;
    private Consumer<InventoryOpenEvent> openHandler;
    private Consumer<InventoryCloseEvent> closeHandler;
    private Consumer<Player> backHandler;

    public Gui(String title, int rows) {
        this(ColorUtils.translate(title), rows);
    }

    public Gui(Component title, int rows) {
        if (rows < 1 || rows > 6) {
            throw new IllegalArgumentException("rows must be between 1 and 6, got " + rows);
        }
        this.title = title == null ? Component.empty() : title;
        this.rows = rows;
        this.items = new GuiItem[rows * 9];
        this.inventory = Bukkit.createInventory(this, rows * 9, this.title);
    }

    public Gui(Component title, InventoryType type) {
        if (!SUPPORTED.contains(type)) {
            throw new IllegalArgumentException("menus can be " + SUPPORTED + ", not " + type);
        }
        this.title = title == null ? Component.empty() : title;
        if (type == InventoryType.CHEST) {
            this.rows = 3;
            this.items = new GuiItem[27];
            this.inventory = Bukkit.createInventory(this, 27, this.title);
        } else {
            this.inventory = Bukkit.createInventory(this, type, this.title);
            this.items = new GuiItem[inventory.getSize()];
            this.rows = (items.length + 8) / 9;
        }
    }

    /**
     * The menu behind {@code inventory}, or null. Unlike {@code Inventory#getHolder()} on Paper this
     * never copies a block state, so it is cheap to call for every chest click on the server.
     */
    public static Gui from(Inventory inventory) {
        if (inventory == null || !SUPPORTED.contains(inventory.getType())) {
            return null;
        }
        InventoryHolder holder = SNAPSHOT_FREE_HOLDER ? inventory.getHolder(false) : inventory.getHolder();
        return holder instanceof Gui gui ? gui : null;
    }

    @Override
    public Inventory getInventory() {
        return inventory;
    }

    public int size() {
        return items.length;
    }

    public int rows() {
        return rows;
    }

    public Component title() {
        return title;
    }

    public Inventory inventory() {
        return inventory;
    }

    public Gui setItem(int slot, GuiItem item) {
        ensureSlot(slot);
        items[slot] = item;
        inventory.setItem(slot, item.stack());
        return this;
    }

    public Gui setItem(int slot, ItemStack stack) {
        return setItem(slot, GuiItem.of(stack));
    }

    public Gui setItem(int slot, ItemStack stack, Consumer<ClickContext> handler) {
        return setItem(slot, GuiItem.of(stack, handler));
    }

    public Gui fill(ItemStack stack) {
        GuiItem filler = GuiItem.of(stack);
        for (int i = 0; i < items.length; i++) {
            if (items[i] == null && !editable.get(i)) setItem(i, filler);
        }
        return this;
    }

    public Gui border(ItemStack stack) {
        if (inventory.getType() != InventoryType.CHEST) {
            throw new IllegalStateException("border needs a chest menu");
        }
        GuiItem edge = GuiItem.of(stack);
        int lastRow = items.length - 9;
        for (int i = 0; i < 9; i++) {
            setItem(i, edge);
            setItem(lastRow + i, edge);
        }
        for (int r = 1; r < rows - 1; r++) {
            setItem(r * 9, edge);
            setItem(r * 9 + 8, edge);
        }
        return this;
    }

    public Gui clear(int slot) {
        ensureSlot(slot);
        items[slot] = null;
        inventory.setItem(slot, null);
        return this;
    }

    public Gui clearAll() {
        Arrays.fill(items, null);
        inventory.clear();
        return this;
    }

    public Gui editableSlots(int... slots) {
        for (int slot : slots) {
            ensureSlot(slot);
            editable.set(slot);
        }
        return this;
    }

    public Gui returnEditableItemsOnClose(boolean enabled) {
        this.returnEditableOnClose = enabled;
        return this;
    }

    public List<ItemStack> editableContents() {
        List<ItemStack> out = new ArrayList<>();
        for (int slot = editable.nextSetBit(0); slot >= 0; slot = editable.nextSetBit(slot + 1)) {
            ItemStack stack = inventory.getItem(slot);
            if (stack != null && !stack.getType().isAir()) {
                out.add(stack);
            }
        }
        return out;
    }

    public boolean isEditable(int slot) {
        return slot >= 0 && editable.get(slot);
    }

    public Gui cancelByDefault(boolean cancel) {
        this.cancelByDefault = cancel;
        return this;
    }

    /**
     * Minimum time between two handled clicks from the same player, 150 ms by default. Clicks inside
     * the window are still cancelled but run no handlers, so spam clicking a button cannot queue up
     * work. {@link Duration#ZERO} turns the limit off.
     */
    public Gui clickCooldown(Duration cooldown) {
        if (cooldown.isNegative()) {
            throw new IllegalArgumentException("click cooldown must not be negative");
        }
        this.clickCooldownNanos = cooldown.toNanos();
        return this;
    }

    public Gui onAnyClick(Consumer<ClickContext> handler) {
        this.globalClickHandler = handler;
        return this;
    }

    public Gui onOpen(Consumer<InventoryOpenEvent> handler) {
        this.openHandler = handler;
        return this;
    }

    public Gui onClose(Consumer<InventoryCloseEvent> handler) {
        this.closeHandler = handler;
        return this;
    }

    public Gui onBack(Consumer<Player> handler) {
        this.backHandler = handler;
        return this;
    }

    Consumer<Player> backHandler() {
        return backHandler;
    }

    long clickCooldownNanos() {
        return clickCooldownNanos;
    }

    /**
     * Shows the menu. Called from a click handler, the open happens on the next tick; several opens
     * requested by the same click collapse into the last one.
     */
    public void open(Player player) {
        if (!GuiNavigation.deferIfDispatching(player.getUniqueId(), () -> openNow(player))) {
            openNow(player);
        }
    }

    private void openNow(Player player) {
        boolean leftOrCameBack = Bukkit.getPlayer(player.getUniqueId()) != player;
        if (leftOrCameBack || InventoryViews.topInventory(player) == inventory) {
            return;
        }
        UUID playerId = player.getUniqueId();
        GuiNavigation.beginTransition(playerId);
        try {
            player.openInventory(inventory);
        } finally {
            GuiNavigation.endTransition(playerId);
        }
    }

    void handleClick(InventoryClickEvent event) {
        cancelClick(event);
        int slot = event.getRawSlot();
        GuiItem item = slot >= 0 && slot < items.length ? items[slot] : null;
        boolean itemClickable = item != null && item.clickable();
        if (globalClickHandler == null && !itemClickable) {
            return;
        }
        ClickContext ctx = new ClickContext(this, event);
        if (globalClickHandler != null) {
            globalClickHandler.accept(ctx);
        }
        if (itemClickable) {
            item.onClick(ctx);
        }
    }

    void cancelClick(InventoryClickEvent event) {
        if (!cancelByDefault) return;
        if (!editable.isEmpty() && !event.isShiftClick() && event.getAction() != InventoryAction.COLLECT_TO_CURSOR) {
            int slot = event.getRawSlot();
            if (slot >= items.length || (slot >= 0 && editable.get(slot))) return;
        }
        event.setCancelled(true);
    }

    void handleDrag(InventoryDragEvent event) {
        if (!cancelByDefault) return;
        for (int slot : event.getRawSlots()) {
            if (slot < items.length && !editable.get(slot)) {
                event.setCancelled(true);
                return;
            }
        }
    }

    void handleOpen(InventoryOpenEvent event) {
        if (openHandler != null) openHandler.accept(event);
    }

    void handleClose(InventoryCloseEvent event) {
        try {
            if (closeHandler != null) closeHandler.accept(event);
        } finally {
            if (returnEditableOnClose && event.getPlayer() instanceof Player player && inventory.getViewers().size() <= 1) {
                returnItems(player);
            }
        }
    }

    void handleDeath(Player player) {
        if (returnEditableOnClose && inventory.getViewers().size() <= 1) {
            for (ItemStack item : takeEditableItems()) {
                player.getWorld().dropItem(player.getLocation(), item);
            }
        }
    }

    boolean returnsItems() {
        return returnEditableOnClose;
    }

    void returnItems(Player player) {
        List<ItemStack> left = takeEditableItems();
        if (!left.isEmpty()) {
            InventoryUtils.giveOrDrop(player, left);
        }
    }

    private List<ItemStack> takeEditableItems() {
        List<ItemStack> left = editableContents();
        for (int slot = editable.nextSetBit(0); slot >= 0; slot = editable.nextSetBit(slot + 1)) {
            inventory.setItem(slot, null);
        }
        return left;
    }

    public boolean isViewing(HumanEntity entity) {
        return inventory.getViewers().contains(entity);
    }

    private void ensureSlot(int slot) {
        if (slot < 0 || slot >= items.length) {
            throw new IndexOutOfBoundsException("slot " + slot + " not in [0, " + items.length + ")");
        }
    }

    // Paper's getHolder(false) skips the block state copy; Spigot only has the copying variant.
    private static boolean hasSnapshotFreeHolder() {
        try {
            Inventory.class.getMethod("getHolder", boolean.class);
            return true;
        } catch (NoSuchMethodException e) {
            return false;
        }
    }
}
