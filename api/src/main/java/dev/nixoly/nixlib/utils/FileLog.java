package dev.nixoly.nixlib.utils;

import dev.nixoly.nixlib.NixLib;
import dev.nixoly.nixlib.concurrent.TaskQueue;

import java.io.BufferedWriter;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.OutputStreamWriter;
import java.nio.charset.StandardCharsets;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.time.Clock;
import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.Objects;
import java.util.zip.GZIPOutputStream;

public final class FileLog implements AutoCloseable {

    private static final DateTimeFormatter DAY = DateTimeFormatter.ISO_LOCAL_DATE;

    private final Path folder;
    private final String prefix;
    private final int keepDays;
    private final boolean compress;
    private final DateTimeFormatter lineTime;
    private final Clock clock;
    private final TaskQueue queue;
    private final LogThrottle warnings = new LogThrottle(NixLib.logger(), Duration.ofMinutes(1));
    private BufferedWriter writer;
    private LocalDate openDay;

    private FileLog(Builder builder) {
        this.folder = builder.folder;
        this.prefix = builder.prefix;
        this.keepDays = builder.keepDays;
        this.compress = builder.compress;
        this.lineTime = builder.lineTime;
        this.clock = builder.clock;
        this.queue = new TaskQueue("nixlib-filelog-" + prefix, NixLib.isBootstrapped() ? NixLib.logger() : null);
    }

    public static Builder builder(Path folder, String prefix) {
        return new Builder(folder, prefix);
    }

    public void log(String line) {
        Objects.requireNonNull(line, "line");
        LocalDateTime now = LocalDateTime.now(clock);
        queue.execute(() -> write(now, line));
    }

    public void log(String format, Object... args) {
        log(String.format(format, args));
    }

    public Path currentFile() {
        return file(LocalDate.now(clock));
    }

    public void flush() {
        queue.submit(this::flushNow).join();
    }

    @Override
    public void close() {
        queue.execute(this::closeWriter);
        queue.close();
    }

    private void write(LocalDateTime now, String line) {
        try {
            LocalDate day = now.toLocalDate();
            if (writer == null || day.isAfter(openDay)) {
                rotate(day);
            }
            writer.write('[');
            writer.write(lineTime.format(now));
            writer.write("] ");
            writer.write(line);
            writer.newLine();
            if (queue.pending() <= 1) {
                writer.flush();
            }
        } catch (IOException e) {
            warnings.warn("write", "Could not write " + prefix + " log: " + e.getMessage());
            closeWriter();
        }
    }

    private void rotate(LocalDate day) throws IOException {
        LocalDate previous = openDay;
        closeWriter();
        Files.createDirectories(folder);
        writer = new BufferedWriter(new OutputStreamWriter(
                Files.newOutputStream(file(day), StandardOpenOption.CREATE, StandardOpenOption.APPEND), StandardCharsets.UTF_8));
        openDay = day;
        if (compress && previous != null) {
            gzip(file(previous));
        }
        prune(day);
    }

    private void prune(LocalDate today) {
        if (keepDays <= 0) {
            return;
        }
        LocalDate oldest = today.minusDays(keepDays - 1L);
        try (DirectoryStream<Path> files = Files.newDirectoryStream(folder, prefix + "-*.log*")) {
            for (Path path : files) {
                LocalDate day = dayOf(path.getFileName().toString());
                if (day != null && day.isBefore(oldest)) {
                    Files.deleteIfExists(path);
                } else if (compress && day != null && day.isBefore(today) && path.toString().endsWith(".log")) {
                    gzip(path);
                }
            }
        } catch (IOException e) {
            warnings.warn("prune", "Could not prune " + prefix + " logs: " + e.getMessage());
        }
    }

    LocalDate dayOf(String fileName) {
        int start = prefix.length() + 1;
        int end = fileName.indexOf(".log", start);
        if (end < 0) {
            return null;
        }
        try {
            return LocalDate.parse(fileName.substring(start, end), DAY);
        } catch (DateTimeParseException e) {
            return null;
        }
    }

    private void gzip(Path source) {
        Path target = source.resolveSibling(source.getFileName() + ".gz");
        if (!Files.exists(source) || Files.exists(target)) {
            return;
        }
        Path part = source.resolveSibling(source.getFileName() + ".gz.part");
        try {
            try (InputStream in = Files.newInputStream(source);
                 OutputStream out = new GZIPOutputStream(Files.newOutputStream(part))) {
                in.transferTo(out);
            }
            Files.move(part, target);
            Files.delete(source);
        } catch (IOException e) {
            warnings.warn("compress", "Could not compress " + source.getFileName() + ": " + e.getMessage());
        }
    }

    private Path file(LocalDate day) {
        return folder.resolve(prefix + "-" + DAY.format(day) + ".log");
    }

    private void flushNow() {
        if (writer != null) {
            try {
                writer.flush();
            } catch (IOException e) {
                warnings.warn("flush", "Could not flush " + prefix + " log: " + e.getMessage());
            }
        }
    }

    private void closeWriter() {
        if (writer != null) {
            try {
                writer.close();
            } catch (IOException e) {
                warnings.warn("close", "Could not close " + prefix + " log: " + e.getMessage());
            }
            writer = null;
            openDay = null;
        }
    }

    public static final class Builder {

        private final Path folder;
        private final String prefix;
        private int keepDays = 14;
        private boolean compress = true;
        private DateTimeFormatter lineTime = DateTimeFormatter.ofPattern("HH:mm:ss");
        private Clock clock = Clock.systemDefaultZone();

        private Builder(Path folder, String prefix) {
            this.folder = Objects.requireNonNull(folder, "folder");
            if (prefix == null || !prefix.matches("[A-Za-z0-9_.-]+")) {
                throw new IllegalArgumentException("log prefix must be a plain file name: " + prefix);
            }
            this.prefix = prefix;
        }

        public Builder keepDays(int days) {
            this.keepDays = days;
            return this;
        }

        public Builder compressOldFiles(boolean compress) {
            this.compress = compress;
            return this;
        }

        public Builder timeFormat(String pattern) {
            this.lineTime = DateTimeFormatter.ofPattern(pattern);
            return this;
        }

        Builder clock(Clock clock) {
            this.clock = clock;
            return this;
        }

        public FileLog build() {
            return new FileLog(this);
        }
    }
}
