package dev.nixoly.nixlib.utils;

import java.time.Duration;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;

public final class Cooldown<K> {

    private static final int PURGE_EVERY = 512;

    private final Map<K, Long> until = new ConcurrentHashMap<>();
    private final AtomicInteger writes = new AtomicInteger();

    private Cooldown() {
    }

    public static <K> Cooldown<K> create() {
        return new Cooldown<>();
    }

    public boolean active(K key) {
        Long end = until.get(key);
        if (end == null) {
            return false;
        }
        if (System.nanoTime() - end >= 0L) {
            until.remove(key, end);
            return false;
        }
        return true;
    }

    public void put(K key, Duration duration) {
        if (duration.isNegative() || duration.isZero()) {
            until.remove(key);
            return;
        }
        until.put(key, System.nanoTime() + duration.toNanos());
        maybePurge();
    }

    public boolean tryAcquire(K key, Duration duration) {
        if (duration.isNegative() || duration.isZero()) {
            return true;
        }
        long now = System.nanoTime();
        Long seen = until.get(key);
        if (seen != null && now - seen < 0L) {
            return false;
        }
        Long end = now + duration.toNanos();
        boolean acquired = until.compute(key, (ignored, current) -> current == null || now - current >= 0L ? end : current) == end;
        if (acquired) {
            maybePurge();
        }
        return acquired;
    }

    public long remainingMillis(K key) {
        Long end = until.get(key);
        if (end == null) {
            return 0L;
        }
        long left = end - System.nanoTime();
        return left <= 0L ? 0L : Math.max(1L, left / 1_000_000L);
    }

    public void remove(K key) {
        until.remove(key);
    }

    public void clear() {
        until.clear();
    }

    public int purge() {
        long now = System.nanoTime();
        int before = until.size();
        until.values().removeIf(end -> now - end >= 0L);
        return before - until.size();
    }

    private void maybePurge() {
        if (writes.incrementAndGet() % PURGE_EVERY == 0) {
            purge();
        }
    }

    public int size() {
        return until.size();
    }
}
