package dev.nixoly.nixlib.items;

import dev.nixoly.nixlib.NixLib;
import dev.nixoly.nixlib.data.PdcKey;
import dev.nixoly.nixlib.events.Events;
import dev.nixoly.nixlib.events.Subscription;
import org.bukkit.entity.Player;
import org.bukkit.event.Event;
import org.bukkit.event.EventPriority;
import org.bukkit.event.block.Action;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.inventory.PrepareItemCraftEvent;
import org.bukkit.event.player.PlayerDropItemEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerItemConsumeEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.bukkit.plugin.Plugin;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;

public final class CustomItems {

    private static final Map<String, CustomItem> ITEMS = new ConcurrentHashMap<>();
    private static final List<Subscription> LISTENERS = new ArrayList<>();
    private static final Object LOCK = new Object();
    private static volatile PdcKey<String> key;
    private static volatile PdcKey<Integer> chargesKey;
    private static Plugin owner;

    private CustomItems() {
    }

    public static CustomItem register(CustomItem item) {
        Objects.requireNonNull(item, "item");
        synchronized (LOCK) {
            ensureListening();
            CustomItem existing = ITEMS.putIfAbsent(item.id(), item);
            if (existing != null && existing != item) {
                throw new IllegalStateException("custom item '" + item.id() + "' is already registered");
            }
        }
        return item;
    }

    public static CustomItem get(String id) {
        return ITEMS.get(id);
    }

    public static Collection<CustomItem> all() {
        return List.copyOf(ITEMS.values());
    }

    public static CustomItem of(ItemStack stack) {
        if (stack == null || stack.getType().isAir() || !stack.hasItemMeta() || ITEMS.isEmpty()) {
            return null;
        }
        String id = key().get(stack);
        return id == null ? null : ITEMS.get(id);
    }

    public static int give(Player player, String id, int amount) {
        CustomItem item = ITEMS.get(id);
        if (item == null) {
            throw new IllegalArgumentException("unknown custom item '" + id + "'");
        }
        return InventoryUtils.giveOrDrop(player, List.of(item.create(amount)));
    }

    public static void unregisterAll() {
        synchronized (LOCK) {
            ITEMS.clear();
            LISTENERS.forEach(Subscription::close);
            LISTENERS.clear();
            owner = null;
            key = null;
            chargesKey = null;
        }
    }

    static PdcKey<String> key() {
        PdcKey<String> current = key;
        if (current == null) {
            synchronized (LOCK) {
                current = key;
                if (current == null) {
                    current = PdcKey.string(NixLib.get().plugin(), "item-id");
                    key = current;
                }
            }
        }
        return current;
    }

    static PdcKey<Integer> chargesKey() {
        PdcKey<Integer> current = chargesKey;
        if (current == null) {
            synchronized (LOCK) {
                current = chargesKey;
                if (current == null) {
                    current = PdcKey.integer(NixLib.get().plugin(), "item-charges");
                    chargesKey = current;
                }
            }
        }
        return current;
    }

    private static void ensureListening() {
        Plugin plugin = NixLib.get().plugin();
        if (owner == plugin && !LISTENERS.isEmpty() && LISTENERS.get(0).active()) {
            return;
        }
        LISTENERS.forEach(Subscription::close);
        LISTENERS.clear();
        key = null;
        chargesKey = null;
        owner = plugin;
        LISTENERS.add(Events.listen(PlayerInteractEvent.class).handler(CustomItems::onInteract));
        LISTENERS.add(Events.listen(PlayerItemConsumeEvent.class).ignoreCancelled().handler(CustomItems::onConsume));
        LISTENERS.add(Events.listen(EntityDamageByEntityEvent.class).ignoreCancelled().handler(CustomItems::onAttack));
        LISTENERS.add(Events.listen(BlockBreakEvent.class).ignoreCancelled().handler(CustomItems::onBreak));
        LISTENERS.add(Events.listen(PlayerDropItemEvent.class).priority(EventPriority.LOW).ignoreCancelled()
                .handler(CustomItems::onDrop));
        LISTENERS.add(Events.listen(BlockPlaceEvent.class).priority(EventPriority.LOW).ignoreCancelled()
                .handler(CustomItems::onPlace));
        LISTENERS.add(Events.listen(PrepareItemCraftEvent.class).priority(EventPriority.HIGH)
                .handler(CustomItems::onCraft));
        LISTENERS.add(Events.listen(PlayerDeathEvent.class).priority(EventPriority.HIGH)
                .handler(CustomItems::onDeath));
    }

    private static void onInteract(PlayerInteractEvent event) {
        if (event.useItemInHand() == Event.Result.DENY) {
            return;
        }
        CustomItem item = of(event.getItem());
        if (item == null) {
            return;
        }
        Player player = event.getPlayer();
        if (event.getHand() == EquipmentSlot.OFF_HAND && of(player.getInventory().getItemInMainHand()) == item) {
            return;
        }
        Action action = event.getAction();
        ItemContext ctx = new ItemContext(item, player, event.getItem(), event.getHand(), null, event.getClickedBlock(), event);
        if (action == Action.RIGHT_CLICK_AIR || action == Action.RIGHT_CLICK_BLOCK) {
            item.rightClick(ctx);
        } else if (action == Action.LEFT_CLICK_AIR || action == Action.LEFT_CLICK_BLOCK) {
            item.leftClick(ctx);
        }
    }

    private static void onConsume(PlayerItemConsumeEvent event) {
        CustomItem item = of(event.getItem());
        if (item != null) {
            item.consume(new ItemContext(item, event.getPlayer(), event.getItem(), null, null, null, event));
        }
    }

    private static void onAttack(EntityDamageByEntityEvent event) {
        if (!(event.getDamager() instanceof Player player) || event.getCause() == EntityDamageEvent.DamageCause.THORNS) {
            return;
        }
        ItemStack hand = player.getInventory().getItemInMainHand();
        CustomItem item = of(hand);
        if (item != null) {
            item.attack(new ItemContext(item, player, hand, EquipmentSlot.HAND, event.getEntity(), null, event));
        }
    }

    private static void onBreak(BlockBreakEvent event) {
        Player player = event.getPlayer();
        ItemStack hand = player.getInventory().getItemInMainHand();
        CustomItem item = of(hand);
        if (item != null) {
            item.breakBlock(new ItemContext(item, player, hand, EquipmentSlot.HAND, null, event.getBlock(), event));
        }
    }

    private static void onPlace(BlockPlaceEvent event) {
        CustomItem item = of(event.getItemInHand());
        if (item != null && item.unplaceable()) {
            event.setCancelled(true);
        }
    }

    private static void onCraft(PrepareItemCraftEvent event) {
        if (ITEMS.isEmpty()) {
            return;
        }
        for (ItemStack ingredient : event.getInventory().getMatrix()) {
            CustomItem item = of(ingredient);
            if (item != null && item.uncraftable()) {
                event.getInventory().setResult(null);
                return;
            }
        }
    }

    private static void onDeath(PlayerDeathEvent event) {
        if (event.getKeepInventory() || ITEMS.isEmpty()) {
            return;
        }
        Iterator<ItemStack> drops = event.getDrops().iterator();
        while (drops.hasNext()) {
            ItemStack drop = drops.next();
            CustomItem item = of(drop);
            if (item != null && item.keepOnDeath()) {
                drops.remove();
                event.getItemsToKeep().add(drop);
            }
        }
    }

    private static void onDrop(PlayerDropItemEvent event) {
        CustomItem item = of(event.getItemDrop().getItemStack());
        if (item != null && item.undroppable()) {
            event.setCancelled(true);
        }
    }
}
