package dev.nixoly.nixlib.utils;

import java.time.Duration;
import java.util.Objects;
import java.util.logging.Logger;

public final class LogThrottle {

    private final Logger logger;
    private final Duration interval;
    private final Cooldown<String> quiet = Cooldown.create();

    public LogThrottle(Logger logger, Duration interval) {
        this.logger = Objects.requireNonNull(logger, "logger");
        this.interval = Objects.requireNonNull(interval, "interval");
    }

    public boolean warn(String key, String message) {
        boolean due = quiet.tryAcquire(key, interval);
        if (due) {
            logger.warning(message);
        }
        return due;
    }
}
