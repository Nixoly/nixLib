package dev.nixoly.nixlib.collection;

import java.time.Duration;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.function.Function;
import java.util.function.LongSupplier;

public final class ExpiringCache<K, V> {

    private final long writeTtlNanos;
    private final long accessTtlNanos;
    private final int maxSize;
    private final LongSupplier clock;
    private final LinkedHashMap<K, Entry<V>> map;
    private long hits;
    private long misses;

    private ExpiringCache(Builder builder, LongSupplier clock) {
        this.writeTtlNanos = builder.writeTtlNanos;
        this.accessTtlNanos = builder.accessTtlNanos;
        this.maxSize = builder.maxSize;
        this.clock = clock;
        this.map = new LinkedHashMap<>(16, 0.75F, true);
    }

    public static Builder builder() {
        return new Builder();
    }

    public synchronized V get(K key) {
        Entry<V> entry = map.get(key);
        long now = clock.getAsLong();
        if (entry == null || expired(entry, now)) {
            if (entry != null) {
                map.remove(key);
            }
            misses++;
            return null;
        }
        entry.accessedAt = now;
        hits++;
        return entry.value;
    }

    public V computeIfAbsent(K key, Function<? super K, ? extends V> loader) {
        V cached = get(key);
        if (cached != null) {
            return cached;
        }
        V loaded = loader.apply(key);
        if (loaded != null) {
            put(key, loaded);
        }
        return loaded;
    }

    public synchronized void put(K key, V value) {
        Objects.requireNonNull(value, "value");
        long now = clock.getAsLong();
        map.put(key, new Entry<>(value, now));
        if (maxSize > 0 && map.size() > maxSize) {
            Iterator<Map.Entry<K, Entry<V>>> eldest = map.entrySet().iterator();
            while (map.size() > maxSize && eldest.hasNext()) {
                eldest.next();
                eldest.remove();
            }
        }
    }

    public synchronized V invalidate(K key) {
        Entry<V> removed = map.remove(key);
        return removed == null ? null : removed.value;
    }

    public synchronized void invalidateAll() {
        map.clear();
    }

    public synchronized int purge() {
        long now = clock.getAsLong();
        int before = map.size();
        map.values().removeIf(entry -> expired(entry, now));
        return before - map.size();
    }

    public synchronized int size() {
        return map.size();
    }

    public synchronized long hits() {
        return hits;
    }

    public synchronized long misses() {
        return misses;
    }

    private boolean expired(Entry<V> entry, long now) {
        return (writeTtlNanos > 0L && now - entry.writtenAt >= writeTtlNanos)
                || (accessTtlNanos > 0L && now - entry.accessedAt >= accessTtlNanos);
    }

    private static final class Entry<V> {
        final V value;
        final long writtenAt;
        long accessedAt;

        Entry(V value, long now) {
            this.value = value;
            this.writtenAt = now;
            this.accessedAt = now;
        }
    }

    public static final class Builder {

        private long writeTtlNanos;
        private long accessTtlNanos;
        private int maxSize;

        private Builder() {
        }

        public Builder expireAfterWrite(Duration ttl) {
            this.writeTtlNanos = positive(ttl);
            return this;
        }

        public Builder expireAfterAccess(Duration ttl) {
            this.accessTtlNanos = positive(ttl);
            return this;
        }

        public Builder maxSize(int maxSize) {
            if (maxSize < 1) {
                throw new IllegalArgumentException("maxSize must be at least 1, got " + maxSize);
            }
            this.maxSize = maxSize;
            return this;
        }

        public <K, V> ExpiringCache<K, V> build() {
            return new ExpiringCache<>(this, System::nanoTime);
        }

        <K, V> ExpiringCache<K, V> build(LongSupplier clock) {
            return new ExpiringCache<>(this, clock);
        }

        private static long positive(Duration ttl) {
            if (ttl.isNegative() || ttl.isZero()) {
                throw new IllegalArgumentException("ttl must be positive, got " + ttl);
            }
            return ttl.toNanos();
        }
    }
}
