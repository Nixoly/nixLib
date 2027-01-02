package dev.nixoly.nixlib.world;

import java.util.Map;

final class ChunkTable<V> {

    private static final ChunkTable<?> EMPTY = new ChunkTable<>(Map.of());

    private final long[] keys;
    private final Object[] values;
    private final int mask;
    private int size;

    ChunkTable(Map<Long, V> source) {
        this(source.size());
        source.forEach(this::put);
    }

    private ChunkTable(int expected) {
        int capacity = Integer.highestOneBit(Math.max(4, expected * 2 - 1)) << 1;
        this.keys = new long[capacity];
        this.values = new Object[capacity];
        this.mask = capacity - 1;
    }

    @SuppressWarnings("unchecked")
    static <V> ChunkTable<V> empty() {
        return (ChunkTable<V>) EMPTY;
    }

    @SuppressWarnings("unchecked")
    ChunkTable<V> copy(int room) {
        ChunkTable<V> copy = new ChunkTable<>(size + room);
        if (copy.mask == mask) {
            System.arraycopy(keys, 0, copy.keys, 0, keys.length);
            System.arraycopy(values, 0, copy.values, 0, values.length);
            copy.size = size;
            return copy;
        }
        for (int slot = 0; slot < values.length; slot++) {
            if (values[slot] != null) {
                copy.put(keys[slot], (V) values[slot]);
            }
        }
        return copy;
    }

    void put(long key, V value) {
        int slot = slot(key);
        while (values[slot] != null && keys[slot] != key) {
            slot = (slot + 1) & mask;
        }
        if (values[slot] == null) {
            size++;
        }
        keys[slot] = key;
        values[slot] = value;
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
