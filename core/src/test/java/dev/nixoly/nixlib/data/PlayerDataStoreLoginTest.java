package dev.nixoly.nixlib.data;

import be.seeseemelk.mockbukkit.MockBukkit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;

class PlayerDataStoreLoginTest {

    private final UUID id = UUID.randomUUID();
    private PlayerDataStore<int[]> store;

    @BeforeEach
    void setUp() {
        MockBukkit.mock();
        store = PlayerDataStore.<int[]>builder("logins").loader(player -> new int[1]).saver((player, value) -> {
        }).flushEvery(Duration.ZERO).build();
    }

    @AfterEach
    void tearDown() {
        store.close(Duration.ofSeconds(5));
        MockBukkit.unmock();
    }

    @Test
    void dataOfAPlayerWhoNeverJoinsIsUnloaded() throws Exception {
        store.load(id).get(5, TimeUnit.SECONDS);
        store.expectJoin(id, 50);

        for (int i = 0; i < 200 && store.isLoaded(id); i++) {
            Thread.sleep(20);
        }

        assertThat(store.isLoaded(id)).isFalse();
    }

    @Test
    void anEarlierLoginDoesNotUnloadTheNextOne() throws Exception {
        store.load(id).get(5, TimeUnit.SECONDS);
        store.expectJoin(id, 200);
        store.expectJoin(id, 60_000);
        Thread.sleep(400);
        assertThat(store.isLoaded(id)).isTrue();

        store.expectJoin(id, 200);
        store.unload(id).get(5, TimeUnit.SECONDS);
        store.load(id).get(5, TimeUnit.SECONDS);
        Thread.sleep(400);
        assertThat(store.isLoaded(id)).isTrue();
    }
}
