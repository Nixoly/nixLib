package dev.nixoly.nixlib.database;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.ToIntFunction;

final class WriteOrder {

    private final Map<List<String>, Turn> turns = new ConcurrentHashMap<>();
    private final AtomicLong numbers = new AtomicLong();

    Ticket ticket(Collection<List<String>> keys) {
        return new Ticket(keys);
    }

    int openKeys() {
        return turns.size();
    }

    final class Ticket implements AutoCloseable {

        private final long number = numbers.incrementAndGet();
        private final Map<List<String>, Turn> taken = new LinkedHashMap<>();

        private Ticket(Collection<List<String>> keys) {
            for (List<String> key : keys) {
                taken.put(key, turns.compute(key, (k, open) -> {
                    Turn turn = open == null ? new Turn(numbers.incrementAndGet()) : open;
                    turn.tickets++;
                    return turn;
                }));
            }
        }

        int write(ToIntFunction<List<List<String>>> write) {
            List<Turn> sorted = new ArrayList<>(taken.values());
            sorted.sort(Comparator.comparingLong(turn -> turn.id));
            sorted.forEach(turn -> turn.lock.lock());
            try {
                List<List<String>> current = new ArrayList<>(taken.size());
                taken.forEach((key, turn) -> {
                    if (turn.newest < number) {
                        current.add(key);
                    }
                });
                if (current.isEmpty()) {
                    return 0;
                }
                int rows = write.applyAsInt(current);
                current.forEach(key -> taken.get(key).newest = number);
                return rows;
            } finally {
                sorted.forEach(turn -> turn.lock.unlock());
            }
        }

        @Override
        public void close() {
            taken.keySet().forEach(key -> turns.compute(key, (k, turn) -> --turn.tickets == 0 ? null : turn));
        }
    }

    private static final class Turn {

        private final long id;
        private final ReentrantLock lock = new ReentrantLock();
        private int tickets;
        private long newest;

        private Turn(long id) {
            this.id = id;
        }
    }
}
