package dev.nixoly.nixlib.world;

import dev.nixoly.nixlib.events.Events;
import dev.nixoly.nixlib.events.Subscription;
import org.bukkit.Chunk;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.event.EventPriority;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockBurnEvent;
import org.bukkit.event.block.BlockExplodeEvent;
import org.bukkit.event.block.BlockFadeEvent;
import org.bukkit.event.block.BlockFromToEvent;
import org.bukkit.event.block.BlockPistonExtendEvent;
import org.bukkit.event.block.BlockPistonRetractEvent;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.entity.EntityChangeBlockEvent;
import org.bukkit.event.entity.EntityExplodeEvent;
import org.bukkit.event.world.ChunkUnloadEvent;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.Plugin;

import java.util.ArrayList;
import java.util.Arrays;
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
                .handler(event -> mark(event.getBlockPlaced())));
        subscriptions.add(Events.listen(BlockBreakEvent.class).priority(EventPriority.MONITOR).ignoreCancelled()
                .handler(event -> unmark(event.getBlock())));
        subscriptions.add(Events.listen(BlockBurnEvent.class).priority(EventPriority.MONITOR).ignoreCancelled()
                .handler(event -> unmark(event.getBlock())));
        subscriptions.add(Events.listen(BlockFadeEvent.class).priority(EventPriority.MONITOR).ignoreCancelled()
                .handler(event -> unmark(event.getBlock())));
        subscriptions.add(Events.listen(BlockFromToEvent.class).priority(EventPriority.MONITOR).ignoreCancelled()
                .handler(event -> unmark(event.getToBlock())));
        subscriptions.add(Events.listen(EntityChangeBlockEvent.class).priority(EventPriority.MONITOR).ignoreCancelled()
                .handler(event -> unmark(event.getBlock())));
        subscriptions.add(Events.listen(EntityExplodeEvent.class).priority(EventPriority.MONITOR).ignoreCancelled()
                .handler(event -> event.blockList().forEach(this::unmark)));
        subscriptions.add(Events.listen(BlockExplodeEvent.class).priority(EventPriority.MONITOR).ignoreCancelled()
                .handler(event -> event.blockList().forEach(this::unmark)));
        subscriptions.add(Events.listen(BlockPistonExtendEvent.class).priority(EventPriority.MONITOR).ignoreCancelled()
                .handler(event -> shift(event.getBlocks(), event.getDirection())));
        subscriptions.add(Events.listen(BlockPistonRetractEvent.class).priority(EventPriority.MONITOR).ignoreCancelled()
                .handler(event -> shift(event.getBlocks(), event.getDirection())));
        subscriptions.add(Events.listen(ChunkUnloadEvent.class).priority(EventPriority.MONITOR)
                .handler(event -> loaded.remove(ChunkId.of(event.getChunk()))));
        return this;
    }

    @Override
    public synchronized void close() {
        subscriptions.forEach(Subscription::close);
        subscriptions.clear();
        loaded.clear();
    }

    public boolean isPlaced(Block block) {
        int[] marks = marks(block.getChunk());
        return marks.length > 0 && Arrays.binarySearch(marks, pack(block)) >= 0;
    }

    public void mark(Block block) {
        if (filter.test(block.getType())) {
            markRaw(block);
        }
    }

    private void markRaw(Block block) {
        Chunk chunk = block.getChunk();
        int[] marks = marks(chunk);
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
        store(chunk, next);
    }

    public void unmark(Block block) {
        Chunk chunk = block.getChunk();
        int[] marks = marks(chunk);
        if (marks.length == 0) {
            return;
        }
        int at = Arrays.binarySearch(marks, pack(block));
        if (at < 0) {
            return;
        }
        int[] next = new int[marks.length - 1];
        System.arraycopy(marks, 0, next, 0, at);
        System.arraycopy(marks, at + 1, next, at, marks.length - at - 1);
        store(chunk, next);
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
        for (Block block : moved) {
            unmark(block);
        }
        for (Block block : moved) {
            markRaw(block.getRelative(direction));
        }
    }

    private int[] marks(Chunk chunk) {
        ChunkId id = ChunkId.of(chunk);
        int[] cached = loaded.get(id);
        if (cached != null) {
            return cached;
        }
        int[] stored = chunk.getPersistentDataContainer().get(key, PersistentDataType.INTEGER_ARRAY);
        int[] marks = stored == null ? EMPTY : stored;
        loaded.put(id, marks);
        return marks;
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
            return new ChunkId(chunk.getWorld().getUID(), ((long) chunk.getX() << 32) | (chunk.getZ() & 0xFFFFFFFFL));
        }
    }
}
