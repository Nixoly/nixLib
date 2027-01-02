package dev.nixoly.nixlib.concurrent;

import be.seeseemelk.mockbukkit.MockBukkit;
import be.seeseemelk.mockbukkit.ServerMock;
import be.seeseemelk.mockbukkit.entity.PlayerMock;
import dev.nixoly.nixlib.NixLib;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import java.util.logging.Handler;
import java.util.logging.LogRecord;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class FuturesTest {

    private ServerMock server;

    @BeforeEach
    void setUp() {
        server = MockBukkit.mock();
        NixLib.bootstrap(MockBukkit.createMockPlugin("nixlib"));
    }

    @AfterEach
    void tearDown() {
        ThreadGuard.reset();
        NixLib.shutdown();
        MockBukkit.unmock();
    }

    @Test
    void ioWorkRunsOffTheServerThread() throws Exception {
        String thread = Futures.io(() -> Thread.currentThread().getName()).get(2, TimeUnit.SECONDS);

        assertThat(thread).contains("-io-");
    }

    @Test
    void onGlobalCompletesOnTheNextTick() throws Exception {
        AtomicBoolean primary = new AtomicBoolean();
        CompletableFuture<Integer> result = Futures.onGlobal(Futures.io(() -> 21))
                .thenApply(value -> {
                    primary.set(server.isPrimaryThread());
                    return value * 2;
                });

        Futures.io(() -> null).get(2, TimeUnit.SECONDS);
        Thread.sleep(50);
        assertThat(result).isNotDone();
        server.getScheduler().performOneTick();

        assertThat(result.get(1, TimeUnit.SECONDS)).isEqualTo(42);
        assertThat(primary).isTrue();
    }

    @Test
    void onEntityFailsWhenThePlayerLeft() throws Exception {
        PlayerMock player = server.addPlayer();
        CompletableFuture<String> pending = new CompletableFuture<>();
        CompletableFuture<String> hopped = Futures.onEntity(pending, player);

        player.disconnect();
        pending.complete("late");
        server.getScheduler().performOneTick();

        assertThatThrownBy(() -> hopped.get(1, TimeUnit.SECONDS)).isInstanceOf(CancellationException.class);
    }

    @Test
    void futuresFailWhenThePluginIsDisabled() {
        PlayerMock player = server.addPlayer();
        CompletableFuture<String> done = CompletableFuture.completedFuture("x");
        server.getPluginManager().disablePlugin(NixLib.get().plugin());

        assertThat(Futures.onGlobal(done)).isCompletedExceptionally();
        assertThat(Futures.onRegion(done, player.getLocation())).isCompletedExceptionally();
        assertThat(Futures.onEntity(done, player)).isCompletedExceptionally();
        assertThatThrownBy(() -> Futures.onGlobal(CompletableFuture.failedFuture(new IllegalStateException("boom"))).join())
                .hasRootCauseMessage("boom");
    }

    @Test
    void failuresKeepTheirOriginalCause() {
        CompletableFuture<Object> source = Futures.io(() -> {
            throw new IllegalStateException("boom");
        });
        source.handle((value, error) -> null).join();
        CompletableFuture<Object> failed = Futures.onGlobal(source);
        server.getScheduler().performTicks(2);
        AtomicReference<Throwable> seen = new AtomicReference<>();
        failed.whenComplete((value, error) -> seen.set(Futures.unwrap(error)));

        assertThat(seen.get()).isInstanceOf(IllegalStateException.class).hasMessage("boom");
    }

    @Test
    void threadGuardThrowsInStrictMode() {
        ThreadGuard.mode(ThreadGuard.Mode.THROW);

        assertThatThrownBy(() -> ThreadGuard.blocking("Database.update")).isInstanceOf(IllegalStateException.class);
        assertThat(Futures.io(() -> {
            ThreadGuard.blocking("Database.update");
            return true;
        }).join()).isTrue();
    }

    @Test
    void threadGuardWarnsOnlyWhileTheServerTicks() {
        List<String> warnings = new ArrayList<>();
        NixLib.logger().addHandler(new Handler() {
            @Override
            public void publish(LogRecord record) {
                warnings.add(record.getMessage());
            }

            @Override
            public void flush() {
            }

            @Override
            public void close() {
            }
        });

        ThreadGuard.blocking("Database.load");
        server.getScheduler().performOneTick();
        assertThat(warnings).isEmpty();

        for (int i = 0; i < 2; i++) {
            ThreadGuard.blocking("Database.update");
        }
        assertThat(warnings).singleElement().asString().startsWith("Database.update ran on a server thread");

        server.getPluginManager().disablePlugin(NixLib.get().plugin());
        ThreadGuard.blocking("Database.flush");
        assertThat(warnings).hasSize(1);
    }
}
