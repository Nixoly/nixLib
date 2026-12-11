package dev.nixoly.nixlib.collection;

import org.junit.jupiter.api.Test;

import java.time.Duration;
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
}
