package dev.nixoly.nixlib.world;

import be.seeseemelk.mockbukkit.MockBukkit;
import be.seeseemelk.mockbukkit.ServerMock;
import be.seeseemelk.mockbukkit.entity.PlayerMock;
import dev.nixoly.nixlib.NixLib;
import be.seeseemelk.mockbukkit.MockPlugin;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockPistonExtendEvent;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.entity.EntityExplodeEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class PlacedBlocksTest {

    private ServerMock server;
    private MockPlugin plugin;
    private World world;
    private PlayerMock player;
    private PlacedBlocks placed;

    @BeforeEach
    void setUp() {
        server = MockBukkit.mock();
        plugin = MockBukkit.createMockPlugin("nixlib");
        NixLib.bootstrap(plugin);
        world = server.addSimpleWorld("world");
        player = server.addPlayer();
        placed = PlacedBlocks.track(plugin).only(material -> material != Material.DIRT).start();
    }

    @AfterEach
    void tearDown() {
        placed.close();
        NixLib.shutdown();
        MockBukkit.unmock();
    }

    @Test
    void placingMarksAndBreakingClears() {
        Block ore = place(3, 5, 7, Material.DIAMOND_ORE);
        Block dirt = place(4, 64, 7, Material.DIRT);
        Block natural = world.getBlockAt(5, 64, 7);

        assertThat(placed.isPlaced(ore)).isTrue();
        assertThat(placed.isPlaced(dirt)).isFalse();
        assertThat(placed.isPlaced(natural)).isFalse();

        server.getPluginManager().callEvent(new BlockBreakEvent(ore, player));
        assertThat(placed.isPlaced(ore)).isFalse();
        assertThat(placed.count(ore.getChunk())).isZero();
    }

    @Test
    void marksSurviveTheMemoryCache() {
        Block ore = place(17, 12, -3, Material.GOLD_ORE);
        placed.close();

        PlacedBlocks reopened = PlacedBlocks.track(plugin);
        assertThat(reopened.isPlaced(ore)).isTrue();
        assertThat(reopened.isPlaced(world.getBlockAt(17, 13, -3))).isFalse();
    }

    @Test
    void pistonsMoveMarksAndExplosionsClearThem() {
        Block first = place(0, 70, 0, Material.STONE);
        Block second = place(1, 70, 0, Material.STONE);
        Block piston = world.getBlockAt(-1, 70, 0);
        server.getPluginManager().callEvent(new BlockPistonExtendEvent(piston, List.of(first, second), BlockFace.EAST));

        assertThat(placed.isPlaced(first)).isFalse();
        assertThat(placed.isPlaced(second)).isTrue();
        Block third = world.getBlockAt(2, 70, 0);
        assertThat(placed.isPlaced(third)).isTrue();

        List<Block> blown = new ArrayList<>(List.of(second, third));
        server.getPluginManager().callEvent(new EntityExplodeEvent(player, third.getLocation(), blown, 1f));
        assertThat(placed.isPlaced(second)).isFalse();
        assertThat(placed.isPlaced(third)).isFalse();
    }

    private Block place(int x, int y, int z, Material type) {
        Block block = world.getBlockAt(x, y, z);
        block.setType(type);
        BlockPlaceEvent event = new BlockPlaceEvent(block, block.getState(), block.getRelative(BlockFace.DOWN),
                new ItemStack(type), player, true, EquipmentSlot.HAND);
        server.getPluginManager().callEvent(event);
        return block;
    }

    @Test
    void explosionsAcrossChunksKeepTheMarksTheyMissed() {
        List<Block> blown = new ArrayList<>();
        List<Block> safe = new ArrayList<>();
        for (int x = -20; x < 20; x++) {
            Block block = place(x, 64, -x, Material.STONE);
            (x % 3 == 0 ? blown : safe).add(block);
        }
        blown.add(world.getBlockAt(500, 64, 500));
        server.getPluginManager().callEvent(new EntityExplodeEvent(player, player.getLocation(), blown, 1f));
        placed.close();
        PlacedBlocks reopened = PlacedBlocks.track(plugin);

        assertThat(blown).noneMatch(reopened::isPlaced);
        assertThat(safe).allMatch(reopened::isPlaced);
    }
}
