package dev.nixoly.nixlib.concurrent;

import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.logging.Logger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class TaskQueueTest {

    @Test
    void runsTasksInSubmitOrderOnOneThread() throws Exception {
        TaskQueue queue = new TaskQueue("test-queue", Logger.getLogger("test"));
        List<Integer> seen = new CopyOnWriteArrayList<>();
        List<String> threads = new CopyOnWriteArrayList<>();
        for (int i = 0; i < 200; i++) {
            int value = i;
            queue.execute(() -> {
                seen.add(value);
                threads.add(Thread.currentThread().getName());
            });
        }
        queue.submit(() -> { }).get(5, TimeUnit.SECONDS);
        assertThat(seen).hasSize(200).isSorted();
        assertThat(threads).containsOnly("test-queue");
        assertThat(queue.close(Duration.ofSeconds(5))).isTrue();
    }

    @Test
    void supplyCompletesWithValueOrError() throws Exception {
        TaskQueue queue = new TaskQueue("test-supply");
        assertThat(queue.supply(() -> 42).get(5, TimeUnit.SECONDS)).isEqualTo(42);
        assertThatThrownBy(() -> queue.supply(() -> {
            throw new IllegalStateException("boom");
        }).get(5, TimeUnit.SECONDS)).isInstanceOf(ExecutionException.class).hasRootCauseMessage("boom");
        queue.close();
    }

    @Test
    void closeDrainsQueuedWorkAndRejectsNewWork() throws Exception {
        TaskQueue queue = new TaskQueue("test-close");
        List<Integer> seen = new CopyOnWriteArrayList<>();
        for (int i = 0; i < 50; i++) {
            int value = i;
            queue.execute(() -> seen.add(value));
        }
        assertThat(queue.close(Duration.ofSeconds(5))).isTrue();
        assertThat(seen).hasSize(50);
        assertThat(queue.isClosed()).isTrue();
        assertThat(queue.execute(() -> { })).isFalse();
        assertThat(queue.submit(() -> { })).isCompletedExceptionally();
        assertThat(queue.pending()).isZero();
    }

    @Test
    void failingTaskDoesNotStopTheQueue() throws Exception {
        TaskQueue queue = new TaskQueue("test-fail", Logger.getLogger("test"));
        queue.execute(() -> {
            throw new IllegalStateException("expected");
        });
        assertThat(queue.supply(() -> "alive").get(5, TimeUnit.SECONDS)).isEqualTo("alive");
        queue.close();
    }
}
