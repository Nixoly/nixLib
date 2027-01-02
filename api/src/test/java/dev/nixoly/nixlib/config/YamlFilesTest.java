package dev.nixoly.nixlib.config;

import dev.nixoly.nixlib.config.yaml.YamlFiles;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.DisabledOnOs;
import org.junit.jupiter.api.condition.OS;
import org.junit.jupiter.api.io.TempDir;

import java.io.InputStream;
import java.nio.file.FileSystem;
import java.nio.file.FileSystems;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;

class YamlFilesTest {

    @TempDir
    Path dir;

    @Test
    void writesWhileAnotherReaderBrieflyHoldsTheFile() throws Exception {
        Path file = Files.writeString(dir.resolve("config.yml"), "old");
        InputStream reader = Files.newInputStream(file);
        Thread release = new Thread(() -> {
            try {
                Thread.sleep(60);
                reader.close();
            } catch (Exception e) {
                throw new IllegalStateException(e);
            }
        });
        release.start();

        YamlFiles.writeAtomically(file, "new");
        release.join();

        assertThat(file).hasContent("new");
        try (Stream<Path> files = Files.list(dir)) {
            assertThat(files.toList()).isEqualTo(List.of(file));
        }
    }

    @Test
    void oneValueCountsAsAListOfOne() {
        assertThat(YamlFiles.keepsValues("worlds: lobby\naliases: ''\n", "worlds: [lobby]\naliases: []\n")).isTrue();
        assertThat(YamlFiles.keepsValues("worlds: lobby\n", "worlds: [spawn]\n")).isFalse();
        assertThat(YamlFiles.keepsValues("worlds: lobby\n", "worlds: []\n")).isFalse();
    }

    @Test
    @DisabledOnOs(OS.WINDOWS)
    void keepsLinks() throws Exception {
        Path file = Files.writeString(dir.resolve("config.yml"), "old");
        Path link = Files.createSymbolicLink(dir.resolve("link.yml"), file);

        YamlFiles.writeAtomically(link, "new");

        assertThat(Files.isSymbolicLink(link)).isTrue();
        assertThat(file).hasContent("new");
    }

    @Test
    void keepsPermissions() throws Exception {
        try (FileSystem posix = FileSystems.newFileSystem(dir.resolve("posix.zip"),
                Map.of("create", "true", "enablePosixFileAttributes", "true"))) {
            Path file = Files.writeString(posix.getPath("/config.yml"), "old");
            for (String mode : List.of("rw-rw-r--", "rw-------")) {
                Files.setPosixFilePermissions(file, PosixFilePermissions.fromString(mode));
                YamlFiles.writeAtomically(file, "new " + mode);
                assertThat(Files.readString(file)).isEqualTo("new " + mode);
                assertThat(PosixFilePermissions.toString(Files.getPosixFilePermissions(file))).isEqualTo(mode);
            }
        }
    }
}
