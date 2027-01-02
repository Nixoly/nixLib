package dev.nixoly.nixlib.world;

import org.bukkit.Location;
import org.bukkit.World;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Consumer;

public final class RegionIndex<T> {

    static final long LARGE_REGION_CHUNKS = 1024L;

    private final Object writeLock = new Object();
    private final List<Region<T>> regions = new ArrayList<>();
    private volatile Snapshot<T> snapshot = Snapshot.empty();

    public void add(Cuboid area, T value) {
        Objects.requireNonNull(area, "area");
        Objects.requireNonNull(value, "value");
        synchronized (writeLock) {
            Region<T> region = new Region<>(area, value);
            regions.add(region);
            snapshot = snapshot.with(region);
        }
    }

    public void addAll(Map<T, Cuboid> areas) {
        synchronized (writeLock) {
            areas.forEach((value, area) -> regions.add(new Region<>(Objects.requireNonNull(area, "area"), value)));
            rebuild();
        }
    }

    public boolean remove(T value) {
        synchronized (writeLock) {
            boolean removed = regions.removeIf(region -> region.value.equals(value));
            if (removed) {
                rebuild();
            }
            return removed;
        }
    }

    public void clear() {
        synchronized (writeLock) {
            regions.clear();
            snapshot = Snapshot.empty();
        }
    }

    public int size() {
        return snapshot.size;
    }

    public T first(Location location) {
        World world = location.getWorld();
        return world == null ? null : first(world.getName(), location.getBlockX(), location.getBlockY(), location.getBlockZ());
    }

    public T first(String world, int x, int y, int z) {
        WorldIndex<T> index = snapshot.worlds.get(world);
        if (index == null) {
            return null;
        }
        Region<T>[] bucket = index.chunks.get(chunkKey(x >> 4, z >> 4));
        if (bucket != null) {
            for (Region<T> region : bucket) {
                if (region.area.contains(x, y, z)) {
                    return region.value;
                }
            }
        }
        for (Region<T> region : index.large) {
            if (region.area.contains(x, y, z)) {
                return region.value;
            }
        }
        return null;
    }

    public void forEach(Location location, Consumer<T> action) {
        World world = location.getWorld();
        if (world != null) {
            forEach(world.getName(), location.getBlockX(), location.getBlockY(), location.getBlockZ(), action);
        }
    }

    public void forEach(String world, int x, int y, int z, Consumer<T> action) {
        WorldIndex<T> index = snapshot.worlds.get(world);
        if (index == null) {
            return;
        }
        Region<T>[] bucket = index.chunks.get(chunkKey(x >> 4, z >> 4));
        if (bucket != null) {
            for (Region<T> region : bucket) {
                if (region.area.contains(x, y, z)) {
                    action.accept(region.value);
                }
            }
        }
        for (Region<T> region : index.large) {
            if (region.area.contains(x, y, z)) {
                action.accept(region.value);
            }
        }
    }

    public List<T> at(Location location) {
        List<T> found = new ArrayList<>(2);
        forEach(location, found::add);
        return found;
    }

    public List<T> intersecting(Cuboid area) {
        List<T> found = new ArrayList<>();
        for (Region<T> region : snapshot.all) {
            if (region.area.intersects(area)) {
                found.add(region.value);
            }
        }
        return found;
    }

    static long chunkKey(int chunkX, int chunkZ) {
        return ((long) chunkX << 32) | (chunkZ & 0xFFFFFFFFL);
    }

    @SuppressWarnings("unchecked")
    private void rebuild() {
        Map<String, Map<Long, List<Region<T>>>> chunkLists = new HashMap<>();
        Map<String, List<Region<T>>> largeLists = new HashMap<>();
        for (Region<T> region : regions) {
            Cuboid area = region.area;
            if (area.chunkCount() > LARGE_REGION_CHUNKS) {
                largeLists.computeIfAbsent(area.world(), w -> new ArrayList<>()).add(region);
                continue;
            }
            Map<Long, List<Region<T>>> chunks = chunkLists.computeIfAbsent(area.world(), w -> new HashMap<>());
            for (int cx = area.minChunkX(); cx <= area.maxChunkX(); cx++) {
                for (int cz = area.minChunkZ(); cz <= area.maxChunkZ(); cz++) {
                    chunks.computeIfAbsent(chunkKey(cx, cz), k -> new ArrayList<>(1)).add(region);
                }
            }
        }
        Map<String, WorldIndex<T>> worlds = new HashMap<>();
        for (Region<T> region : regions) {
            String world = region.area.world();
            if (worlds.containsKey(world)) {
                continue;
            }
            Map<Long, Region<T>[]> chunks = new HashMap<>();
            Map<Long, List<Region<T>>> lists = chunkLists.get(world);
            if (lists != null) {
                lists.forEach((key, list) -> chunks.put(key, list.toArray(new Region[0])));
            }
            List<Region<T>> large = largeLists.getOrDefault(world, List.of());
            worlds.put(world, new WorldIndex<>(new ChunkTable<>(chunks), large.toArray(new Region[0])));
        }
        snapshot = new Snapshot<>(worlds, regions.toArray(new Region[0]), regions.size());
    }

    @SuppressWarnings("unchecked")
    private static <T> Region<T>[] append(Region<T>[] regions, Region<T> region) {
        if (regions == null) {
            return new Region[]{region};
        }
        Region<T>[] next = Arrays.copyOf(regions, regions.length + 1);
        next[regions.length] = region;
        return next;
    }

    private record Region<T>(Cuboid area, T value) {
    }

    private record WorldIndex<T>(ChunkTable<Region<T>[]> chunks, Region<T>[] large) {

        @SuppressWarnings("unchecked")
        static <T> WorldIndex<T> empty() {
            return new WorldIndex<>(ChunkTable.empty(), new Region[0]);
        }

        WorldIndex<T> with(Region<T> region) {
            Cuboid area = region.area;
            if (area.chunkCount() > LARGE_REGION_CHUNKS) {
                return new WorldIndex<>(chunks, append(large, region));
            }
            ChunkTable<Region<T>[]> next = chunks.copy((int) area.chunkCount());
            for (int cx = area.minChunkX(); cx <= area.maxChunkX(); cx++) {
                for (int cz = area.minChunkZ(); cz <= area.maxChunkZ(); cz++) {
                    long key = chunkKey(cx, cz);
                    next.put(key, append(next.get(key), region));
                }
            }
            return new WorldIndex<>(next, large);
        }
    }

    private record Snapshot<T>(Map<String, WorldIndex<T>> worlds, Region<T>[] all, int size) {

        @SuppressWarnings("unchecked")
        static <T> Snapshot<T> empty() {
            return new Snapshot<>(Map.of(), new Region[0], 0);
        }

        Snapshot<T> with(Region<T> region) {
            Map<String, WorldIndex<T>> next = new HashMap<>(worlds);
            WorldIndex<T> world = worlds.get(region.area.world());
            next.put(region.area.world(), (world == null ? WorldIndex.<T>empty() : world).with(region));
            return new Snapshot<>(next, append(all, region), size + 1);
        }
    }
}
