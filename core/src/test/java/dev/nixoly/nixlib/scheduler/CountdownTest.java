package dev.nixoly.nixlib.scheduler;

import be.seeseemelk.mockbukkit.MockBukkit;
import be.seeseemelk.mockbukkit.ServerMock;
import be.seeseemelk.mockbukkit.entity.PlayerMock;
import dev.nixoly.nixlib.NixLib;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class CountdownTest {

    private ServerMock server;

    @BeforeEach
    void setUp() {
        server = MockBukkit.mock();
        NixLib.bootstrap(MockBukkit.createMockPlugin("nixlib"));
    }

    @AfterEach
    void tearDown() {
        NixLib.shutdown();
        MockBukkit.unmock();
    }

    @Test
    void ticksEverySecondThenFinishes() {
        List<Integer> seen = new ArrayList<>();
        AtomicInteger finished = new AtomicInteger();
        Countdown countdown = Countdown.seconds(3)
                .onTick(seen::add)
                .onFinish(finished::incrementAndGet)
                .start();

        server.getScheduler().performTicks(1);
        assertThat(seen).containsExactly(3);
        assertThat(countdown.isRunning()).isTrue();

        server.getScheduler().performTicks(40);
        assertThat(seen).containsExactly(3, 2, 1);
        assertThat(finished).hasValue(0);

        server.getScheduler().performTicks(20);
        assertThat(finished).hasValue(1);
        assertThat(countdown.isRunning()).isFalse();
        assertThat(countdown.remaining()).isZero();

        server.getScheduler().performTicks(100);
        assertThat(seen).hasSize(3);
        assertThat(finished).hasValue(1);
    }

    @Test
    void cancelStopsTicksAndRunsCancelOnce() {
        List<Integer> seen = new ArrayList<>();
        AtomicInteger cancelled = new AtomicInteger();
        AtomicInteger finished = new AtomicInteger();
        Countdown countdown = Countdown.seconds(5)
                .onTick(seen::add)
                .onFinish(finished::incrementAndGet)
                .onCancel(cancelled::incrementAndGet)
                .start();

        server.getScheduler().performTicks(21);
        countdown.cancel();
        countdown.cancel();
        server.getScheduler().performTicks(200);

        assertThat(seen).containsExactly(5, 4);
        assertThat(cancelled).hasValue(1);
        assertThat(finished).hasValue(0);
        assertThatThrownBy(countdown::start).isInstanceOf(IllegalStateException.class);
    }

    @Test
    void entityCountdownCancelsWhenTheEntityIsGone() {
        PlayerMock player = server.addPlayer();
        AtomicInteger cancelled = new AtomicInteger();
        List<Integer> seen = new ArrayList<>();
        Countdown.seconds(10).onTick(seen::add).onCancel(cancelled::incrementAndGet).startFor(player);

        server.getScheduler().performTicks(1);
        player.disconnect();
        server.getScheduler().performTicks(40);

        assertThat(seen).containsExactly(10);
        assertThat(cancelled).hasValue(1);
    }

    @Test
    void rejectsNonPositiveLength() {
        assertThatThrownBy(() -> Countdown.seconds(0)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void brokenTickHandlerStillCountsDown() {
        Countdown countdown = Countdown.seconds(2)
                .onTick(left -> {
                    throw new IllegalStateException("broken");
                })
                .start();

        assertThatThrownBy(() -> server.getScheduler().performTicks(1)).hasMessage("broken");

        assertThat(countdown.remaining()).isEqualTo(1);
    }
}
