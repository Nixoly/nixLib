package dev.nixoly.nixlib.utils;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;
import java.util.logging.Handler;
import java.util.logging.LogRecord;
import java.util.logging.Logger;
import java.util.zip.GZIPInputStream;
import java.util.zip.GZIPOutputStream;

import static org.assertj.core.api.Assertions.assertThat;

class FileLogTest {

    @TempDir
    Path folder;

    private final AtomicReference<Instant> now = new AtomicReference<>(Instant.parse("2026-03-10T23:59:58Z"));
    private final Clock clock = new Clock() {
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

    @Test
    void writesRotatesCompressesAndPrunes() throws IOException {
        Files.writeString(folder.resolve("trades-2026-01-01.log"), "ancient\n");
        Files.writeString(folder.resolve("trades-notes.txt"), "keep\n");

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

    @Test
    void lateLineAtMidnightKeepsTheArchive() throws IOException {
        try (FileLog log = open()) {
            log.log("first");
            log.log("second");
            now.set(Instant.parse("2026-03-11T00:00:00Z"));
            log.log("new day");
            now.set(Instant.parse("2026-03-10T23:59:59Z"));
            log.log("late");
            now.set(Instant.parse("2026-03-11T00:00:01Z"));
            log.log("next");
        }

        assertThat(unzip("trades-2026-03-10.log.gz")).containsSubsequence("first", "second");
        assertThat(Files.readString(folder.resolve("trades-2026-03-11.log"))).containsSubsequence("new day", "late", "next");
    }

    @Test
    void existingArchiveIsNotReplaced() throws IOException {
        try (OutputStream out = new GZIPOutputStream(Files.newOutputStream(folder.resolve("trades-2026-03-09.log.gz")))) {
            out.write("whole day".getBytes(StandardCharsets.UTF_8));
        }
        Files.writeString(folder.resolve("trades-2026-03-09.log"), "one more line");

        try (FileLog log = open()) {
            log.log("today");
        }

        assertThat(unzip("trades-2026-03-09.log.gz")).isEqualTo("whole day");
        assertThat(folder.resolve("trades-2026-03-09.log")).hasContent("one more line");
    }

    @ParameterizedTest
    @ValueSource(strings = {"trades-2026-03-10.log.gz", "trades-2026-03-10.log.gz.part"})
    void failedCompressionLosesNoLine(String blocked) throws IOException {
        Files.createDirectory(folder.resolve(blocked));
        try (FileLog log = open()) {
            log.log("first");
            now.set(Instant.parse("2026-03-11T00:00:00Z"));
            log.log("new day");
        }

        assertThat(Files.readString(folder.resolve("trades-2026-03-10.log"))).contains("first");
        assertThat(Files.readString(folder.resolve("trades-2026-03-11.log"))).contains("new day");
    }

    @Test
    void halfASurrogatePairDoesNotBreakTheFile() throws IOException {
        try (FileLog log = open()) {
            log.log("cut \ud83d");
            log.log("whole \ud83d\ude00");
        }

        assertThat(Files.readAllLines(folder.resolve("trades-2026-03-10.log")))
                .containsExactly("[23:59:58] cut ?", "[23:59:58] whole \ud83d\ude00");
    }

    @Test
    void unwritableFolderIsReportedOnce() throws IOException {
        List<String> warnings = new ArrayList<>();
        Handler handler = new Handler() {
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
        };
        Path file = Files.createFile(folder.resolve("taken"));
        Logger.getLogger("nixLib").addHandler(handler);
        try (FileLog log = FileLog.builder(file, "trades").build()) {
            for (int i = 0; i < 20; i++) {
                log.log("line " + i);
            }
        } finally {
            Logger.getLogger("nixLib").removeHandler(handler);
        }

        assertThat(warnings).hasSize(1).first().asString().startsWith("Could not write trades log: ");
    }

    private FileLog open() {
        return FileLog.builder(folder, "trades").clock(clock).build();
    }

    private String unzip(String name) throws IOException {
        try (InputStream in = new GZIPInputStream(Files.newInputStream(folder.resolve(name)))) {
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
    }
}
