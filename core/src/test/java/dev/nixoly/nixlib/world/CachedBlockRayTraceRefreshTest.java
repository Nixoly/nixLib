package dev.nixoly.nixlib.world;

import be.seeseemelk.mockbukkit.MockBukkit;
import be.seeseemelk.mockbukkit.entity.PlayerMock;
import dev.nixoly.nixlib.scheduler.ScheduledTask;
import dev.nixoly.nixlib.scheduler.Scheduler;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;

import static org.assertj.core.api.Assertions.assertThat;

class CachedBlockRayTraceRefreshTest {

    private final List<Object[]> submitted = new ArrayList<>();
    private ScheduledTask answer = ScheduledTask.CANCELLED;
    private PlayerMock player;

    @BeforeEach
    void setUp() {
        player = MockBukkit.mock().addPlayer();
    }

    @AfterEach
    void tearDown() {
        CachedBlockRayTrace.clear(player.getUniqueId());
        MockBukkit.unmock();
    }

    @Test
    void aRefusedRefreshDoesNotBlockTheNextOne() {
        refreshFromAnotherThread();
        refreshFromAnotherThread();

        assertThat(submitted).hasSize(2);
    }

    @Test
    void aRefreshLostWithItsEntityDoesNotBlockTheNextOne() {
        answer = (ScheduledTask) Proxy.newProxyInstance(getClass().getClassLoader(), new Class<?>[]{ScheduledTask.class},
                (proxy, method, args) -> false);
        refreshFromAnotherThread();
        refreshFromAnotherThread();
        assertThat(submitted).hasSize(1);

        ((Runnable) submitted.get(0)[2]).run();
        refreshFromAnotherThread();
        assertThat(submitted).hasSize(2);
    }

    private void refreshFromAnotherThread() {
        Scheduler scheduler = (Scheduler) Proxy.newProxyInstance(getClass().getClassLoader(), new Class<?>[]{Scheduler.class},
                (proxy, method, args) -> {
                    submitted.add(args);
                    return answer;
                });
        CompletableFuture.runAsync(() -> CachedBlockRayTrace.refreshIfStale(scheduler, player, 5.0)).join();
    }
}
