package dev.nixoly.nixlib.world;

import dev.nixoly.nixlib.events.Events;
import dev.nixoly.nixlib.events.Subscription;
import org.bukkit.Chunk;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.block.PistonMoveReaction;
import org.bukkit.event.Event;
import org.bukkit.event.EventPriority;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockBurnEvent;
import org.bukkit.event.block.BlockExplodeEvent;
import org.bukkit.event.block.BlockFadeEvent;
import org.bukkit.event.block.BlockFromToEvent;
import org.bukkit.event.block.BlockMultiPlaceEvent;
import org.bukkit.event.block.BlockPistonExtendEvent;
import org.bukkit.event.block.BlockPistonRetractEvent;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.entity.EntityChangeBlockEvent;
import org.bukkit.event.entity.EntityExplodeEvent;
import org.bukkit.event.world.ChunkUnloadEvent;
import org.bukkit.event.world.WorldUnloadEvent;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.Plugin;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Predicate;

public final class PlacedBlocks implements AutoCloseable {

    private static final int[] EMPTY = new int[0];

    private final NamespacedKey key;
    private final Map<ChunkId, int[]> loaded = new ConcurrentHashMap<>();
    private final List<Subscription> subscriptions = new ArrayList<>();
    private Predicate<Material> filter = material -> true;

    private PlacedBlocks(NamespacedKey key) {
        this.key = key;
    }

    public static PlacedBlocks track(Plugin plugin) {
        return new PlacedBlocks(new NamespacedKey(plugin, "placed_blocks"));
    }

    public PlacedBlocks only(Predicate<Material> filter) {
        this.filter = Objects.requireNonNull(filter, "filter");
        return this;
    }

    public synchronized PlacedBlocks start() {
        if (!subscriptions.isEmpty()) {
            return this;
        }
        subscriptions.add(Events.listen(BlockPlaceEvent.class).priority(EventPriority.MONITOR).ignoreCancelled()
                .handler(event -> {
                    if (event instanceof BlockMultiPlaceEvent multi) {
                        multi.getReplacedBlockStates().forEach(state -> mark(state.getBlock()));
                    } else if (!event.getBlockReplacedState().getType().isSolid()) {
                        mark(event.getBlockPlaced());
                    }
                }));
        subscriptions.add(Events.listen(BlockBreakEvent.class).priority(EventPriority.MONITOR).ignoreCancelled()
                .handler(event -> unmark(event.getBlock())));
        subscriptions.add(Events.listen(BlockBurnEvent.class).priority(EventPriority.MONITOR).ignoreCancelled()
                .handler(event -> unmark(event.getBlock())));
        subscriptions.add(Events.listen(BlockFadeEvent.class).priority(EventPriority.MONITOR).ignoreCancelled()
                .handler(event -> change(event.getBlock(), event.getNewState().getType())));
        subscriptions.add(Events.listen(BlockFromToEvent.class).priority(EventPriority.MONITOR).ignoreCancelled()
                .handler(event -> unmark(event.getToBlock())));
        subscriptions.add(Events.listen(EntityChangeBlockEvent.class).priority(EventPriority.MONITOR).ignoreCancelled()
                .handler(event -> change(event.getBlock(), event.getTo())));
        subscriptions.add(Events.listen(EntityExplodeEvent.class).priority(EventPriority.MONITOR).ignoreCancelled()
                .handler(event -> explode(event, event.blockList())));
        subscriptions.add(Events.listen(BlockExplodeEvent.class).priority(EventPriority.MONITOR).ignoreCancelled()
                .handler(event -> explode(event, event.blockList())));
        subscriptions.add(Events.listen(BlockPistonExtendEvent.class).priority(EventPriority.MONITOR).ignoreCancelled()
                .handler(event -> shift(event.getBlocks(), event.getDirection())));
        subscriptions.add(Events.listen(BlockPistonRetractEvent.class).priority(EventPriority.MONITOR).ignoreCancelled()
                .handler(event -> shift(event.getBlocks(), event.getDirection())));
        subscriptions.add(Events.listen(ChunkUnloadEvent.class).priority(EventPriority.MONITOR)
                .handler(event -> loaded.remove(ChunkId.of(event.getChunk()))));
        subscriptions.add(Events.listen(WorldUnloadEvent.class).priority(EventPriority.MONITOR).ignoreCancelled()
                .handler(event -> loaded.keySet().removeIf(id -> id.world().equals(event.getWorld().getUID()))));
        return this;
    }

    @Override
    public synchronized void close() {
        subscriptions.forEach(Subscription::close);
        subscriptions.clear();
        loaded.clear();
    }

    public boolean isPlaced(Block block) {
        return marked(marks(block), block);
    }

    public void mark(Block block) {
        if (filter.test(block.getType())) {
            markRaw(block);
        }
    }

    private void markRaw(Block block) {
        int[] marks = marks(block);
        int packed = pack(block);
        int at = Arrays.binarySearch(marks, packed);
        if (at >= 0) {
            return;
        }
        int insert = -at - 1;
        int[] next = new int[marks.length + 1];
        System.arraycopy(marks, 0, next, 0, insert);
        next[insert] = packed;
        System.arraycopy(marks, insert, next, insert + 1, marks.length - insert);
        store(block.getChunk(), next);
    }

    public void unmark(Block block) {
        if (isPlaced(block)) {
            unmarkIn(block.getChunk(), List.of(block));
        }
    }

    private void change(Block block, Material next) {
        if (next.isAir() || next == Material.WATER) {
            unmark(block);
        }
    }

    private void explode(Event explosion, List<Block> blocks) {
        if (destroysBlocks(explosion)) {
            unmarkAll(blocks);
        }
    }

    private static boolean destroysBlocks(Event explosion) {
        try {
            Object result = explosion.getClass().getMethod("getExplosionResult").invoke(explosion);
            return !result.toString().equals("TRIGGER_BLOCK");
        } catch (ReflectiveOperationException olderServer) {
            return true;
        }
    }

    private void unmarkAll(List<Block> blocks) {
        Map<ChunkId, List<Block>> byChunk = new HashMap<>();
        for (Block block : blocks) {
            if (isPlaced(block)) {
                byChunk.computeIfAbsent(ChunkId.of(block), id -> new ArrayList<>()).add(block);
            }
        }
        for (List<Block> gone : byChunk.values()) {
            unmarkIn(gone.get(0).getChunk(), gone);
        }
    }

    private void unmarkIn(Chunk chunk, List<Block> gone) {
        int[] removed = new int[gone.size()];
        for (int i = 0; i < removed.length; i++) {
            removed[i] = pack(gone.get(i));
        }
        Arrays.sort(removed);
        int[] marks = marks(chunk);
        int[] next = new int[marks.length];
        int kept = 0;
        for (int mark : marks) {
            if (Arrays.binarySearch(removed, mark) < 0) {
                next[kept++] = mark;
            }
        }
        store(chunk, Arrays.copyOf(next, kept));
    }

    public int count(Chunk chunk) {
        return marks(chunk).length;
    }

    private void shift(List<Block> blocks, BlockFace direction) {
        List<Block> moved = new ArrayList<>(blocks.size());
        for (Block block : blocks) {
            if (isPlaced(block)) {
                moved.add(block);
            }
        }
        unmarkAll(moved);
        for (Block block : moved) {
            if (block.getPistonMoveReaction() != PistonMoveReaction.BREAK) {
                markRaw(block.getRelative(direction));
            }
        }
    }

    private int[] marks(Block block) {
        int[] cached = loaded.get(ChunkId.of(block));
        return cached != null ? cached : marks(block.getChunk());
    }

    private int[] marks(Chunk chunk) {
        return loaded.computeIfAbsent(ChunkId.of(chunk), id -> {
            int[] stored = chunk.getPersistentDataContainer().get(key, PersistentDataType.INTEGER_ARRAY);
            return stored == null ? EMPTY : stored;
        });
    }

    private static boolean marked(int[] marks, Block block) {
        return marks.length > 0 && Arrays.binarySearch(marks, pack(block)) >= 0;
    }

    private void store(Chunk chunk, int[] marks) {
        loaded.put(ChunkId.of(chunk), marks);
        if (marks.length == 0) {
            chunk.getPersistentDataContainer().remove(key);
        } else {
            chunk.getPersistentDataContainer().set(key, PersistentDataType.INTEGER_ARRAY, marks);
        }
    }

    static int pack(Block block) {
        return ((block.getY() + 2048) << 8) | ((block.getX() & 15) << 4) | (block.getZ() & 15);
    }

    private record ChunkId(UUID world, long key) {
        static ChunkId of(Chunk chunk) {
            return of(chunk.getWorld(), chunk.getX(), chunk.getZ());
        }

        static ChunkId of(Block block) {
            return of(block.getWorld(), block.getX() >> 4, block.getZ() >> 4);
        }

        private static ChunkId of(World world, int x, int z) {
            return new ChunkId(world.getUID(), ((long) x << 32) | (z & 0xFFFFFFFFL));
        }
    }
}
