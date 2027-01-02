package dev.nixoly.nixlib.config.yaml;

import org.yaml.snakeyaml.error.YAMLException;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.FileSystemException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.attribute.PosixFileAttributeView;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import java.util.zip.CRC32;

public final class YamlFiles {

    private static final int MOVE_ATTEMPTS = 12;
    private static final Pattern COMMENT = Pattern.compile("(?m)(?:^\\uFEFF?|[ \\t])#[# \\t]*([^#\\s].*)$");

    private YamlFiles() {}

    public static boolean sameContent(String a, String b) {
        if (a == null || b == null) return a == b;
        return normalize(a).equals(normalize(b));
    }

    public static void writeAtomically(Path file, String text) throws IOException {
        Path target = Files.isSymbolicLink(file) ? file.toRealPath() : file.toAbsolutePath();
        Path dir = target.getParent();
        if (dir != null) Files.createDirectories(dir);
        Path temp = Files.createTempFile(dir, target.getFileName().toString(), ".tmp");
        try {
            Files.writeString(temp, text, StandardCharsets.UTF_8);
            keepPermissions(target, temp);
            replace(temp, target);
        } finally {
            Files.deleteIfExists(temp);
        }
    }

    public static Path rewrite(Path file, String before, String after) throws IOException {
        return rewrite(file, before, after, null);
    }

    public static Path rewrite(Path file, String before, String after, String versionKey) throws IOException {
        Path copy = null;
        if (before != null && !(keepsValues(before, after, versionKey) && comments(after).containsAll(comments(before)))) {
            copy = backup(file, "old");
            Files.copy(file, copy, StandardCopyOption.REPLACE_EXISTING);
        }
        writeAtomically(file, after);
        return copy;
    }

    public static boolean keepsValues(String before, String after) {
        return keepsValues(before, after, null);
    }

    public static boolean keepsValues(String before, String after, String versionKey) {
        try {
            Map<String, Object> own = YamlReader.readAsWritten(before, true);
            own.remove(versionKey);
            return keeps(own, YamlReader.readAsWritten(after, true));
        } catch (YAMLException | IllegalStateException unreadable) {
            return false;
        }
    }

    public static Path backup(Path file, String tag) {
        String name = file.getFileName().toString();
        int dot = name.lastIndexOf('.');
        return file.resolveSibling((dot < 0 ? name : name.substring(0, dot)) + "." + tag + ".bak");
    }

    public static String changedSince(Path file, long checksum) throws IOException {
        if (!Files.exists(file)) {
            return null;
        }
        String text = new String(Files.readAllBytes(file), StandardCharsets.UTF_8);
        return checksum(text) == checksum ? null : text;
    }

    public static String readOrNull(Path file) {
        try {
            return Files.exists(file) ? Files.readString(file, StandardCharsets.UTF_8) : null;
        } catch (IOException e) {
            return null;
        }
    }

    public static long checksum(String text) {
        CRC32 crc = new CRC32();
        crc.update(text.getBytes(StandardCharsets.UTF_8));
        return crc.getValue();
    }

    private static boolean keeps(Object before, Object after) {
        if (before instanceof Map<?, ?> old && after instanceof Map<?, ?> now) {
            return old.entrySet().stream().allMatch(entry -> now.containsKey(entry.getKey())
                    && keeps(entry.getValue(), now.get(entry.getKey())));
        }
        if (before instanceof List<?> old && after instanceof List<?> now) {
            return old.size() == now.size() && IntStream.range(0, old.size()).allMatch(i -> keeps(old.get(i), now.get(i)));
        }
        if (before == null || after == null || before instanceof Map<?, ?> || before instanceof Collection<?>) {
            return before == null;
        }
        if (after instanceof List<?> now) {
            return now.isEmpty() ? before.toString().isBlank() : keeps(List.of(before), now);
        }
        Object left = PlainScalar.resolve(before, null);
        Object right = PlainScalar.resolve(after, null);
        if (left instanceof Number a && right instanceof Number b
                && Double.compare(a.doubleValue(), b.doubleValue()) == 0 && a.longValue() == b.longValue()) {
            return true;
        }
        return left.equals(right) || before.toString().equalsIgnoreCase(after.toString());
    }

    private static Set<String> comments(String yaml) {
        return COMMENT.matcher(yaml).results().map(comment -> comment.group(1).trim()).collect(Collectors.toSet());
    }

    private static void keepPermissions(Path target, Path temp) {
        PosixFileAttributeView from = Files.getFileAttributeView(target, PosixFileAttributeView.class);
        if (from == null || !Files.exists(target)) {
            return;
        }
        try {
            Files.setPosixFilePermissions(temp, from.readAttributes().permissions());
        } catch (IOException | UnsupportedOperationException ignored) {
        }
    }

    private static void replace(Path temp, Path target) throws IOException {
        for (int attempt = 1; ; attempt++) {
            try {
                move(temp, target);
                return;
            } catch (FileSystemException e) {
                if (attempt == MOVE_ATTEMPTS) {
                    throw e;
                }
                try {
                    Thread.sleep(attempt * 15L);
                } catch (InterruptedException interrupted) {
                    Thread.currentThread().interrupt();
                    throw e;
                }
            }
        }
    }

    private static void move(Path temp, Path target) throws IOException {
        try {
            Files.move(temp, target, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
        } catch (AtomicMoveNotSupportedException e) {
            Files.move(temp, target, StandardCopyOption.REPLACE_EXISTING);
        }
    }

    private static String normalize(String s) {
        String body = !s.isEmpty() && s.charAt(0) == '﻿' ? s.substring(1) : s;
        return body.indexOf('\r') < 0 ? body : body.replace("\r\n", "\n");
    }
}
