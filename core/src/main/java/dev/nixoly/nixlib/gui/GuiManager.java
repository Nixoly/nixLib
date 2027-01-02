package dev.nixoly.nixlib.gui;

import dev.nixoly.nixlib.NixLib;
import org.bukkit.entity.HumanEntity;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.HandlerList;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.inventory.ClickType;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryCloseEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.event.inventory.InventoryOpenEvent;
import org.bukkit.event.inventory.PrepareAnvilEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.server.PluginDisableEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.plugin.Plugin;

import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Consumer;

public final class GuiManager implements Listener {

    private static GuiManager instance;

    private final Plugin plugin;
    private final Map<UUID, Long> lastHandledClick = new ConcurrentHashMap<>();

    private GuiManager(Plugin plugin) {
        this.plugin = plugin;
    }

    public static synchronized GuiManager register(Plugin plugin) {
        if (instance != null) return instance;
        instance = new GuiManager(plugin);
        plugin.getServer().getPluginManager().registerEvents(instance, plugin);
        return instance;
    }

    public static synchronized void unregister() {
        if (instance == null) return;
        HandlerList.unregisterAll(instance);
        instance.lastHandledClick.clear();
        instance = null;
    }

    public Plugin plugin() {
        return plugin;
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = false)
    public void onClick(InventoryClickEvent event) {
        HumanEntity who = event.getWhoClicked();
        AnvilGui anvil = AnvilGui.active(who.getUniqueId());
        if (anvil != null && anvil.matches(event.getInventory())) {
            dispatch(who, () -> anvil.handleClick(event));
            return;
        }
        Gui gui = Gui.from(event.getInventory());
        if (gui == null) return;
        if (!(who instanceof Player player) || throttled(gui, event, player.getUniqueId())) {
            gui.cancelClick(event);
            return;
        }
        dispatch(player, () -> gui.handleClick(event));
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = false)
    public void onDrag(InventoryDragEvent event) {
        AnvilGui anvil = AnvilGui.active(event.getWhoClicked().getUniqueId());
        if (anvil != null && anvil.matches(event.getInventory())) {
            event.setCancelled(true);
            return;
        }
        Gui gui = Gui.from(event.getInventory());
        if (gui != null) gui.handleDrag(event);
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = false)
    public void onPrepareAnvil(PrepareAnvilEvent event) {
        AnvilGui anvil = AnvilGui.active(InventoryViews.player(event.getView()).getUniqueId());
        if (anvil != null && anvil.matches(event.getInventory())) {
            anvil.handlePrepare(event);
        }
    }

    @EventHandler
    public void onOpen(InventoryOpenEvent event) {
        Gui gui = Gui.from(event.getInventory());
        if (gui != null) dispatch(event.getPlayer(), () -> gui.handleOpen(event));
    }

    @EventHandler
    public void onClose(InventoryCloseEvent event) {
        UUID playerId = event.getPlayer().getUniqueId();
        AnvilGui anvil = AnvilGui.active(playerId);
        if (anvil != null && anvil.matches(event.getInventory())) {
            AnvilGui.remove(playerId);
            dispatch(event.getPlayer(), () -> anvil.handleClose(event));
            return;
        }
        Gui gui = Gui.from(event.getInventory());
        if (gui == null) return;
        try {
            dispatch(event.getPlayer(), () -> gui.handleClose(event));
        } finally {
            afterClose(event, gui, playerId);
        }
    }

    private void afterClose(InventoryCloseEvent event, Gui gui, UUID playerId) {
        boolean suppressed = GuiNavigation.consumeSuppressBack(playerId);
        if (GuiNavigation.isTransitioning(playerId) || !(event.getPlayer() instanceof Player player)) return;

        Consumer<Player> back = gui.backHandler();
        if (back != null && !suppressed) {
            runNextTick(player, () -> back.accept(player));
            return;
        }
        // The client predicts every click it made in the menu. Once the menu is gone, send the real
        // inventory and cursor so nothing predicted survives into the player's own inventory.
        runNextTick(player, player::updateInventory);
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onDeath(PlayerDeathEvent event) {
        Gui gui = Gui.from(InventoryViews.topInventory(event.getEntity()));
        if (gui != null && !event.getKeepInventory()) gui.handleDeath(event.getEntity());
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent event) {
        UUID playerId = event.getPlayer().getUniqueId();
        lastHandledClick.remove(playerId);
        GuiNavigation.clear(playerId);
        AnvilGui.remove(playerId);
    }

    @EventHandler
    public void onDisable(PluginDisableEvent event) {
        if (event.getPlugin() != plugin) return;
        unregister();
        for (Player player : plugin.getServer().getOnlinePlayers()) {
            Inventory top = InventoryViews.topInventory(player);
            Gui gui = Gui.from(top);
            AnvilGui anvil = AnvilGui.active(player.getUniqueId());
            if (gui != null && gui.returnsItems()) {
                player.closeInventory();
                gui.returnItems(player);
            } else if (anvil != null && anvil.matches(top)) {
                AnvilGui.remove(player.getUniqueId());
                anvil.clearItems();
                player.closeInventory();
            }
        }
    }

    private void dispatch(HumanEntity who, Runnable handler) {
        UUID playerId = who.getUniqueId();
        if (!GuiNavigation.beginDispatch(playerId)) {
            handler.run();
            return;
        }
        try {
            handler.run();
        } finally {
            Runnable deferred = GuiNavigation.endDispatch(playerId);
            if (deferred != null && who instanceof Player player) runNextTick(player, deferred);
        }
    }

    // A double click always follows a regular click on the same slot, which already ran the handler.
    private boolean throttled(Gui gui, InventoryClickEvent event, UUID playerId) {
        if (event.getClick() == ClickType.DOUBLE_CLICK) return true;
        long cooldown = gui.clickCooldownNanos();
        int slot = event.getRawSlot();
        if (cooldown <= 0L || slot < 0 || slot >= gui.size()) return false;

        long now = System.nanoTime();
        Long last = lastHandledClick.get(playerId);
        if (last != null && now - last < cooldown) return true;
        lastHandledClick.put(playerId, now);
        return false;
    }

    private void runNextTick(Player player, Runnable task) {
        Runnable guarded = () -> {
            if (player.isOnline() && !player.isDead()) task.run();
        };
        if (NixLib.isBootstrapped()) {
            NixLib.get().scheduler().runForLater(player, guarded, 1L);
        } else {
            plugin.getServer().getScheduler().runTask(plugin, guarded);
        }
    }
}
