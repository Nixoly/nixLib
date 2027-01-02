package dev.nixoly.nixlib.collection;

import java.time.Duration;
import java.util.AbstractMap;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.BiConsumer;
import java.util.function.BiPredicate;
import java.util.function.Function;
import java.util.function.LongSupplier;
import java.util.function.UnaryOperator;

public final class ExpiringCache<K, V> {

    private static final long CACHE_TTL = -1L;

    private long writeTtlNanos;
    private final long accessTtlNanos;
    private final int maxSize;
    private final LongSupplier clock;
    private final BiConsumer<? super K, ? super V> onEvict;
    private final LinkedHashMap<K, Entry<V>> map;
    private long hits;
    private long misses;

    private ExpiringCache(Builder builder, LongSupplier clock, BiConsumer<? super K, ? super V> onEvict) {
        this.writeTtlNanos = builder.writeTtlNanos;
        this.accessTtlNanos = builder.accessTtlNanos;
        this.maxSize = builder.maxSize;
        this.clock = clock;
        this.onEvict = onEvict;
        this.map = new LinkedHashMap<>(16, 0.75F, true);
    }

    public static Builder builder() {
        return new Builder();
    }

    public V get(K key) {
        V expired;
        synchronized (this) {
            Entry<V> entry = map.get(key);
            if (entry == null) {
                misses++;
                return null;
            }
            long now = clock.getAsLong();
            if (!expired(entry, now)) {
                entry.accessedAt = now;
                hits++;
                return entry.value;
            }
            map.remove(key);
            misses++;
            expired = entry.value;
        }
        evicted(key, expired);
        return null;
    }

    public V computeIfAbsent(K key, Function<? super K, ? extends V> loader) {
        V cached = get(key);
        if (cached != null) {
            return cached;
        }
        V loaded = loader.apply(key);
        if (loaded == null) {
            return null;
        }
        V raced = putIfAbsent(key, loaded);
        return raced == null ? loaded : raced;
    }

    public void put(K key, V value) {
        store(key, value, CACHE_TTL, false);
    }

    public void put(K key, V value, Duration ttl) {
        store(key, value, Builder.positive(ttl), false);
    }

    public V putIfAbsent(K key, V value) {
        return store(key, value, CACHE_TTL, true);
    }

    /** Runs under the cache lock. {@code change} gets {@code null} for a missing entry and may return {@code null} to remove it. */
    public V compute(K key, UnaryOperator<V> change) {
        V expired = null;
        List<Map.Entry<K, V>> dropped = List.of();
        V next;
        synchronized (this) {
            long now = clock.getAsLong();
            Entry<V> current = map.get(key);
            if (current != null && expired(current, now)) {
                map.remove(key);
                expired = current.value;
                current = null;
            }
            next = change.apply(current == null ? null : current.value);
            if (next == null) {
                map.remove(key);
            } else {
                map.put(key, new Entry<>(next, now, CACHE_TTL));
                dropped = dropOld(now);
            }
        }
        if (expired != null) {
            evicted(key, expired);
        }
        dropped.forEach(entry -> evicted(entry.getKey(), entry.getValue()));
        return next;
    }

    /** Changes the lifetime for new and existing entries, counted from when they were written. Entries put with their own ttl keep it. */
    public synchronized void expireAfterWrite(Duration ttl) {
        writeTtlNanos = Builder.positive(ttl);
    }

    public synchronized V invalidate(K key) {
        Entry<V> removed = map.remove(key);
        return removed == null ? null : removed.value;
    }

    public synchronized int removeIf(BiPredicate<? super K, ? super V> filter) {
        int before = map.size();
        map.entrySet().removeIf(entry -> filter.test(entry.getKey(), entry.getValue().value));
        return before - map.size();
    }

    public synchronized void invalidateAll() {
        map.clear();
    }

    public int purge() {
        List<Map.Entry<K, V>> dropped = onEvict == null ? null : new ArrayList<>();
        int count = 0;
        synchronized (this) {
            long now = clock.getAsLong();
            Iterator<Map.Entry<K, Entry<V>>> all = map.entrySet().iterator();
            while (all.hasNext()) {
                Map.Entry<K, Entry<V>> entry = all.next();
                if (expired(entry.getValue(), now)) {
                    all.remove();
                    count++;
                    if (dropped != null) {
                        dropped.add(Map.entry(entry.getKey(), entry.getValue().value));
                    }
                }
            }
        }
        if (dropped != null) {
            dropped.forEach(entry -> onEvict.accept(entry.getKey(), entry.getValue()));
        }
        return count;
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

    private V store(K key, V value, long ttlNanos, boolean onlyIfAbsent) {
        Objects.requireNonNull(value, "value");
        V expired = null;
        List<Map.Entry<K, V>> dropped;
        synchronized (this) {
            long now = clock.getAsLong();
            Entry<V> current = map.get(key);
            if (current != null && expired(current, now)) {
                expired = current.value;
            } else if (current != null && onlyIfAbsent) {
                current.accessedAt = now;
                return current.value;
            }
            map.put(key, new Entry<>(value, now, ttlNanos));
            dropped = dropOld(now);
        }
        if (expired != null) {
            evicted(key, expired);
        }
        dropped.forEach(entry -> evicted(entry.getKey(), entry.getValue()));
        return null;
    }

    private List<Map.Entry<K, V>> dropOld(long now) {
        List<Map.Entry<K, V>> dropped = List.of();
        Iterator<Map.Entry<K, Entry<V>>> entries = map.entrySet().iterator();
        while (entries.hasNext()) {
            Map.Entry<K, Entry<V>> oldest = entries.next();
            if ((maxSize <= 0 || map.size() <= maxSize) && !expired(oldest.getValue(), now)) {
                break;
            }
            if (dropped.isEmpty()) {
                dropped = new ArrayList<>();
            }
            dropped.add(new AbstractMap.SimpleImmutableEntry<>(oldest.getKey(), oldest.getValue().value));
            entries.remove();
        }
        return dropped;
    }

    private void evicted(K key, V value) {
        if (onEvict != null) {
            onEvict.accept(key, value);
        }
    }

    private boolean expired(Entry<V> entry, long now) {
        long ttlNanos = entry.ttlNanos == CACHE_TTL ? writeTtlNanos : entry.ttlNanos;
        return (ttlNanos > 0L && now - entry.writtenAt >= ttlNanos)
                || (accessTtlNanos > 0L && now - entry.accessedAt >= accessTtlNanos);
    }

    private static final class Entry<V> {
        final V value;
        final long writtenAt;
        final long ttlNanos;
        long accessedAt;

        Entry(V value, long now, long ttlNanos) {
            this.value = value;
            this.writtenAt = now;
            this.accessedAt = now;
            this.ttlNanos = ttlNanos;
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
            return new ExpiringCache<>(this, System::nanoTime, null);
        }

        public <K, V> ExpiringCache<K, V> build(BiConsumer<? super K, ? super V> onEvict) {
            return new ExpiringCache<>(this, System::nanoTime, Objects.requireNonNull(onEvict, "onEvict"));
        }

        <K, V> ExpiringCache<K, V> build(LongSupplier clock) {
            return new ExpiringCache<>(this, clock, null);
        }

        <K, V> ExpiringCache<K, V> build(LongSupplier clock, BiConsumer<? super K, ? super V> onEvict) {
            return new ExpiringCache<>(this, clock, onEvict);
        }

        private static long positive(Duration ttl) {
            if (ttl.isNegative() || ttl.isZero()) {
                throw new IllegalArgumentException("ttl must be positive, got " + ttl);
            }
            return ttl.toNanos();
        }
    }
}
