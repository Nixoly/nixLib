package dev.nixoly.nixlib.scheduler;

import be.seeseemelk.mockbukkit.MockBukkit;
import be.seeseemelk.mockbukkit.ServerMock;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.logging.Logger;

import static org.assertj.core.api.Assertions.assertThat;

class GuardedSchedulerTest {

    private final AtomicBoolean allowed = new AtomicBoolean(true);
    private final AtomicInteger runs = new AtomicInteger();
    private ServerMock server;
    private GuardedScheduler scheduler;

    @BeforeEach
    void setUp() {
        server = MockBukkit.mock();
        Logger quiet = Logger.getAnonymousLogger();
        quiet.setUseParentHandlers(false);
        scheduler = new GuardedScheduler(new BukkitScheduler(MockBukkit.createMockPlugin("nixlib")), allowed::get, quiet);
    }

    @AfterEach
    void tearDown() {
        MockBukkit.unmock();
    }

    @Test
    void queuedWorkIsSkippedOnceTheGateCloses() {
        scheduler.runGlobalLater(runs::incrementAndGet, 2);
        allowed.set(false);
        server.getScheduler().performTicks(5);

        assertThat(runs).hasValue(0);
        assertThat(scheduler.runGlobal(runs::incrementAndGet).isCancelled()).isTrue();
    }

    @Test
    void stopIsFinalAndCancelsTimers() {
        ScheduledTask timer = scheduler.runGlobalTimer(runs::incrementAndGet, 1, 1);
        server.getScheduler().performTicks(2);
        int before = runs.get();
        scheduler.stop();
        server.getScheduler().performTicks(5);

        assertThat(before).isPositive();
        assertThat(runs).hasValue(before);
        assertThat(timer.isCancelled()).isTrue();
        assertThat(scheduler.allowsWork()).isFalse();
    }

    @Test
    void failingTimerKeepsRunning() {
        scheduler.runForTimer(null, task -> {
            runs.incrementAndGet();
            throw new IllegalStateException("broken");
        }, 1, 1);
        server.getScheduler().performTicks(4);

        assertThat(runs.get()).isGreaterThan(1);
    }
}
