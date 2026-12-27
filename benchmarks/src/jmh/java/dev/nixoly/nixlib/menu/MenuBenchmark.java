package dev.nixoly.nixlib.menu;

import be.seeseemelk.mockbukkit.MockBukkit;
import be.seeseemelk.mockbukkit.MockPlugin;
import be.seeseemelk.mockbukkit.ServerMock;
import be.seeseemelk.mockbukkit.entity.PlayerMock;
import be.seeseemelk.mockbukkit.inventory.ChestInventoryMock;
import be.seeseemelk.mockbukkit.inventory.InventoryMock;
import dev.nixoly.nixlib.NixLib;
import dev.nixoly.nixlib.config.yaml.YamlReader;
import net.kyori.adventure.text.Component;
import org.bukkit.inventory.InventoryHolder;
import org.openjdk.jmh.annotations.Benchmark;
import org.openjdk.jmh.annotations.BenchmarkMode;
import org.openjdk.jmh.annotations.Mode;
import org.openjdk.jmh.annotations.OutputTimeUnit;
import org.openjdk.jmh.annotations.Scope;
import org.openjdk.jmh.annotations.Setup;
import org.openjdk.jmh.annotations.State;
import org.openjdk.jmh.annotations.TearDown;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;

@State(Scope.Benchmark)
@BenchmarkMode(Mode.AverageTime)
@OutputTimeUnit(TimeUnit.NANOSECONDS)
public class MenuBenchmark {

    private static final String SHOP = """
            title: "&8Shop for {player}"
            rows: 6
            items:
              filler:
                material: GRAY_STAINED_GLASS_PANE
                name: " "
                slots: [0-9, 17, 18, 26, 27, 35, 36, 44-53]
                priority: 9
              sword:
                material: DIAMOND_SWORD
                name: "&bSword of {player}"
                lore:
                  - "&7Balance: &e%balance%"
                  - ""
                  - "&aClick to buy"
                slot: 20
                update: true
                view-requirement:
                  - "[level] 0"
                actions:
                  - "[console] give {player} diamond_sword"
                  - "[message] &aBought a sword for &e%balance%"
              axe:
                material: DIAMOND_AXE
                name: "&bAxe"
                lore: ["&7Balance: &e%balance%", "&aClick to buy"]
                slot: 22
                update: true
              info:
                material: BOOK
                name: "&eHelp"
                lore: ["&7Ask the staff", "&7or read the wiki"]
                slot: 24
            """;

    private static final String WARPS = """
            rows: 6
            content:
              provider: warps
              slots: [0-44]
              item:
                material: ENDER_PEARL
                name: "&e{name}"
                lore: ["&7World: &f{world}", "&7Visits: &f{visits}"]
                actions: ["[player] warp {name}"]
              previous-page: {slot: 45, material: ARROW, name: "&7Back"}
              next-page: {slot: 53, material: ARROW, name: "&7Next"}
            """;

    private MenuRegistry menus;
    private ActionContext context;
    private ClickActions actions;
    private Requirements requirements;
    private MenuView shop;
    private MenuView warps;

    @Setup
    public void setUp() {
        ServerMock server = MockBukkit.mock(new ServerMock() {
            @Override
            public InventoryMock createInventory(InventoryHolder owner, int size, Component title) {
                return new ChestInventoryMock(owner, size);
            }
        });
        MockPlugin plugin = MockBukkit.createMockPlugin("bench");
        NixLib.bootstrap(plugin);
        PlayerMock player = server.addPlayer("Steve");
        player.setLevel(30);
        ActionRegistry registry = ActionRegistry.createDefault(plugin).register("record", (ctx, arg) -> {
        });
        menus = MenuRegistry.create(registry, RequirementRegistry.createDefault())
                .placeholders((who, text) -> text.replace("%balance%", "1,250").replace("%level%", "30"));
        List<Map<String, String>> rows = new ArrayList<>();
        for (int i = 0; i < 300; i++) {
            rows.add(Map.of("name", "warp" + i, "world", "world_nether", "visits", String.valueOf(i * 7)));
        }
        menus.provider("warps", who -> rows);
        shop = view(menus.register("shop", YamlReader.read(SHOP)), player);
        warps = view(menus.register("warps", YamlReader.read(WARPS)), player);
        context = ActionContext.of(player, shop.placeholders());
        actions = ClickActions.parse(Map.of("all", List.of("[record] hello {player}", "[record] %balance%", "[meta] add Shop:Clicks int 1")));
        requirements = Requirements.parse(List.of("[level] 10", "[compare] %balance% >= 1000", "[permission] minecraft.command.me"),
                menus.requirements());
    }

    private static MenuView view(ConfigMenu menu, PlayerMock player) {
        MenuView view = new MenuView(menu, player, Map.of("player", "Steve", "tier", "gold"));
        view.render();
        return view;
    }

    @TearDown
    public void tearDown() {
        NixLib.shutdown();
        MockBukkit.unmock();
    }

    @Benchmark
    public void renderShop() {
        shop.render();
    }

    @Benchmark
    public void updateShop() {
        shop.update();
    }

    @Benchmark
    public void renderPagedWarps() {
        warps.render();
    }

    @Benchmark
    public void runClickActions() {
        actions.dispatch(menus.actions(), context);
    }

    @Benchmark
    public boolean checkRequirements() {
        return requirements.test(context);
    }
}
