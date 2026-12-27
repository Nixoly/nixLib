package dev.nixoly.nixlib.config;

import dev.nixoly.nixlib.config.yaml.YamlFiles;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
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
}
