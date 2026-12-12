package dev.nixoly.nixlib.data;

import dev.nixoly.nixlib.placeholders.PlaceholderRegistry;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;

class LeaderboardTest {

    @Test
    void ranksHighestFirstAndCutsAtTheLimit() {
        List<Leaderboard.Entry> rows = new ArrayList<>(List.of(
                new Leaderboard.Entry("a", "Alex", 10),
                new Leaderboard.Entry("b", "Bea", 30),
                new Leaderboard.Entry("c", "Cem", 20),
                new Leaderboard.Entry("d", "Dan", Double.NaN)));
        Leaderboard board = Leaderboard.builder("kills").source(() -> rows).limit(2).executor(Runnable::run).build();

        board.refresh().join();

        assertThat(board.top(5)).extracting(Leaderboard.Entry::name).containsExactly("Bea", "Cem");
        assertThat(board.rankOf("c")).isEqualTo(2);
        assertThat(board.rankOf("a")).isEqualTo(-1);
        assertThat(board.at(3)).isNull();
    }

    @Test
    void placeholdersReadTheLastSnapshot() {
        Leaderboard board = Leaderboard.builder("money")
                .source(() -> List.of(new Leaderboard.Entry("x", "Xan", 1250.5), new Leaderboard.Entry("y", "Yu", 99)))
                .executor(Runnable::run)
                .build();
        PlaceholderRegistry registry = board.registerPlaceholders(new PlaceholderRegistry());

        assertThat(registry.apply(null, "%money_name:1%")).isEqualTo("---");
        board.refresh().join();

        assertThat(registry.apply(null, "#1 %money_name:1% %money_score:1%, #2 %money_score:2%"))
                .isEqualTo("#1 Xan 1250.50, #2 99");
    }

    @Test
    void overlappingRefreshesShareOneQuery() throws Exception {
        CountDownLatch release = new CountDownLatch(1);
        AtomicInteger queries = new AtomicInteger();
        var pool = Executors.newSingleThreadExecutor();
        try {
            Leaderboard board = Leaderboard.builder("slow").executor(pool).source(() -> {
                queries.incrementAndGet();
                try {
                    release.await(5, TimeUnit.SECONDS);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
                return List.of(new Leaderboard.Entry("a", "A", 1));
            }).build();

            CompletableFuture<Void> first = board.refresh();
            CompletableFuture<Void> second = board.refresh();
            release.countDown();
            first.get(5, TimeUnit.SECONDS);
            second.get(5, TimeUnit.SECONDS);

            assertThat(queries).hasValue(1);
            assertThat(board.size()).isEqualTo(1);
        } finally {
            pool.shutdownNow();
        }
    }
}
