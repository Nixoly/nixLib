package dev.nixoly.nixlib.database;

import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;

class WriteOrderTest {

    private static final List<String> STEVE = List.of("steve");
    private static final List<String> ALEX = List.of("alex");

    private final WriteOrder order = new WriteOrder();
    private final List<String> written = new ArrayList<>();

    @Test
    void olderWriteIsSkippedAfterANewerOne() {
        try (WriteOrder.Ticket older = order.ticket(List.of(STEVE, ALEX)); WriteOrder.Ticket newer = order.ticket(List.of(STEVE))) {
            assertThat(newer.write(this::write)).isEqualTo(1);
            assertThat(older.write(this::write)).isEqualTo(1);
            assertThat(newer.write(this::write)).isZero();
        }

        assertThat(written).containsExactly("steve", "alex");
    }

    @Test
    void failedWriteDoesNotReplaceAnOlderOne() {
        try (WriteOrder.Ticket older = order.ticket(List.of(STEVE)); WriteOrder.Ticket newer = order.ticket(List.of(STEVE))) {
            assertThatThrownBy(() -> newer.write(keys -> {
                throw new IllegalStateException("connection lost");
            })).hasMessage("connection lost");

            assertThat(older.write(this::write)).isEqualTo(1);
        }
    }

    @Test
    void finishedKeysAreForgotten() {
        WriteOrder.Ticket first = order.ticket(List.of(STEVE, ALEX));
        WriteOrder.Ticket second = order.ticket(List.of(STEVE));

        first.close();
        assertThat(order.openKeys()).isEqualTo(1);
        second.close();
        assertThat(order.openKeys()).isZero();
    }

    @Test
    void batchesInOppositeOrderDoNotBlockEachOther() {
        assertTimeoutPreemptively(Duration.ofSeconds(10), () -> CompletableFuture.allOf(
                CompletableFuture.runAsync(() -> writeOften(List.of(STEVE, ALEX))),
                CompletableFuture.runAsync(() -> writeOften(List.of(ALEX, STEVE)))).join());
    }

    private int write(List<List<String>> keys) {
        keys.forEach(key -> written.add(key.get(0)));
        return keys.size();
    }

    private void writeOften(List<List<String>> keys) {
        for (int i = 0; i < 20_000; i++) {
            try (WriteOrder.Ticket ticket = order.ticket(keys)) {
                ticket.write(List::size);
            }
        }
    }
}
