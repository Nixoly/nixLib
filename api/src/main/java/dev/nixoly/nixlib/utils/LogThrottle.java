package dev.nixoly.nixlib.utils;

import java.time.Duration;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;
import java.util.logging.Logger;

public final class LogThrottle {

    private final Logger logger;
    private final long intervalNanos;
    private final Map<String, Long> last = new ConcurrentHashMap<>();

    public LogThrottle(Logger logger, Duration interval) {
        this.logger = Objects.requireNonNull(logger, "logger");
        this.intervalNanos = interval.toNanos();
    }

    public boolean warn(String key, String message) {
        long now = System.nanoTime();
        boolean[] due = new boolean[1];
        last.compute(key, (k, previous) -> {
            due[0] = previous == null || now - previous >= intervalNanos;
            return due[0] ? (Long) now : previous;
        });
        if (due[0]) {
            logger.warning(message);
        }
        return due[0];
    }
}
