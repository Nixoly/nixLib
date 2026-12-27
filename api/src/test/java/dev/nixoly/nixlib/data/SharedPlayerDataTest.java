package dev.nixoly.nixlib.data;

import redis.clients.jedis.Jedis;
import com.github.fppt.jedismock.RedisServer;
import dev.nixoly.nixlib.proxy.RedisLock;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.logging.Logger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class SharedPlayerDataTest {

    private static final Logger QUIET = Logger.getAnonymousLogger();

    static {
        QUIET.setUseParentHandlers(false);
    }

    private final Map<UUID, Integer> disk = new ConcurrentHashMap<>();
    private final List<AutoCloseable> open = new ArrayList<>();
    private final UUID id = UUID.randomUUID();
    private RedisServer redis;

    @BeforeEach
    void setUp() throws Exception {
        redis = RedisServer.newRedisServer().start();
    }

    @AfterEach
    void tearDown() throws Exception {
        for (int i = open.size() - 1; i >= 0; i--) {
            open.get(i).close();
        }
        redis.stop();
    }

    @Test
    void switchingServersCarriesUnsavedChanges() throws Exception {
        PlayerDataStore<int[]> lobby = store(lock(Duration.ofSeconds(30)), Duration.ofSeconds(5));
        PlayerDataStore<int[]> game = store(lock(Duration.ofSeconds(30)), Duration.ofSeconds(5));
        lobby.load(id).get(5, TimeUnit.SECONDS);
        lobby.modify(id, coins -> coins[0] = 50);

        int[] arrived = game.load(id).get(10, TimeUnit.SECONDS);

        assertThat(arrived).containsExactly(50);
        assertThat(lobby.modify(id, coins -> coins[0] = 999)).isFalse();
        game.modify(id, coins -> coins[0] += 5);
        lobby.unload(id).get(5, TimeUnit.SECONDS);
        lobby.flush().get(5, TimeUnit.SECONDS);
        game.flush().get(5, TimeUnit.SECONDS);
        assertThat(disk).containsEntry(id, 55);
    }

    @Test
    void failedSwitchGivesTheDataBack() throws Exception {
        PlayerDataStore<int[]> lobby = store(lock(Duration.ofSeconds(30)), Duration.ofSeconds(5));
        PlayerDataStore<int[]> game = store(lock(Duration.ofSeconds(30)), Duration.ofSeconds(5));
        lobby.load(id).get(5, TimeUnit.SECONDS);
        game.load(id).get(10, TimeUnit.SECONDS);
        game.modify(id, coins -> coins[0] = 7);
        assertThat(lobby.modify(id, coins -> coins[0]++)).isFalse();

        game.unload(id).get(5, TimeUnit.SECONDS);

        assertThat(await(() -> lobby.modify(id, coins -> coins[0]++))).isTrue();
        assertThat(lobby.get(id)).containsExactly(8);
        assertThat(lobby.load(id).get(1, TimeUnit.SECONDS)).isSameAs(lobby.get(id));
    }

    @Test
    void loadFailsWhileAnotherServerHoldsTheLock() throws Exception {
        RedisLock silent = lock(Duration.ofSeconds(30));
        assertThat(silent.tryAcquire(id)).isTrue();
        PlayerDataStore<int[]> game = store(lock(Duration.ofSeconds(30)), Duration.ofMillis(300));

        assertThatThrownBy(() -> game.load(id).get(10, TimeUnit.SECONDS)).hasMessageContaining("still in use on another server");

        silent.release(id);
        assertThat(game.load(id).get(5, TimeUnit.SECONDS)).containsExactly(0);
    }

    @Test
    void lockIsRenewedWhileHeldAndExpiresAfterACrash() throws Exception {
        RedisLock alive = lock(Duration.ofMillis(900));
        RedisLock other = lock(Duration.ofMillis(900));
        assertThat(alive.tryAcquire(id)).isTrue();
        Thread.sleep(1500);
        assertThat(alive.held(id)).isTrue();
        assertThat(other.tryAcquire(id)).isFalse();

        open.remove(alive);
        alive.close();
        assertThat(other.tryAcquire(id)).isTrue();
        assertThat(alive.held(id)).isFalse();
    }

    private RedisLock lock(Duration expiry) throws Exception {
        RedisLock lock = RedisLock.builder("test").address(redis.getHost(), redis.getBindPort()).expiry(expiry).connect();
        open.add(lock);
        assertThat(await(lock::connected)).isTrue();
        return lock;
    }

    private PlayerDataStore<int[]> store(DataLock lock, Duration wait) {
        PlayerDataStore<int[]> store = PlayerDataStore.<int[]>builder("shared")
                .loader(player -> new int[]{disk.getOrDefault(player, 0)})
                .saver((player, coins) -> disk.put(player, coins[0]))
                .flushEvery(Duration.ZERO)
                .lock(lock, wait)
                .logger(QUIET)
                .build();
        open.add(() -> store.close(Duration.ofSeconds(5)));
        return store;
    }

    private static boolean await(BooleanSupplier condition) throws InterruptedException {
        long end = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
        while (System.nanoTime() < end) {
            if (condition.getAsBoolean()) {
                return true;
            }
            Thread.sleep(20);
        }
        return condition.getAsBoolean();
    }

    @Test
    void takesItsOwnLockBackAfterALostReleaseReply() throws Exception {
        RedisLock lock = lock(Duration.ofSeconds(30));
        assertThat(lock.tryAcquire(id)).isTrue();
        try (Jedis jedis = new Jedis(redis.getHost(), redis.getBindPort())) {
            String token = jedis.get("test:lock:" + id);
            lock.release(id);
            assertThat(jedis.exists("test:lock:" + id)).isFalse();
            jedis.set("test:lock:" + id, token);

            assertThat(lock.tryAcquire(id)).isTrue();
            assertThat(jedis.pttl("test:lock:" + id)).isPositive();
        }
        assertThat(lock(Duration.ofSeconds(30)).tryAcquire(id)).isFalse();
    }

    @Test
    void anUnreachableLockServiceIsReportedOnce() throws Exception {
        AtomicBoolean down = new AtomicBoolean();
        AtomicInteger failures = new AtomicInteger();
        DataLock lock = new DataLock() {
            @Override
            public boolean tryAcquire(UUID id) {
                if (down.get()) {
                    failures.incrementAndGet();
                    throw new IllegalStateException("down");
                }
                return true;
            }

            @Override
            public boolean held(UUID id) {
                return !down.get();
            }

            @Override
            public void release(UUID id) {
            }

            @Override
            public void request(UUID id) {
            }

            @Override
            public void onRequest(Consumer<UUID> handOver) {
            }
        };
        List<String> reports = new CopyOnWriteArrayList<>();
        Logger logger = Logger.getAnonymousLogger();
        logger.setUseParentHandlers(false);
        logger.setFilter(line -> {
            reports.add(line.getMessage());
            return false;
        });
        PlayerDataStore<int[]> store = PlayerDataStore.<int[]>builder("shared").loader(player -> new int[1])
                .saver((player, coins) -> disk.put(player, coins[0])).flushEvery(Duration.ZERO).lock(lock).logger(logger).build();
        open.add(() -> store.close(Duration.ofSeconds(5)));
        for (int i = 0; i < 4; i++) {
            UUID player = UUID.randomUUID();
            store.load(player).get(5, TimeUnit.SECONDS);
            store.modify(player, coins -> coins[0]++);
        }

        down.set(true);
        store.flush().get(5, TimeUnit.SECONDS);

        assertThat(await(() -> failures.get() >= 4)).isTrue();
        store.flush().get(5, TimeUnit.SECONDS);
        assertThat(reports).filteredOn(line -> line.contains("back from another server")).hasSize(1);
    }
}
