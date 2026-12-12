package dev.nixoly.nixlib.utils;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;

class FileLogTest {

    @TempDir
    Path folder;

    @Test
    void writesRotatesCompressesAndPrunes() throws IOException {
        Files.writeString(folder.resolve("trades-2026-01-01.log"), "ancient\n");
        Files.writeString(folder.resolve("trades-notes.txt"), "keep\n");
        AtomicReference<Instant> now = new AtomicReference<>(Instant.parse("2026-03-10T23:59:58Z"));
        Clock clock = new Clock() {
            @Override
            public ZoneId getZone() {
                return ZoneOffset.UTC;
            }

            @Override
            public Clock withZone(ZoneId zone) {
                return this;
            }

            @Override
            public Instant instant() {
                return now.get();
            }
        };

        try (FileLog log = FileLog.builder(folder, "trades").keepDays(7).clock(clock).build()) {
            log.log("Steve sold %d diamonds", 3);
            log.flush();
            assertThat(Files.readString(folder.resolve("trades-2026-03-10.log"))).isEqualTo("[23:59:58] Steve sold 3 diamonds"
                    + System.lineSeparator());

            now.set(Instant.parse("2026-03-11T00:00:03Z"));
            log.log("Alex bought a sword");
            log.flush();
        }

        assertThat(folder.resolve("trades-2026-03-10.log.gz")).exists();
        assertThat(folder.resolve("trades-2026-03-10.log")).doesNotExist();
        assertThat(Files.readString(folder.resolve("trades-2026-03-11.log"))).contains("[00:00:03] Alex bought a sword");
        assertThat(folder.resolve("trades-2026-01-01.log")).doesNotExist();
        assertThat(folder.resolve("trades-notes.txt")).exists();
    }
}
