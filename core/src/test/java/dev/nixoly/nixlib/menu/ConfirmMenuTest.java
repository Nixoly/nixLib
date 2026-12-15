package dev.nixoly.nixlib.menu;

import be.seeseemelk.mockbukkit.MockBukkit;
import be.seeseemelk.mockbukkit.MockPlugin;
import be.seeseemelk.mockbukkit.ServerMock;
import be.seeseemelk.mockbukkit.entity.PlayerMock;
import dev.nixoly.nixlib.gui.ConfirmGui;
import dev.nixoly.nixlib.gui.Gui;
import dev.nixoly.nixlib.gui.GuiManager;
import org.bukkit.Material;
import org.bukkit.event.inventory.ClickType;
import org.bukkit.event.inventory.InventoryAction;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryType;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class ConfirmMenuTest {

    private final List<String> log = new ArrayList<>();
    private ServerMock server;
    private ActionRegistry actions;

    @BeforeEach
    void setUp() {
        server = MockBukkit.mock();
        MockPlugin plugin = MockBukkit.createMockPlugin("nixlib");
        GuiManager.register(plugin);
        actions = ActionRegistry.createDefault(plugin).register("note", (ctx, arg) -> log.add(arg));
    }

    @AfterEach
    void tearDown() {
        GuiManager.unregister();
        MockBukkit.unmock();
    }

    @Test
    void buttonsRunTheirConfiguredActionsAndAnswerOnce() {
        Gui gui = open(Map.of("slots", List.of(0, 1), "material", "LIME_WOOL", "name", "%action%",
                "actions", Map.of("all-click", List.of("[note] %action%", "[confirm]"))), true);
        click(gui, 1);
        click(gui, 0);

        assertThat(log).containsExactly("reset", "yes", "reset");
        assertThat(gui.inventory().getItem(8).getType()).isEqualTo(Material.GRAY_STAINED_GLASS_PANE);
        assertThat(gui.inventory().getItem(5)).isNull();
    }

    @Test
    void buttonsWithoutActionsAnswerDirectly() {
        Gui gui = open(Map.of("slots", "0-2", "material", "LIME_WOOL"), true);
        click(gui, 2);

        assertThat(log).containsExactly("yes");
    }

    @Test
    void actionsWithoutATokenDoNotAnswer() {
        Gui gui = open(Map.of("slots", List.of(0, 99), "material", "LIME_WOOL", "actions", List.of("[note] only")), false);
        click(gui, 0);

        assertThat(log).isEmpty();
    }

    private Gui open(Map<String, Object> confirm, boolean validSlots) {
        Map<String, Object> config = Map.of(
                "rows", 1,
                "confirm", confirm,
                "filler", Map.of("material", "GRAY_STAINED_GLASS_PANE", "slots", List.of(7, 8)));
        ConfirmGui.Builder builder = ConfirmMenu.from(config, actions, text -> text.replace("%action%", "reset"))
                .closeOnAnswer(false)
                .onConfirm(player -> log.add("yes"))
                .onDeny(player -> log.add("no"));
        Gui gui = builder.build();
        assertThat(gui.inventory().getItem(0) != null).isEqualTo(validSlots);
        return gui;
    }

    private void click(Gui gui, int slot) {
        PlayerMock player = server.addPlayer();
        gui.open(player);
        server.getPluginManager().callEvent(new InventoryClickEvent(player.getOpenInventory(), InventoryType.SlotType.CONTAINER,
                slot, ClickType.LEFT, InventoryAction.PICKUP_ALL));
    }
}
