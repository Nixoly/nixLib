package dev.nixoly.nixlib.utils;

import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.logging.Handler;
import java.util.logging.LogRecord;
import java.util.logging.Logger;

import static org.assertj.core.api.Assertions.assertThat;

class LogThrottleTest {

    private final List<String> lines = new ArrayList<>();
    private final Logger logger = Logger.getAnonymousLogger();

    LogThrottleTest() {
        logger.setUseParentHandlers(false);
        logger.addHandler(new Handler() {
            @Override
            public void publish(LogRecord line) {
                lines.add(line.getMessage());
            }

            @Override
            public void flush() {
            }

            @Override
            public void close() {
            }
        });
    }

    @Test
    void logsEachKeyOncePerInterval() throws Exception {
        LogThrottle throttle = new LogThrottle(logger, Duration.ofMillis(80));

        assertThat(throttle.warn("db", "first")).isTrue();
        assertThat(throttle.warn("db", "second")).isFalse();
        assertThat(throttle.warn("redis", "other")).isTrue();
        Thread.sleep(120);
        assertThat(throttle.warn("db", "third")).isTrue();

        assertThat(lines).containsExactly("first", "other", "third");
    }

    @Test
    void zeroIntervalNeverHoldsBack() {
        LogThrottle throttle = new LogThrottle(logger, Duration.ZERO);

        assertThat(throttle.warn("db", "a")).isTrue();
        assertThat(throttle.warn("db", "b")).isTrue();
    }
}
