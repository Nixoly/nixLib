package dev.nixoly.nixlib.utils;

import be.seeseemelk.mockbukkit.MockBukkit;
import be.seeseemelk.mockbukkit.MockPlugin;
import be.seeseemelk.mockbukkit.ServerMock;
import be.seeseemelk.mockbukkit.entity.PlayerMock;
import dev.nixoly.nixlib.NixLib;
import dev.nixoly.nixlib.config.yaml.YamlReader;
import dev.nixoly.nixlib.gui.Gui;
import dev.nixoly.nixlib.gui.GuiManager;
import dev.nixoly.nixlib.gui.PaperInventoryServerMock;
import dev.nixoly.nixlib.menu.ActionRegistry;
import dev.nixoly.nixlib.menu.MenuRegistry;
import dev.nixoly.nixlib.menu.RequirementRegistry;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.inventory.Inventory;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class SectionCodeTitleTest {

    private static final Component TITLE = Component.text("Öldürme Efektleri", NamedTextColor.BLACK);

    private ServerMock server;
    private MockPlugin plugin;

    @BeforeEach
    void setUp() {
        server = MockBukkit.mock(new PaperInventoryServerMock());
        plugin = MockBukkit.createMockPlugin("nixlib");
        NixLib.bootstrap(plugin);
        GuiManager.register(plugin);
    }

    @AfterEach
    void tearDown() {
        GuiManager.unregister();
        NixLib.shutdown();
        MockBukkit.unmock();
    }

    @Test
    void menuWithSectionCodesInItsTitleOpens() {
        PlayerMock player = server.addPlayer();

        new Gui("\u00a70Öldürme Efektleri", 1).open(player);

        assertThat(Gui.from(top(player)).title()).isEqualTo(TITLE);
    }

    @Test
    void configMenuWithSectionCodesOpens() {
        MenuRegistry menus = MenuRegistry.create(ActionRegistry.createDefault(plugin), RequirementRegistry.createDefault());
        menus.register("effects", YamlReader.read("""
                title: "\u00a70Öldürme Efektleri"
                rows: 1
                items:
                  flame:
                    material: BLAZE_POWDER
                    slot: 0
                    name: "\u00a7x\u00a7f\u00a7f\u00a78\u00a78\u00a70\u00a70Alev &7%50"
                """));
        PlayerMock player = server.addPlayer();

        assertThat(menus.open(player, "effects")).isTrue();

        assertThat(Gui.from(top(player)).title()).isEqualTo(TITLE);
        assertThat(ColorUtils.stripColor(top(player).getItem(0).getItemMeta().displayName())).isEqualTo("Alev %50");
    }

    private static Inventory top(PlayerMock player) {
        return player.getOpenInventory().getTopInventory();
    }
}
