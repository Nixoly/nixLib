package dev.nixoly.nixlib.menu;

import be.seeseemelk.mockbukkit.MockBukkit;
import be.seeseemelk.mockbukkit.MockPlugin;
import be.seeseemelk.mockbukkit.ServerMock;
import be.seeseemelk.mockbukkit.entity.PlayerMock;
import dev.nixoly.nixlib.NixLib;
import dev.nixoly.nixlib.config.yaml.YamlReader;
import dev.nixoly.nixlib.gui.Gui;
import dev.nixoly.nixlib.gui.GuiManager;
import dev.nixoly.nixlib.gui.PaperInventoryServerMock;
import dev.nixoly.nixlib.items.ConfigItem;
import dev.nixoly.nixlib.utils.ColorUtils;
import org.bukkit.Material;
import org.bukkit.event.inventory.ClickType;
import org.bukkit.event.inventory.InventoryAction;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryType;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ConfigMenuTest {

    private ServerMock server;
    private MockPlugin plugin;
    private MenuRegistry menus;
    private final List<String> ran = new ArrayList<>();

    @BeforeEach
    void setUp() {
        server = MockBukkit.mock(new PaperInventoryServerMock());
        plugin = MockBukkit.createMockPlugin("nixlib");
        NixLib.bootstrap(plugin);
        GuiManager.register(plugin);
        ConfigItem.clearCache();
        ActionRegistry actions = ActionRegistry.createDefault(plugin).register("record", (ctx, arg) -> ran.add(arg));
        menus = MenuRegistry.create(actions, RequirementRegistry.createDefault());
    }

    @AfterEach
    void tearDown() {
        GuiManager.unregister();
        NixLib.shutdown();
        MockBukkit.unmock();
    }

    @Test
    void higherPriorityItemWinsWhenItsViewRequirementPasses() {
        menus.register("shop", yaml("""
                title: "&8Shop for {player}"
                rows: 1
                items:
                  normal:
                    material: STONE
                    slot: 4
                    priority: 5
                  vip:
                    material: DIAMOND
                    slot: 4
                    priority: 1
                    view-requirement:
                      - "[permission] shop.vip"
                  filler:
                    material: GRAY_STAINED_GLASS_PANE
                    slots: [0-3, 5-8]
                    priority: 9
                """));
        PlayerMock member = server.addPlayer("Member");
        PlayerMock vip = server.addPlayer("Vip");
        vip.addAttachment(plugin, "shop.vip", true);

        assertThat(menus.open(member, "shop")).isTrue();
        assertThat(menus.open(vip, "SHOP")).isTrue();

        assertThat(top(member).getItem(4).getType()).isEqualTo(Material.STONE);
        assertThat(top(vip).getItem(4).getType()).isEqualTo(Material.DIAMOND);
        assertThat(top(vip).getItem(0).getType()).isEqualTo(Material.GRAY_STAINED_GLASS_PANE);
        assertThat(ColorUtils.stripColor(((Gui) top(vip).getHolder()).title())).isEqualTo("Shop for Vip");
    }

    @Test
    void clickRequirementGuardsActionsAndOpensOtherMenus() {
        menus.register("main", yaml("""
                rows: 1
                click-cooldown: 0
                items:
                  buy:
                    material: EMERALD
                    slot: 0
                    click-requirement:
                      requirements:
                        lvl:
                          type: level
                          amount: 10
                      deny-actions:
                        - "[record] too low"
                    actions:
                      - "[record] bought"
                      - "[openguimenu] second"
                """));
        menus.register("second", yaml("""
                rows: 2
                items:
                  back:
                    material: ARROW
                    slot: 9
                """));
        PlayerMock player = server.addPlayer();
        menus.open(player, "main");

        click(player, 0);
        player.setLevel(12);
        click(player, 0);
        server.getScheduler().performTicks(2);

        assertThat(ran).containsExactly("too low", "bought");
        assertThat(top(player).getSize()).isEqualTo(18);
        assertThat(top(player).getItem(9).getType()).isEqualTo(Material.ARROW);
    }

    @Test
    void providerContentIsPagedWithEntryPlaceholders() {
        menus.provider("warps", player -> {
            List<Map<String, String>> rows = new ArrayList<>();
            for (int i = 0; i < 5; i++) {
                rows.add(Map.of("name", "warp" + i));
            }
            return rows;
        });
        menus.register("warps", yaml("""
                rows: 1
                click-cooldown: 0
                content:
                  provider: warps
                  slots: [0-2]
                  item:
                    material: ENDER_PEARL
                    name: "&e{name}"
                    actions:
                      - "[record] go {name}"
                  previous-page: {slot: 7, material: ARROW, name: Back}
                  next-page: {slot: 8, material: ARROW, name: Next}
                """));
        PlayerMock player = server.addPlayer();
        menus.open(player, "warps");

        assertThat(name(top(player).getItem(0))).isEqualTo("warp0");
        click(player, 8);
        assertThat(name(top(player).getItem(0))).isEqualTo("warp3");
        assertThat(top(player).getItem(2)).isNull();
        click(player, 1);
        assertThat(ran).containsExactly("go warp4");
    }

    @Test
    void updateIntervalRerendersFlaggedItems() {
        AtomicInteger online = new AtomicInteger(1);
        menus.placeholders((player, text) -> text.replace("%online%", String.valueOf(online.get())));
        menus.register("live", yaml("""
                rows: 1
                update-interval: 5
                items:
                  count:
                    material: PLAYER_HEAD
                    name: "Online: %online%"
                    slot: 0
                    update: true
                  still:
                    material: BOOK
                    name: "Static %online%"
                    slot: 1
                """));
        PlayerMock player = server.addPlayer();
        menus.open(player, "live");
        online.set(7);

        server.getScheduler().performTicks(6);

        assertThat(name(top(player).getItem(0))).isEqualTo("Online: 7");
        assertThat(name(top(player).getItem(1))).isEqualTo("Static 1");
    }

    @Test
    void refreshReevaluatesItemsAndClearsHiddenOnes() {
        menus.register("gate", yaml("""
                rows: 1
                click-cooldown: 0
                items:
                  button:
                    material: LEVER
                    slot: 0
                    actions: ["[refresh]"]
                  locked:
                    material: IRON_DOOR
                    name: "Level {player} {who}"
                    slots: [2, 3]
                    view-requirement: ["[level] 5"]
                """));
        PlayerMock player = server.addPlayer("Steve");
        player.setLevel(9);
        menus.get("gate").open(player, Map.of("who", "guest", "player", "ignored"));
        assertThat(name(top(player).getItem(2))).isEqualTo("Level Steve guest");
        assertThat(top(player).getItem(3)).isEqualTo(top(player).getItem(2));

        player.setLevel(1);
        click(player, 0);

        assertThat(top(player).getItem(0).getType()).isEqualTo(Material.LEVER);
        assertThat(top(player).getItem(2)).isNull();
        assertThat(top(player).getItem(3)).isNull();
    }

    @Test
    void folderLoadSkipsBrokenFiles() throws Exception {
        Path folder = plugin.getDataFolder().toPath().resolve("menus");
        Files.createDirectories(folder);
        Files.writeString(folder.resolve("good.yml"), "rows: 1\nitems:\n  a:\n    material: DIRT\n    slot: 0\n", StandardCharsets.UTF_8);
        Files.writeString(folder.resolve("bad.yml"), "rows: 1\nitems:\n  a:\n    material: DIRT\n    slot: 0\n    view-requirement:\n      - \"[nope] x\"\n",
                StandardCharsets.UTF_8);

        int loaded = menus.loadFolderAsync(folder).get(5, TimeUnit.SECONDS);

        assertThat(loaded).isEqualTo(1);
        assertThat(menus.get("good")).isNotNull();
        assertThat(menus.get("bad")).isNull();
    }

    private static Map<String, Object> yaml(String text) {
        return YamlReader.read(text);
    }

    private static Inventory top(PlayerMock player) {
        return player.getOpenInventory().getTopInventory();
    }

    private static String name(ItemStack item) {
        return ColorUtils.stripColor(item.getItemMeta().displayName());
    }

    private void click(PlayerMock player, int slot) {
        InventoryClickEvent event = new InventoryClickEvent(player.getOpenInventory(), InventoryType.SlotType.CONTAINER,
                slot, ClickType.LEFT, InventoryAction.PICKUP_ALL);
        server.getPluginManager().callEvent(event);
        server.getScheduler().performTicks(1);
    }

    @Test
    void pageButtonOutsideTheMenuFailsAtLoadTime() {
        Map<String, Object> warps = yaml("""
                rows: 1
                content:
                  provider: warps
                  slots: [0-2]
                  item: {material: ENDER_PEARL}
                  previous-page: {slot: 7, material: ARROW}
                  next-page: {slot: 53, material: ARROW}
                """);

        assertThatThrownBy(() -> menus.register("warps", warps))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("slot 53");
    }

    @Test
    void openMenuKeepsItsRowsWhenTheProviderListShrinks() {
        List<Map<String, String>> live = new ArrayList<>();
        for (int i = 0; i < 5; i++) {
            live.add(Map.of("name", "warp" + i));
        }
        menus.provider("warps", player -> live);
        menus.register("warps", yaml("""
                rows: 1
                click-cooldown: 0
                content:
                  provider: warps
                  slots: [0-2]
                  item: {material: ENDER_PEARL, name: "{name}"}
                  previous-page: {slot: 7, material: ARROW, name: Back}
                  next-page: {slot: 8, material: ARROW, name: Next}
                """));
        PlayerMock player = server.addPlayer();
        menus.open(player, "warps");
        live.clear();

        click(player, 8);

        assertThat(name(top(player).getItem(0))).isEqualTo("warp3");
    }
}
