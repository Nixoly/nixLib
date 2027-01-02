package dev.nixoly.nixlib.collection;

import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

import static org.assertj.core.api.Assertions.assertThat;

class ExpiringCacheTest {

    private final AtomicLong now = new AtomicLong();

    @Test
    void entriesExpireAfterWrite() {
        ExpiringCache<String, Integer> cache = ExpiringCache.builder()
                .expireAfterWrite(Duration.ofSeconds(10))
                .build(now::get);
        cache.put("a", 1);

        now.addAndGet(Duration.ofSeconds(9).toNanos());
        assertThat(cache.get("a")).isEqualTo(1);
        now.addAndGet(Duration.ofSeconds(1).toNanos());
        assertThat(cache.get("a")).isNull();
        assertThat(cache.size()).isZero();
    }

    @Test
    void readsKeepAccessEntriesAlive() {
        ExpiringCache<String, Integer> cache = ExpiringCache.builder()
                .expireAfterAccess(Duration.ofSeconds(5))
                .build(now::get);
        cache.put("a", 1);

        for (int i = 0; i < 4; i++) {
            now.addAndGet(Duration.ofSeconds(4).toNanos());
            assertThat(cache.get("a")).isEqualTo(1);
        }
        now.addAndGet(Duration.ofSeconds(5).toNanos());
        assertThat(cache.get("a")).isNull();
    }

    @Test
    void evictsLeastRecentlyUsedPastMaxSize() {
        ExpiringCache<String, Integer> cache = ExpiringCache.builder().maxSize(2).build(now::get);
        cache.put("a", 1);
        cache.put("b", 2);
        cache.get("a");
        cache.put("c", 3);

        assertThat(cache.get("a")).isEqualTo(1);
        assertThat(cache.get("b")).isNull();
        assertThat(cache.get("c")).isEqualTo(3);
    }

    @Test
    void computeLoadsOnceUntilExpiry() {
        AtomicInteger loads = new AtomicInteger();
        ExpiringCache<String, String> cache = ExpiringCache.builder()
                .expireAfterWrite(Duration.ofMinutes(1))
                .build(now::get);

        cache.computeIfAbsent("k", k -> "v" + loads.incrementAndGet());
        cache.computeIfAbsent("k", k -> "v" + loads.incrementAndGet());

        assertThat(cache.get("k")).isEqualTo("v1");
        assertThat(loads).hasValue(1);
        assertThat(cache.hits()).isEqualTo(2);
    }

    @Test
    void purgeDropsExpiredEntries() {
        ExpiringCache<String, Integer> cache = ExpiringCache.builder()
                .expireAfterWrite(Duration.ofSeconds(1))
                .build(now::get);
        cache.put("a", 1);
        cache.put("b", 2);
        now.addAndGet(Duration.ofSeconds(2).toNanos());

        assertThat(cache.purge()).isEqualTo(2);
    }

    @Test
    void putIfAbsentClaimsAKeyUntilItExpires() {
        ExpiringCache<String, Integer> cache = ExpiringCache.builder()
                .expireAfterWrite(Duration.ofSeconds(30))
                .build(now::get);

        assertThat(cache.putIfAbsent("ban", 1)).isNull();
        assertThat(cache.putIfAbsent("ban", 2)).isEqualTo(1);
        now.addAndGet(Duration.ofSeconds(30).toNanos());
        assertThat(cache.putIfAbsent("ban", 3)).isNull();
        assertThat(cache.get("ban")).isEqualTo(3);
    }

    @Test
    void entriesCanHaveTheirOwnLifetime() {
        ExpiringCache<String, Integer> cache = ExpiringCache.builder()
                .expireAfterWrite(Duration.ofSeconds(1))
                .build(now::get);
        cache.put("short", 1);
        cache.put("long", 2, Duration.ofSeconds(10));
        now.addAndGet(Duration.ofSeconds(5).toNanos());

        assertThat(cache.get("short")).isNull();
        assertThat(cache.get("long")).isEqualTo(2);
    }

    @Test
    void removeIfSeesKeysAndValues() {
        ExpiringCache<String, Integer> cache = ExpiringCache.builder().build(now::get);
        cache.put("a", 1);
        cache.put("b", 2);

        assertThat(cache.removeIf((key, value) -> key.equals("a") || value == 5)).isEqualTo(1);
        assertThat(cache.get("b")).isEqualTo(2);
    }

    @Test
    void evictionListenerSkipsExplicitRemovals() {
        List<String> evicted = new ArrayList<>();
        ExpiringCache<String, Integer> cache = ExpiringCache.builder()
                .expireAfterWrite(Duration.ofSeconds(1))
                .maxSize(2)
                .build(now::get, (String key, Integer value) -> evicted.add(key + value));
        cache.put("a", 1);
        cache.put("b", 2);
        cache.put("c", 3);
        cache.invalidate("b");
        now.addAndGet(Duration.ofSeconds(1).toNanos());
        cache.get("c");

        assertThat(evicted).containsExactly("a1", "c3");
    }

    @Test
    void expiredEntriesLeaveWithTheNextPut() {
        List<String> evicted = new ArrayList<>();
        ExpiringCache<String, Integer> cache = ExpiringCache.builder()
                .expireAfterWrite(Duration.ofSeconds(10))
                .build(now::get, (key, value) -> evicted.add(key + value));
        cache.put("a", 1);
        cache.put("b", 2);
        now.addAndGet(Duration.ofSeconds(5).toNanos());
        cache.put("c", 3);
        now.addAndGet(Duration.ofSeconds(5).toNanos());

        cache.put("d", 4);
        assertThat(cache.size()).isEqualTo(2);
        now.addAndGet(Duration.ofSeconds(5).toNanos());
        cache.compute("e", old -> 5);

        assertThat(cache.size()).isEqualTo(2);
        assertThat(evicted).containsExactly("a1", "b2", "c3");
    }

    @Test
    void computeSeesOnlyLiveValues() {
        List<String> evicted = new ArrayList<>();
        ExpiringCache<String, Integer> cache = ExpiringCache.builder().expireAfterWrite(Duration.ofSeconds(10))
                .build(now::get, (key, value) -> evicted.add(key + value));

        cache.compute("a", old -> old == null ? 1 : old + 1);
        assertThat(cache.compute("a", old -> old == null ? 1 : old + 1)).isEqualTo(2);
        now.addAndGet(Duration.ofSeconds(10).toNanos());
        assertThat(cache.compute("a", old -> old == null ? 1 : old + 1)).isEqualTo(1);
        assertThat(cache.compute("a", old -> null)).isNull();

        assertThat(cache.get("a")).isNull();
        assertThat(evicted).containsExactly("a2");
    }

    @Test
    void lifetimeCanChangeForStoredEntries() {
        ExpiringCache<String, Integer> cache = ExpiringCache.builder().expireAfterWrite(Duration.ofSeconds(10)).build(now::get);
        cache.put("a", 1);
        cache.put("fixed", 2, Duration.ofSeconds(8));
        now.addAndGet(Duration.ofSeconds(6).toNanos());

        cache.expireAfterWrite(Duration.ofSeconds(5));
        assertThat(cache.get("a")).isNull();
        assertThat(cache.get("fixed")).isEqualTo(2);

        cache.put("b", 3);
        cache.expireAfterWrite(Duration.ofSeconds(20));
        now.addAndGet(Duration.ofSeconds(19).toNanos());
        assertThat(cache.get("b")).isEqualTo(3);
        assertThat(cache.get("fixed")).isNull();
    }
}
