package dev.nixoly.nixlib.data;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.logging.Logger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class PlayerDataStoreTest {

    private static final Logger QUIET = Logger.getAnonymousLogger();

    static {
        QUIET.setUseParentHandlers(false);
    }

    private final Map<UUID, Integer> disk = new ConcurrentHashMap<>();
    private final AtomicInteger loads = new AtomicInteger();
    private final List<Map<UUID, Integer>> batches = new ArrayList<>();
    private PlayerDataStore<int[]> store;

    @AfterEach
    void closeStore() {
        if (store != null) {
            store.close(Duration.ofSeconds(5));
        }
    }

    private PlayerDataStore<int[]> newStore(Duration flushEvery) {
        return PlayerDataStore.<int[]>builder("test-store")
                .loader(id -> {
                    loads.incrementAndGet();
                    return new int[]{disk.getOrDefault(id, 0)};
                })
                .saver(new PlayerDataStore.Saver<>() {
                    @Override
                    public void save(UUID id, int[] value) {
                        disk.put(id, value[0]);
                    }

                    @Override
                    public void saveAll(Map<UUID, int[]> values) {
                        Map<UUID, Integer> batch = new ConcurrentHashMap<>();
                        values.forEach((id, value) -> batch.put(id, value[0]));
                        synchronized (batches) {
                            batches.add(batch);
                        }
                        disk.putAll(batch);
                    }
                })
                .flushEvery(flushEvery)
                .logger(QUIET)
                .build();
    }

    @Test
    void concurrentLoadsShareOneLoaderCall() throws Exception {
        store = newStore(Duration.ZERO);
        UUID id = UUID.randomUUID();
        disk.put(id, 7);

        int[] first = store.load(id).get(2, TimeUnit.SECONDS);
        int[] second = store.load(id).get(2, TimeUnit.SECONDS);

        assertThat(first).isSameAs(second).containsExactly(7);
        assertThat(store.get(id)).isSameAs(first);
        assertThat(loads).hasValue(1);
    }

    @Test
    void flushWritesOnlyChangedValuesInOneBatch() throws Exception {
        store = newStore(Duration.ZERO);
        UUID changed = UUID.randomUUID();
        UUID untouched = UUID.randomUUID();
        store.load(changed).get(2, TimeUnit.SECONDS);
        store.load(untouched).get(2, TimeUnit.SECONDS);

        assertThat(store.modify(changed, value -> value[0] = 42)).isTrue();
        store.flush().get(2, TimeUnit.SECONDS);
        store.flush().get(2, TimeUnit.SECONDS);

        assertThat(batches).hasSize(1);
        assertThat(batches.get(0)).containsOnlyKeys(changed);
        assertThat(disk).containsEntry(changed, 42).doesNotContainKey(untouched);
    }

    @Test
    void unloadSavesDirtyValueAndRejoinReadsIt() throws Exception {
        store = newStore(Duration.ZERO);
        UUID id = UUID.randomUUID();
        store.load(id).get(2, TimeUnit.SECONDS);
        store.modify(id, value -> value[0] = 5);

        store.unload(id).get(2, TimeUnit.SECONDS);
        assertThat(store.isLoaded(id)).isFalse();
        assertThat(disk).containsEntry(id, 5);

        assertThat(store.load(id).get(2, TimeUnit.SECONDS)).containsExactly(5);
        assertThat(loads).hasValue(2);
    }

    @Test
    void loadDuringPendingUnloadKeepsTheEntry() throws Exception {
        CountDownLatch gate = new CountDownLatch(1);
        store = PlayerDataStore.<int[]>builder("gated")
                .loader(id -> new int[]{0})
                .saver((id, value) -> {
                    try {
                        gate.await(2, TimeUnit.SECONDS);
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                    }
                    disk.put(id, value[0]);
                })
                .flushEvery(Duration.ZERO)
                .logger(QUIET)
                .build();
        UUID id = UUID.randomUUID();
        int[] value = store.load(id).get(2, TimeUnit.SECONDS);
        store.modify(id, v -> v[0] = 3);

        var unloading = store.unload(id);
        var rejoin = store.load(id);
        gate.countDown();
        unloading.get(2, TimeUnit.SECONDS);

        assertThat(rejoin.get(2, TimeUnit.SECONDS)).isSameAs(value);
        assertThat(store.get(id)).isSameAs(value);
        assertThat(disk).containsEntry(id, 3);
    }

    @Test
    void failedSaveStaysDirtyForTheNextFlush() throws Exception {
        AtomicInteger attempts = new AtomicInteger();
        store = PlayerDataStore.<int[]>builder("flaky")
                .loader(id -> new int[]{0})
                .saver((id, value) -> {
                    if (attempts.incrementAndGet() == 1) {
                        throw new IllegalStateException("database down");
                    }
                    disk.put(id, value[0]);
                })
                .flushEvery(Duration.ZERO)
                .logger(QUIET)
                .build();
        UUID id = UUID.randomUUID();
        store.load(id).get(2, TimeUnit.SECONDS);
        store.modify(id, v -> v[0] = 9);

        store.flush().get(2, TimeUnit.SECONDS);
        assertThat(disk).doesNotContainKey(id);
        store.flush().get(2, TimeUnit.SECONDS);
        assertThat(disk).containsEntry(id, 9);
        assertThat(attempts).hasValue(2);
    }

    @Test
    void failedLoadIsNotCached() {
        AtomicInteger calls = new AtomicInteger();
        store = PlayerDataStore.<int[]>builder("broken")
                .loader(id -> {
                    if (calls.incrementAndGet() == 1) {
                        throw new IllegalStateException("boom");
                    }
                    return new int[]{1};
                })
                .saver((id, value) -> {
                })
                .flushEvery(Duration.ZERO)
                .logger(QUIET)
                .build();
        UUID id = UUID.randomUUID();

        assertThatThrownBy(() -> store.load(id).get(2, TimeUnit.SECONDS)).isInstanceOf(ExecutionException.class);
        assertThat(store.isLoaded(id)).isFalse();
        assertThat(store.size()).isZero();
    }

    @Test
    void autoFlushAndCloseWriteChanges() throws Exception {
        store = newStore(Duration.ofMillis(50));
        UUID id = UUID.randomUUID();
        store.load(id).get(2, TimeUnit.SECONDS);
        store.modify(id, v -> v[0] = 11);

        long deadline = System.currentTimeMillis() + 2000;
        while (!disk.containsKey(id) && System.currentTimeMillis() < deadline) {
            Thread.sleep(10);
        }
        assertThat(disk).containsEntry(id, 11);

        store.modify(id, v -> v[0] = 12);
        assertThat(store.close(Duration.ofSeconds(2))).isTrue();
        assertThat(disk).containsEntry(id, 12);
        assertThatThrownBy(() -> store.load(UUID.randomUUID()).get(1, TimeUnit.SECONDS))
                .hasCauseInstanceOf(IllegalStateException.class);
    }

    @Test
    void modifyWithoutLoadedValueDoesNothing() {
        store = newStore(Duration.ZERO);
        assertThat(store.modify(UUID.randomUUID(), v -> v[0] = 1)).isFalse();
        assertThat(store.get(UUID.randomUUID())).isNull();
    }

    @Test
    void editLoadsOfflineValueSavesAndReleasesIt() throws Exception {
        store = newStore(Duration.ZERO);
        UUID id = UUID.randomUUID();
        disk.put(id, 4);

        store.edit(id, value -> value[0] += 10).get(2, TimeUnit.SECONDS);

        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(2);
        while (store.isLoaded(id) && System.nanoTime() < deadline) {
            Thread.sleep(10);
        }
        assertThat(store.isLoaded(id)).isFalse();
        assertThat(disk).containsEntry(id, 14);
    }

    @Test
    void editKeepsAlreadyLoadedValueInMemory() throws Exception {
        store = newStore(Duration.ZERO);
        UUID id = UUID.randomUUID();
        store.load(id).get(2, TimeUnit.SECONDS);

        store.edit(id, value -> value[0] = 3).get(2, TimeUnit.SECONDS);

        assertThat(store.isLoaded(id)).isTrue();
        assertThat(store.get(id)).containsExactly(3);
    }

    @Test
    void slowLoadDoesNotBlockOtherPlayers() throws Exception {
        CountDownLatch release = new CountDownLatch(1);
        UUID slow = UUID.randomUUID();
        store = PlayerDataStore.<int[]>builder("parallel")
                .loader(id -> {
                    if (id.equals(slow)) {
                        try {
                            release.await(5, TimeUnit.SECONDS);
                        } catch (InterruptedException e) {
                            Thread.currentThread().interrupt();
                        }
                    }
                    return new int[]{1};
                })
                .saver((id, value) -> {
                })
                .loadThreads(2)
                .flushEvery(Duration.ZERO)
                .logger(QUIET)
                .build();

        store.load(slow);
        int[] fast = store.load(UUID.randomUUID()).get(2, TimeUnit.SECONDS);
        release.countDown();

        assertThat(fast).containsExactly(1);
    }

    @Test
    void failedSaveOnUnloadKeepsTheValueUntilItIsWritten() throws Exception {
        AtomicInteger attempts = new AtomicInteger();
        store = PlayerDataStore.<int[]>builder("flaky-unload")
                .loader(id -> new int[]{0})
                .saver((id, value) -> {
                    if (attempts.incrementAndGet() == 1) {
                        throw new IllegalStateException("database down");
                    }
                    disk.put(id, value[0]);
                })
                .flushEvery(Duration.ZERO)
                .logger(QUIET)
                .build();
        UUID id = UUID.randomUUID();
        store.load(id).get(2, TimeUnit.SECONDS);
        store.modify(id, v -> v[0] = 6);

        store.unload(id).get(2, TimeUnit.SECONDS);
        assertThat(store.isLoaded(id)).isTrue();

        store.flush().get(2, TimeUnit.SECONDS);
        assertThat(disk).containsEntry(id, 6);
        assertThat(store.isLoaded(id)).isFalse();
    }
}
