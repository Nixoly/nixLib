package dev.nixoly.nixlib.utils;

import net.kyori.adventure.audience.Audience;
import net.kyori.adventure.text.Component;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.logging.Handler;
import java.util.logging.LogRecord;
import java.util.logging.Logger;

import static org.assertj.core.api.Assertions.assertThat;

class DebugLogTest {

    @Test
    void disabledCategoriesNeverBuildTheMessage() {
        List<String> lines = new ArrayList<>();
        DebugLog debug = DebugLog.create(capture(lines)).categories(List.of("Shop", " economy "));
        AtomicInteger built = new AtomicInteger();

        debug.debug("regions", () -> "x" + built.incrementAndGet());
        debug.debug("shop", () -> "bought " + built.incrementAndGet());
        debug.debug("economy", "paid");

        assertThat(built).hasValue(1);
        assertThat(lines).containsExactly("[debug/shop] bought 1", "[debug/economy] paid");
    }

    @Test
    void categoriesMatchInAnyCase() {
        List<String> lines = new ArrayList<>();
        DebugLog debug = DebugLog.create(capture(lines));
        List<Component> seen = new ArrayList<>();
        Audience admin = new Audience() {
            @Override
            public void sendMessage(Component message) {
                seen.add(message);
            }
        };

        assertThat(debug.enabled("Shop")).isFalse();
        debug.enable("Shop");
        debug.debug("Shop", "bought");
        debug.watch(admin, "All");
        debug.debug("Regions", "entered spawn");

        assertThat(debug.enabled("SHOP")).isTrue();
        assertThat(lines).containsExactly("[debug/Shop] bought");
        assertThat(seen).extracting(ColorUtils::stripColor).containsExactly("[debug/Regions] entered spawn");
    }

    @Test
    void watchersGetCategoriesTheyAskedFor() {
        List<String> lines = new ArrayList<>();
        DebugLog debug = DebugLog.create(capture(lines));
        List<Component> seen = new ArrayList<>();
        Audience admin = new Audience() {
            @Override
            public void sendMessage(Component message) {
                seen.add(message);
            }
        };

        debug.watch(admin, "regions");
        debug.debug("regions", "entered spawn");
        debug.debug("shop", "ignored");
        debug.enable("*");
        debug.debug("shop", "now logged");

        assertThat(seen).hasSize(1);
        assertThat(ColorUtils.stripColor(seen.get(0))).isEqualTo("[debug/regions] entered spawn");
        assertThat(lines).containsExactly("[debug/shop] now logged");
    }

    private static Logger capture(List<String> lines) {
        Logger logger = Logger.getAnonymousLogger();
        logger.setUseParentHandlers(false);
        logger.addHandler(new Handler() {
            @Override
            public void publish(LogRecord record) {
                lines.add(record.getMessage());
            }

            @Override
            public void flush() {
            }

            @Override
            public void close() {
            }
        });
        return logger;
    }
}
