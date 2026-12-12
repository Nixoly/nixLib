package dev.nixoly.nixlib.command;

import be.seeseemelk.mockbukkit.MockBukkit;
import be.seeseemelk.mockbukkit.ServerMock;
import be.seeseemelk.mockbukkit.entity.PlayerMock;
import dev.nixoly.nixlib.NixLib;
import dev.nixoly.nixlib.items.CustomItem;
import dev.nixoly.nixlib.items.CustomItems;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.enchantments.Enchantment;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ExtraArgumentsTest {

    private ServerMock server;
    private PlayerMock alex;
    private PlayerMock steve;
    private PlayerMock jeb;

    @BeforeEach
    void setUp() {
        server = MockBukkit.mock();
        NixLib.bootstrap(MockBukkit.createMockPlugin("nixlib"));
        World world = server.addSimpleWorld("world");
        alex = server.addPlayer("Alex");
        steve = server.addPlayer("Steve");
        jeb = server.addPlayer("Jeb");
        alex.teleport(new Location(world, 0, 64, 0));
        steve.teleport(new Location(world, 5, 64, 0));
        jeb.teleport(new Location(world, 50, 64, 0));
    }

    @AfterEach
    void tearDown() {
        CustomItems.unregisterAll();
        NixLib.shutdown();
        MockBukkit.unmock();
    }

    @Test
    void selectorsResolvePlayers() {
        CommandContext ctx = new CommandContext(alex, "x", new String[0]);
        ArgumentType<List<Player>> players = Args.players();

        assertThat(players.parse(ctx, "@a")).hasSize(3);
        assertThat(players.parse(ctx, "@s")).containsExactly(alex);
        assertThat(players.parse(new CommandContext(jeb, "x", new String[0]), "@p")).containsExactly(jeb);
        assertThat(players.parse(ctx, "Steve,jeb,Steve")).containsExactly(steve, jeb);
        assertThat(players.parse(ctx, "@r")).hasSize(1);
        assertThatThrownBy(() -> players.parse(ctx, "Steve,Nobody")).hasMessageContaining("Nobody");
        assertThatThrownBy(() -> players.parse(new CommandContext(server.getConsoleSender(), "x", new String[0]), "@s"))
                .isInstanceOf(ArgumentException.class);
        assertThat(players.suggest(ctx)).contains("@a", "Steve");
    }

    @Test
    void relativeCoordinatesUseTheSender() {
        CommandContext ctx = new CommandContext(steve, "x", new String[0]);

        assertThat(Args.coordinate(Args.Axis.X).parse(ctx, "~")).isEqualTo(5.0);
        assertThat(Args.coordinate(Args.Axis.Y).parse(ctx, "~-1.5")).isEqualTo(62.5);
        assertThat(Args.coordinate(Args.Axis.Z).parse(ctx, "12")).isEqualTo(12.0);
        assertThatThrownBy(() -> Args.coordinate(Args.Axis.X).parse(new CommandContext(server.getConsoleSender(), "x",
                new String[0]), "~2")).isInstanceOf(ArgumentException.class);
    }

    @Test
    void itemsEnchantmentsAndIds() {
        CustomItem wand = CustomItems.register(CustomItem.builder("wand").item(() -> new ItemStack(Material.STICK)).build());
        CommandContext ctx = new CommandContext(alex, "x", new String[0]);

        ItemStack custom = Args.item().parse(ctx, "wand");
        assertThat(CustomItems.of(custom)).isSameAs(wand);
        assertThat(Args.item().parse(ctx, "diamond_sword").getType()).isEqualTo(Material.DIAMOND_SWORD);
        assertThatThrownBy(() -> Args.item().parse(ctx, "air")).isInstanceOf(ArgumentException.class);
        assertThat(Args.customItem().parse(ctx, "WAND")).isSameAs(wand);
        assertThat(Args.enchantment().parse(ctx, "sharpness").getKey()).isEqualTo(Enchantment.DAMAGE_ALL.getKey());
        assertThat(Args.enchantment().parse(ctx, "minecraft:efficiency").getKey()).isEqualTo(Enchantment.DIG_SPEED.getKey());
        assertThatThrownBy(() -> Args.enchantment().parse(ctx, "speedy")).isInstanceOf(ArgumentException.class);
        UUID id = UUID.randomUUID();
        assertThat(Args.uuid().parse(ctx, id.toString())).isEqualTo(id);
        assertThat(Args.uuid().parse(ctx, id.toString().replace("-", ""))).isEqualTo(id);
        assertThatThrownBy(() -> Args.uuid().parse(ctx, "1-2-3-4-5")).isInstanceOf(ArgumentException.class);
    }
}
