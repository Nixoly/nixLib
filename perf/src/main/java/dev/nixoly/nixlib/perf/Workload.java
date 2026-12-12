package dev.nixoly.nixlib.perf;

import dev.nixoly.nixlib.NixLib;
import dev.nixoly.nixlib.concurrent.Profiler;
import dev.nixoly.nixlib.config.yaml.YamlReader;
import dev.nixoly.nixlib.display.Hud;
import dev.nixoly.nixlib.display.Sidebar;
import dev.nixoly.nixlib.display.TextAnimation;
import dev.nixoly.nixlib.events.Events;
import dev.nixoly.nixlib.events.Subscription;
import dev.nixoly.nixlib.gui.GuiManager;
import dev.nixoly.nixlib.items.CustomItem;
import dev.nixoly.nixlib.items.CustomItems;
import dev.nixoly.nixlib.items.ItemBuilder;
import dev.nixoly.nixlib.menu.ActionRegistry;
import dev.nixoly.nixlib.menu.MenuRegistry;
import dev.nixoly.nixlib.menu.RequirementRegistry;
import dev.nixoly.nixlib.placeholders.PlaceholderRegistry;
import dev.nixoly.nixlib.scheduler.ScheduledTask;
import dev.nixoly.nixlib.utils.ColorUtils;
import dev.nixoly.nixlib.utils.Cooldown;
import dev.nixoly.nixlib.world.Cuboid;
import dev.nixoly.nixlib.world.RegionIndex;
import dev.nixoly.nixlib.world.RegionWatcher;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.plugin.java.JavaPlugin;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;

final class Workload {

    private final JavaPlugin plugin;
    private final Map<UUID, Sidebar> sidebars = new ConcurrentHashMap<>();
    private final TextAnimation title = TextAnimation.gradientScroll("&lSKYBLOCK SEASON 4", NamedTextColor.GOLD,
            NamedTextColor.YELLOW, 3);
    private final PlaceholderRegistry placeholders = new PlaceholderRegistry();
    private final Cooldown<UUID> combat = Cooldown.create();
    private final Profiler profiler = Profiler.create();
    private final String[] lines = {"&7Rank: &f%stats:rank%", "&7Kills: &f%stats:kills%", "&7Coins: &e%stats:coins%",
            "", "&7Region: &a%stats:region%", "&7Online: &f%stats:online%"};
    private final AtomicInteger entered = new AtomicInteger();
    private final AtomicInteger casts = new AtomicInteger();
    private final AtomicInteger interacts = new AtomicInteger();
    private final AtomicInteger moves = new AtomicInteger();
    private final List<Subscription> subscriptions = new ArrayList<>();
    private RegionWatcher<String> watcher;
    private CustomItem wand;
    private MenuRegistry menus;
    private ScheduledTask timer;
    private int menusOpen;
    private long tick;

    Workload(JavaPlugin plugin) {
        this.plugin = plugin;
    }

    void start() {
        GuiManager.register(plugin);
        placeholders.register("stats", (player, argument) -> switch (argument) {
            case "rank" -> "VIP";
            case "kills" -> Integer.toString(player.getName().length() * 7);
            case "coins" -> "1,250";
            case "region" -> "spawn";
            case "online" -> Integer.toString(Bukkit.getOnlinePlayers().size());
            default -> "";
        });
        Location spawn = Bukkit.getWorlds().get(0).getSpawnLocation();
        RegionIndex<String> regions = new RegionIndex<>();
        for (int i = 0; i < 50; i++) {
            int x = spawn.getBlockX() - 150 + (i % 10) * 30;
            int z = spawn.getBlockZ() - 75 + (i / 10) * 30;
            regions.add(Cuboid.of(spawn.getWorld().getName(), x, -64, z, x + 23, 320, z + 23), "region-" + i);
        }
        watcher = RegionWatcher.watch(regions)
                .onEnter((player, region) -> {
                    entered.incrementAndGet();
                    Hud.actionBar(player, Component.text("Entering " + region), Duration.ofSeconds(2));
                })
                .onLeave((player, region) -> combat.put(player.getUniqueId(), Duration.ofSeconds(1)))
                .start();
        wand = CustomItems.register(CustomItem.builder("wand")
                .item(() -> ItemBuilder.of(Material.BLAZE_ROD).name("&dWand").build())
                .onRightClick(ctx -> {
                    casts.incrementAndGet();
                    combat.tryAcquire(ctx.player().getUniqueId(), Duration.ofMillis(500));
                })
                .charges(100_000, "&7Charges: &f{charges}", null)
                .build());
        menus = MenuRegistry.create(ActionRegistry.createDefault(plugin), RequirementRegistry.createDefault());
        menus.placeholders((player, text) -> placeholders.apply(player, text));
        menus.register("profile", YamlReader.read("""
                title: "&8Profile"
                rows: 3
                update-interval: 20
                items:
                  head:
                    material: PLAYER_HEAD
                    slot: 13
                    name: "&e%stats:rank% &f{player}"
                    lore: ["&7Kills: %stats:kills%", "&7Coins: %stats:coins%"]
                    update: true
                  filler:
                    material: GRAY_STAINED_GLASS_PANE
                    slots: "0-12,14-26"
                    name: " "
                """));
        subscriptions.add(Events.listen(org.bukkit.event.player.PlayerMoveEvent.class).handler(event -> moves.incrementAndGet()));
        subscriptions.add(Events.listen(PlayerInteractEvent.class).handler(event -> interacts.incrementAndGet()));
        subscriptions.add(Events.listen(PlayerJoinEvent.class).handler(event -> join(event.getPlayer())));
        subscriptions.add(Events.listen(PlayerQuitEvent.class).handler(event -> {
            Sidebar sidebar = sidebars.remove(event.getPlayer().getUniqueId());
            if (sidebar != null) {
                sidebar.close();
            }
        }));
        timer = NixLib.get().scheduler().runGlobalTimer(this::tick, 1L, 1L);
    }

    void stop() {
        if (timer != null) {
            timer.cancel();
        }
        subscriptions.forEach(Subscription::close);
        if (watcher != null) {
            watcher.close();
        }
        CustomItems.unregisterAll();
        GuiManager.unregister();
    }

    String summary() {
        StringBuilder out = new StringBuilder(String.format(Locale.ROOT, "region-enters=%d wand-casts=%d interacts=%d moves=%d menus-open=%d",
                entered.get(), casts.get(), interacts.get(), moves.get(), menusOpen));
        for (Profiler.Stats stats : profiler.report()) {
            out.append(String.format(Locale.ROOT, " %s-ms-mean=%.4f %s-ms-p95=%.4f", stats.name(), stats.averageMs(),
                    stats.name(), stats.p95Ms()));
        }
        return out.toString();
    }

    private void join(Player player) {
        player.getInventory().setItemInMainHand(wand.create());
        sidebars.put(player.getUniqueId(), Sidebar.show(player, title.frame(tick)));
        if (menusOpen < 20) {
            menusOpen++;
            NixLib.get().scheduler().runForLater(player, () -> menus.open(player, "profile"), 40L);
        }
    }

    private void tick() {
        Profiler.Section titles = profiler.section("titles");
        long start = titles.start();
        Component frame = title.frame(tick);
        boolean refreshLines = tick % 20 == 0;
        for (Player player : Bukkit.getOnlinePlayers()) {
            Sidebar sidebar = sidebars.get(player.getUniqueId());
            if (sidebar != null) {
                sidebar.title(frame);
            }
        }
        titles.stop(start);
        if (!refreshLines) {
            tick++;
            return;
        }
        Profiler.Section linesSection = profiler.section("lines");
        start = linesSection.start();
        for (Player player : Bukkit.getOnlinePlayers()) {
            Sidebar sidebar = sidebars.get(player.getUniqueId());
            if (sidebar != null) {
                List<Component> rendered = new ArrayList<>(lines.length);
                for (String line : lines) {
                    rendered.add(ColorUtils.translate(placeholders.apply(player, line)));
                }
                sidebar.lines(rendered);
            }
        }
        linesSection.stop(start);
        tick++;
    }
}
