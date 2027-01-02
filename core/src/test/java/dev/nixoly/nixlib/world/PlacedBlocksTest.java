package dev.nixoly.nixlib.world;

import be.seeseemelk.mockbukkit.MockBukkit;
import be.seeseemelk.mockbukkit.ServerMock;
import be.seeseemelk.mockbukkit.block.BlockMock;
import be.seeseemelk.mockbukkit.entity.PlayerMock;
import dev.nixoly.nixlib.NixLib;
import be.seeseemelk.mockbukkit.MockPlugin;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.block.BlockState;
import org.bukkit.block.PistonMoveReaction;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockFadeEvent;
import org.bukkit.event.block.BlockMultiPlaceEvent;
import org.bukkit.event.block.BlockPistonExtendEvent;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.entity.EntityChangeBlockEvent;
import org.bukkit.event.entity.EntityExplodeEvent;
import org.bukkit.event.world.WorldUnloadEvent;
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
        List<Block> pushed = List.of(reacting(first, PistonMoveReaction.MOVE), reacting(second, PistonMoveReaction.MOVE));
        server.getPluginManager().callEvent(new BlockPistonExtendEvent(piston, pushed, BlockFace.EAST));

        assertThat(placed.isPlaced(first)).isFalse();
        assertThat(placed.isPlaced(second)).isTrue();
        Block third = world.getBlockAt(2, 70, 0);
        assertThat(placed.isPlaced(third)).isTrue();

        List<Block> blown = new ArrayList<>(List.of(second, third));
        server.getPluginManager().callEvent(new EntityExplodeEvent(player, third.getLocation(), blown, 1f));
        assertThat(placed.isPlaced(second)).isFalse();
        assertThat(placed.isPlaced(third)).isFalse();
    }

    @Test
    void aBlockBrokenByAPistonDoesNotMarkTheOneBehindIt() {
        Block pumpkin = place(0, 70, 0, Material.PUMPKIN);
        Block piston = world.getBlockAt(-1, 70, 0);
        List<Block> broken = List.of(reacting(pumpkin, PistonMoveReaction.BREAK));
        server.getPluginManager().callEvent(new BlockPistonExtendEvent(piston, broken, BlockFace.EAST));

        assertThat(placed.isPlaced(pumpkin)).isFalse();
        assertThat(placed.isPlaced(world.getBlockAt(1, 70, 0))).isFalse();
    }

    @Test
    void bothHalvesOfATallPlantArePlaced() {
        Block lower = world.getBlockAt(2, 64, 2);
        Block upper = world.getBlockAt(2, 65, 2);
        lower.setType(Material.SUNFLOWER);
        upper.setType(Material.SUNFLOWER);
        server.getPluginManager().callEvent(new BlockMultiPlaceEvent(List.of(lower.getState(), upper.getState()),
                lower.getRelative(BlockFace.DOWN), new ItemStack(Material.SUNFLOWER), player, true, EquipmentSlot.HAND));

        assertThat(placed.isPlaced(lower)).isTrue();
        assertThat(placed.isPlaced(upper)).isTrue();
    }

    @Test
    void strippingALogIsNotPlacingIt() {
        Block natural = world.getBlockAt(3, 66, 3);
        natural.setType(Material.OAK_LOG);
        Block own = place(4, 66, 3, Material.OAK_LOG);

        place(3, 66, 3, Material.STRIPPED_OAK_LOG);
        place(4, 66, 3, Material.STRIPPED_OAK_LOG);

        assertThat(placed.isPlaced(natural)).isFalse();
        assertThat(placed.isPlaced(own)).isTrue();
    }

    @Test
    void redstoneOreThatLightsUpAndFadesStaysPlaced() {
        Block ore = place(1, 30, 1, Material.REDSTONE_ORE);
        server.getPluginManager().callEvent(new EntityChangeBlockEvent(player, ore, Material.REDSTONE_ORE.createBlockData()));
        assertThat(placed.isPlaced(ore)).isTrue();

        server.getPluginManager().callEvent(new BlockFadeEvent(ore, ore.getState()));
        assertThat(placed.isPlaced(ore)).isTrue();
    }

    @Test
    void blocksThatFallOrMeltAreGone() {
        Block sand = place(1, 80, 1, Material.SAND);
        server.getPluginManager().callEvent(new EntityChangeBlockEvent(player, sand, Material.AIR.createBlockData()));
        assertThat(placed.isPlaced(sand)).isFalse();

        Block ice = place(1, 80, 2, Material.ICE);
        server.getPluginManager().callEvent(new BlockFadeEvent(ice, new BlockMock(Material.WATER, ice.getLocation()).getState()));
        assertThat(placed.isPlaced(ice)).isFalse();
    }

    @Test
    void windChargesDestroyNothing() {
        Block ore = place(1, 30, 1, Material.DIAMOND_ORE);
        server.getPluginManager().callEvent(new WindChargeEvent(player, ore.getLocation(), new ArrayList<>(List.of(ore))));

        assertThat(placed.isPlaced(ore)).isTrue();
    }

    @Test
    void aWorldLoadedAgainStartsFromWhatWasSaved() {
        Block ore = place(1, 30, 1, Material.DIAMOND_ORE);
        server.getPluginManager().callEvent(new WorldUnloadEvent(world));
        ore.getChunk().getPersistentDataContainer().remove(new NamespacedKey(plugin, "placed_blocks"));

        assertThat(placed.isPlaced(ore)).isFalse();
    }

    private static Block reacting(Block block, PistonMoveReaction reaction) {
        return new BlockMock(block.getType(), block.getLocation()) {
            @Override
            public PistonMoveReaction getPistonMoveReaction() {
                return reaction;
            }
        };
    }

    public enum ExplosionResult {
        TRIGGER_BLOCK
    }

    public static final class WindChargeEvent extends EntityExplodeEvent {

        WindChargeEvent(PlayerMock player, Location location, List<Block> blocks) {
            super(player, location, blocks, 1f);
        }

        public ExplosionResult getExplosionResult() {
            return ExplosionResult.TRIGGER_BLOCK;
        }
    }

    private Block place(int x, int y, int z, Material type) {
        Block block = world.getBlockAt(x, y, z);
        BlockState replaced = new BlockMock(block.getType(), block.getLocation()).getState();
        block.setType(type);
        BlockPlaceEvent event = new BlockPlaceEvent(block, replaced, block.getRelative(BlockFace.DOWN),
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
