package dev.nixoly.nixlib.world;

import java.util.Map;

final class ChunkTable<V> {

    private static final ChunkTable<?> EMPTY = new ChunkTable<>(Map.of());

    private final long[] keys;
    private final Object[] values;
    private final int mask;

    ChunkTable(Map<Long, V> source) {
        int capacity = Integer.highestOneBit(Math.max(4, source.size() * 2 - 1)) << 1;
        this.keys = new long[capacity];
        this.values = new Object[capacity];
        this.mask = capacity - 1;
        for (Map.Entry<Long, V> entry : source.entrySet()) {
            long key = entry.getKey();
            int slot = slot(key);
            while (values[slot] != null) {
                slot = (slot + 1) & mask;
            }
            keys[slot] = key;
            values[slot] = entry.getValue();
        }
    }

    @SuppressWarnings("unchecked")
    static <V> ChunkTable<V> empty() {
        return (ChunkTable<V>) EMPTY;
    }

    @SuppressWarnings("unchecked")
    V get(long key) {
        int slot = slot(key);
        Object value;
        while ((value = values[slot]) != null) {
            if (keys[slot] == key) {
                return (V) value;
            }
            slot = (slot + 1) & mask;
        }
        return null;
    }

    private int slot(long key) {
        long h = key * 0x9E3779B97F4A7C15L;
        return (int) (h ^ (h >>> 32)) & mask;
    }
}
