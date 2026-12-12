package dev.nixoly.nixlib.gui;

import be.seeseemelk.mockbukkit.MockBukkit;
import be.seeseemelk.mockbukkit.MockPlugin;
import be.seeseemelk.mockbukkit.ServerMock;
import be.seeseemelk.mockbukkit.entity.PlayerMock;
import org.bukkit.event.inventory.ClickType;
import org.bukkit.event.inventory.InventoryAction;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryType;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class ConfirmGuiTest {

    private ServerMock server;
    private final List<String> answers = new ArrayList<>();

    @BeforeEach
    void setUp() {
        server = MockBukkit.mock(new PaperInventoryServerMock());
        MockPlugin plugin = MockBukkit.createMockPlugin("nixlib");
        GuiManager.register(plugin);
    }

    @AfterEach
    void tearDown() {
        GuiManager.unregister();
        MockBukkit.unmock();
    }

    @Test
    void yesRunsConfirmOnce() {
        PlayerMock player = server.addPlayer();
        confirm().open(player);

        click(player, 10);
        server.getScheduler().performTicks(2);

        assertThat(answers).containsExactly("yes");
    }

    @Test
    void closingCountsAsNo() {
        PlayerMock player = server.addPlayer();
        confirm().open(player);

        player.closeInventory();

        assertThat(answers).containsExactly("no");
    }

    private ConfirmGui.Builder confirm() {
        return ConfirmGui.builder().title("Delete home?")
                .onConfirm(p -> answers.add("yes"))
                .onDeny(p -> answers.add("no"));
    }

    private void click(PlayerMock player, int slot) {
        server.getPluginManager().callEvent(new InventoryClickEvent(player.getOpenInventory(), InventoryType.SlotType.CONTAINER,
                slot, ClickType.LEFT, InventoryAction.PICKUP_ALL));
    }
}
