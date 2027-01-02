package dev.nixoly.nixlib.config;

import dev.nixoly.nixlib.config.annotations.ConfigVersion;
import dev.nixoly.nixlib.config.annotations.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ConfigReloadTest {

    @ConfigVersion(1)
    static final class Sample extends Config {
        @Path("value") public String value = "alpha";
        @Path("counter") public int counter = 0;

        int onLoadCount;

        @Override
        protected void onLoad() {
            onLoadCount++;
        }
    }

    @Test
    void reloadReadsFileAgain(@TempDir java.nio.file.Path dir) throws Exception {
        java.nio.file.Path file = dir.resolve("r.yml");
        Sample s = new Sample();
        s.load(file);

        Files.writeString(file, "config-version: 1\nvalue: beta\ncounter: 9\n");
        s.reload();

        assertThat(s.value).isEqualTo("beta");
        assertThat(s.counter).isEqualTo(9);
    }

    @Test
    void onLoadFiresEachReload(@TempDir java.nio.file.Path dir) {
        java.nio.file.Path file = dir.resolve("r.yml");
        Sample s = new Sample();
        s.load(file);
        s.reload();
        s.reload();

        assertThat(s.onLoadCount).isEqualTo(3);
    }

    @Test
    void reloadWithoutLoadFails() {
        assertThatThrownBy(() -> new Sample().reload())
                .isInstanceOf(ConfigException.class)
                .hasMessageContaining("no file bound");
    }

    @Test
    void warningsAreClearedBetweenLoads(@TempDir java.nio.file.Path dir) throws Exception {
        java.nio.file.Path file = dir.resolve("r.yml");
        Files.writeString(file, "config-version: 1\n");

        Sample s = new Sample();
        s.load(file);
        assertThat(s.warnings()).isNotEmpty();

        Files.writeString(file, "config-version: 1\nvalue: x\ncounter: 1\n");
        s.reload();
        assertThat(s.warnings()).isEmpty();
    }

    @Test
    void loadAsyncWritesDefaultsAndReadsChanges(@TempDir java.nio.file.Path dir) throws Exception {
        java.nio.file.Path file = dir.resolve("async.yml");
        Sample s = new Sample();

        s.loadAsync(file).get(2, java.util.concurrent.TimeUnit.SECONDS);
        assertThat(Files.readString(file)).contains("value: alpha");

        Files.writeString(file, "config-version: 1\nvalue: gamma\ncounter: 4\n");
        s.reloadAsync().get(2, java.util.concurrent.TimeUnit.SECONDS);

        assertThat(s.value).isEqualTo("gamma");
        assertThat(s.counter).isEqualTo(4);
        assertThat(s.onLoadCount).isEqualTo(2);
    }

    @Test
    void saveAsyncWritesCurrentValues(@TempDir java.nio.file.Path dir) throws Exception {
        java.nio.file.Path file = dir.resolve("save.yml");
        Sample s = new Sample();
        s.load(file);
        s.counter = 12;

        s.saveAsync().get(2, java.util.concurrent.TimeUnit.SECONDS);

        assertThat(Files.readString(file)).contains("counter: 12");
    }

    @Test
    void brokenFileFailsTheFutureAndKeepsValues(@TempDir java.nio.file.Path dir) throws Exception {
        java.nio.file.Path file = dir.resolve("broken.yml");
        Sample s = new Sample();
        s.load(file);
        Files.writeString(file, "value: [unclosed\n");

        assertThat(s.reloadAsync()).failsWithin(java.time.Duration.ofSeconds(2));
        assertThat(s.value).isEqualTo("alpha");
    }

    @Test
    void reloadReadsAFileThatWasBrokenAtTheFirstLoad(@TempDir java.nio.file.Path dir) throws Exception {
        java.nio.file.Path file = dir.resolve("late.yml");
        Files.writeString(file, "value: [unclosed\n");
        Sample sync = new Sample();
        Sample async = new Sample();
        assertThatThrownBy(() -> sync.load(file)).isInstanceOf(ConfigException.class);
        assertThat(async.loadAsync(file)).failsWithin(java.time.Duration.ofSeconds(2));

        assertThatThrownBy(sync::save).isInstanceOf(ConfigException.class).hasMessageContaining("never read");
        assertThat(async.saveAsync()).failsWithin(java.time.Duration.ofSeconds(2));
        assertThat(file).hasContent("value: [unclosed\n");

        Files.writeString(file, "config-version: 1\nvalue: fixed\ncounter: 3\n");
        sync.reload();
        async.reloadAsync().get(2, java.util.concurrent.TimeUnit.SECONDS);
        sync.save();

        assertThat(sync.value).isEqualTo("fixed");
        assertThat(async.value).isEqualTo("fixed");
    }

    @Test
    void unusableAndUnknownValuesStayInACopy(@TempDir java.nio.file.Path dir) throws Exception {
        java.nio.file.Path file = dir.resolve("c.yml");
        for (String own : new String[]{"config-version: 1\nvalue: x\ncounter: many\n", "config-version: 1\nvalu: x\ncounter: 3\n",
                "# ours\nconfig-version: 1\nvalue: x\n"}) {
            Files.writeString(file, own);
            new Sample().load(file);
            assertThat(dir.resolve("c.old.bak")).hasContent(own);

            Files.writeString(file, own + "\n");
            new Sample().loadAsync(file).get(2, java.util.concurrent.TimeUnit.SECONDS);
            assertThat(Files.readString(dir.resolve("c.old.bak"))).isEqualTo(own + "\n");
        }
    }

    @Test
    void completeFilesAreNotRewrittenForTheirNotation(@TempDir java.nio.file.Path dir) throws Exception {
        java.nio.file.Path file = dir.resolve("c.yml");
        String own = "# ours\nconfig-version: 1\nvalue: 1.20\ncounter: 0x10\n";
        Files.writeString(file, own);

        Sample s = new Sample();
        s.load(file);

        assertThat(s.value).isEqualTo("1.20");
        assertThat(s.counter).isEqualTo(16);
        assertThat(Files.readString(file)).isEqualTo(own);
    }

    @Test
    void savingKeepsWhatWasEditedMeanwhile(@TempDir java.nio.file.Path dir) throws Exception {
        java.nio.file.Path file = dir.resolve("c.yml");
        Sample s = new Sample();
        s.load(file);
        s.counter = 1;
        s.save();
        assertThat(dir.toFile().list()).containsExactly("c.yml");

        Files.writeString(file, "config-version: 1\nvalue: edited\ncounter: 1\n");
        s.counter = 2;
        s.save();

        assertThat(Files.readString(file)).contains("counter: 2");
        assertThat(dir.resolve("c.old.bak")).hasContent("config-version: 1\nvalue: edited\ncounter: 1\n");
    }
}
