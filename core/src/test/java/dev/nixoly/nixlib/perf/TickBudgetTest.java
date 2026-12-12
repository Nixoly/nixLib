package dev.nixoly.nixlib.perf;

import be.seeseemelk.mockbukkit.MockBukkit;
import be.seeseemelk.mockbukkit.MockPlugin;
import be.seeseemelk.mockbukkit.ServerMock;
import be.seeseemelk.mockbukkit.entity.PlayerMock;
import dev.nixoly.nixlib.NixLib;
import dev.nixoly.nixlib.config.yaml.YamlReader;
import dev.nixoly.nixlib.display.Hud;
import dev.nixoly.nixlib.display.Sidebar;
import dev.nixoly.nixlib.display.TextAnimation;
import dev.nixoly.nixlib.gui.GuiManager;
import dev.nixoly.nixlib.gui.PaperInventoryServerMock;
import dev.nixoly.nixlib.items.CustomItem;
import dev.nixoly.nixlib.items.CustomItems;
import dev.nixoly.nixlib.items.ItemBuilder;
import dev.nixoly.nixlib.menu.ActionRegistry;
import dev.nixoly.nixlib.menu.MenuRegistry;
import dev.nixoly.nixlib.menu.RequirementRegistry;
import dev.nixoly.nixlib.placeholders.PlaceholderRegistry;
import dev.nixoly.nixlib.utils.ColorUtils;
import dev.nixoly.nixlib.utils.Cooldown;
import dev.nixoly.nixlib.world.Cuboid;
import dev.nixoly.nixlib.world.RegionIndex;
import dev.nixoly.nixlib.world.RegionWatcher;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.BlockFace;
import org.bukkit.event.block.Action;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerMoveEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.SplittableRandom;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

@Tag("perf")
class TickBudgetTest {

    private static final int PLAYERS = 200;
    private static final int WARMUP_TICKS = 400;
    private static final int MEASURED_TICKS = 1200;
    private static final double BUDGET_MS = 0.5;

    @Test
    void libraryStaysInsideTheTickBudget() throws IOException {
        double[] off = new double[3];
        double[] on = new double[3];
        for (int round = 0; round < 3; round++) {
            off[round] = run(false);
            on[round] = run(true);
        }
        double baseline = min(off);
        double loaded = min(on);
        double cost = loaded - baseline;
        String report = String.format(Locale.ROOT,
                "players=%d ticks=%d baseline=%.4f ms/tick with-nixlib=%.4f ms/tick nixlib-cost=%.4f ms/tick budget=%.2f%n",
                PLAYERS, MEASURED_TICKS, baseline, loaded, cost, BUDGET_MS);
        Path out = Path.of("build", "perf", "tick-report.txt");
        Files.createDirectories(out.getParent());
        Files.writeString(out, report);
        System.out.print(report);

        assertThat(cost).isLessThanOrEqualTo(BUDGET_MS);
    }

    private static double run(boolean library) {
        ServerMock server = MockBukkit.mock(new PaperInventoryServerMock());
        MockPlugin plugin = MockBukkit.createMockPlugin("nixlib");
        try {
            World world = server.addSimpleWorld("world");
            List<PlayerMock> players = new ArrayList<>(PLAYERS);
            for (int i = 0; i < PLAYERS; i++) {
                players.add(server.addPlayer("Player" + i));
            }
            Scenario scenario = library ? new Library(plugin, players) : null;
            SplittableRandom random = new SplittableRandom(42);
            Location[][] path = path(world, random);
            ItemStack[] wands = new ItemStack[PLAYERS];
            for (int i = 0; i < PLAYERS; i++) {
                wands[i] = scenario == null ? new ItemStack(Material.BLAZE_ROD) : scenario.wand();
                players.get(i).getInventory().setItemInMainHand(wands[i]);
            }
            long total = 0;
            for (int tick = 0; tick < WARMUP_TICKS + MEASURED_TICKS; tick++) {
                long start = System.nanoTime();
                tick(server, players, path, tick, scenario, random);
                long spent = System.nanoTime() - start;
                if (tick >= WARMUP_TICKS) {
                    total += spent;
                }
            }
            if (scenario != null) {
                scenario.close();
            }
            return total / 1_000_000D / MEASURED_TICKS;
        } finally {
            if (library) {
                GuiManager.unregister();
                CustomItems.unregisterAll();
                for (PlayerMock player : server.getOnlinePlayers().stream().map(PlayerMock.class::cast).toList()) {
                    Hud.clear(player.getUniqueId());
                    Sidebar.forget(player.getUniqueId());
                }
                NixLib.shutdown();
            }
            MockBukkit.unmock();
        }
    }

    private static void tick(ServerMock server, List<PlayerMock> players, Location[][] path, int tick, Scenario scenario,
                             SplittableRandom random) {
        for (int i = 0; i < players.size(); i++) {
            PlayerMock player = players.get(i);
            Location[] steps = path[i];
            Location from = steps[tick % steps.length];
            Location to = steps[(tick + 1) % steps.length];
            server.getPluginManager().callEvent(new PlayerMoveEvent(player, from, to));
            if (random.nextInt(10) == 0) {
                ItemStack hand = player.getInventory().getItemInMainHand();
                server.getPluginManager().callEvent(new PlayerInteractEvent(player, Action.RIGHT_CLICK_AIR, hand, null,
                        BlockFace.UP, EquipmentSlot.HAND));
            }
        }
        if (scenario != null) {
            scenario.tick(tick);
        }
        server.getScheduler().performOneTick();
    }

    private static Location[][] path(World world, SplittableRandom random) {
        Location[][] out = new Location[PLAYERS][];
        for (int p = 0; p < PLAYERS; p++) {
            Location[] steps = new Location[400];
            double x = random.nextInt(2000);
            double z = random.nextInt(1000);
            for (int s = 0; s < steps.length; s++) {
                x += random.nextDouble(-0.3, 0.3);
                z += random.nextDouble(-0.3, 0.3);
                steps[s] = new Location(world, x, 64, z);
            }
            out[p] = steps;
        }
        return out;
    }

    private static double min(double[] values) {
        double min = Double.MAX_VALUE;
        for (double value : values) {
            min = Math.min(min, value);
        }
        return min;
    }

    private interface Scenario {
        ItemStack wand();

        void tick(int tick);

        void close();
    }

    private static final class Library implements Scenario {

        private final List<PlayerMock> players;
        private final List<Sidebar> sidebars = new ArrayList<>();
        private final TextAnimation title = TextAnimation.gradientScroll("&lSKYBLOCK SEASON 4", NamedTextColor.GOLD,
                NamedTextColor.YELLOW, 3);
        private final PlaceholderRegistry placeholders = new PlaceholderRegistry();
        private final Cooldown<UUID> combat = Cooldown.create();
        private final RegionWatcher<String> watcher;
        private final CustomItem wand;
        private int entered;
        private int casts;
        private final String[] lines = {"&7Rank: &f%stats:rank%", "&7Kills: &f%stats:kills%", "&7Coins: &e%stats:coins%",
                "", "&7Region: &a%stats:region%", "&7Online: &f%stats:online%"};

        Library(MockPlugin plugin, List<PlayerMock> players) {
            this.players = players;
            NixLib.bootstrap(plugin);
            GuiManager.register(plugin);
            placeholders.register("stats", (player, argument) -> switch (argument) {
                case "rank" -> "VIP";
                case "kills" -> Integer.toString(player.getName().length() * 7);
                case "coins" -> "1,250";
                case "region" -> "spawn";
                case "online" -> Integer.toString(PLAYERS);
                default -> "";
            });
            RegionIndex<String> regions = new RegionIndex<>();
            for (int i = 0; i < 50; i++) {
                int x = (i % 10) * 200;
                int z = (i / 10) * 200;
                regions.add(Cuboid.of("world", x, 0, z, x + 120, 255, z + 120), "region-" + i);
            }
            watcher = RegionWatcher.watch(regions)
                    .onEnter((player, region) -> {
                        entered++;
                        Hud.actionBar(player, Component.text("Entering " + region), Duration.ofSeconds(2));
                    })
                    .onLeave((player, region) -> combat.put(player.getUniqueId(), Duration.ofSeconds(1)))
                    .start();
            wand = CustomItems.register(CustomItem.builder("wand")
                    .item(() -> ItemBuilder.of(Material.BLAZE_ROD).name("&dWand").build())
                    .onRightClick(ctx -> {
                        casts++;
                        combat.tryAcquire(ctx.player().getUniqueId(), Duration.ofMillis(500));
                    })
                    .charges(1000, null, null)
                    .build());
            for (PlayerMock player : players) {
                sidebars.add(Sidebar.show(player, title.frame(0)));
            }
            MenuRegistry menus = MenuRegistry.create(ActionRegistry.createDefault(plugin), RequirementRegistry.createDefault());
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
            for (int i = 0; i < 20; i++) {
                menus.open(players.get(i), "profile");
            }
        }

        @Override
        public ItemStack wand() {
            return wand.create();
        }

        @Override
        public void tick(int tick) {
            Component frame = title.frame(tick);
            boolean refreshLines = tick % 20 == 0;
            for (int i = 0; i < sidebars.size(); i++) {
                Sidebar sidebar = sidebars.get(i);
                sidebar.title(frame);
                if (refreshLines) {
                    List<Component> rendered = new ArrayList<>(lines.length);
                    for (String line : lines) {
                        rendered.add(ColorUtils.translate(placeholders.apply(players.get(i), line)));
                    }
                    sidebar.lines(rendered);
                }
            }
        }

        @Override
        public void close() {
            assertThat(entered).as("region enters").isGreaterThan(PLAYERS / 2);
            assertThat(casts).as("wand casts").isGreaterThan(1000);
            assertThat(players.get(0).getOpenInventory().getTopInventory().getItem(13)).as("menu item").isNotNull();
            assertThat(ColorUtils.stripColor(sidebars.get(0).line(1))).isEqualTo("Kills: 49");
            watcher.close();
        }
    }
}
