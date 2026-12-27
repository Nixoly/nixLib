package dev.nixoly.nixlib.config;

import be.seeseemelk.mockbukkit.MockBukkit;
import be.seeseemelk.mockbukkit.MockPlugin;
import be.seeseemelk.mockbukkit.ServerMock;
import dev.nixoly.nixlib.NixLib;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BooleanSupplier;

import static org.assertj.core.api.Assertions.assertThat;

class ConfigWatcherTest {

    public static final class WatchedConfig extends Config {
        @dev.nixoly.nixlib.config.annotations.Path("value")
        public int value = 1;

        @dev.nixoly.nixlib.config.annotations.Path("name")
        public String name = "alpha";
    }

    @TempDir
    Path dir;

    private ServerMock server;
    private MockPlugin plugin;
    private ConfigWatcher watcher;

    @BeforeEach
    void setUp() {
        server = MockBukkit.mock();
        plugin = MockBukkit.createMockPlugin("nixlib");
        NixLib.bootstrap(plugin);
        watcher = ConfigWatcher.start(plugin, Duration.ofMillis(100));
    }

    @AfterEach
    void tearDown() {
        watcher.close();
        NixLib.shutdown();
        MockBukkit.unmock();
    }

    @Test
    void reloadsAfterFileChange() throws Exception {
        Path file = dir.resolve("config.yml");
        WatchedConfig config = new WatchedConfig();
        config.load(file);
        AtomicInteger reloads = new AtomicInteger();
        watcher.watch(config, reloads::incrementAndGet);

        write(file, "config-version: 1\nvalue: 5\nname: alpha\n");

        assertThat(await(() -> config.value == 5)).isTrue();
        assertThat(reloads).hasValue(1);
    }

    @Test
    void ignoresOwnWriteBack() throws Exception {
        Path file = dir.resolve("config.yml");
        WatchedConfig config = new WatchedConfig();
        config.load(file);
        AtomicInteger reloads = new AtomicInteger();
        watcher.watch(config, reloads::incrementAndGet);

        write(file, "value: 7\n");

        assertThat(await(() -> config.value == 7)).isTrue();
        assertThat(await(() -> read(file).contains("name: alpha"))).isTrue();
        await(() -> false, 1000);
        assertThat(reloads).hasValue(1);
    }

    @Test
    void editDuringAReloadIsNotLost() throws Exception {
        Path file = dir.resolve("config.yml");
        WatchedConfig config = new WatchedConfig();
        config.load(file);
        AtomicInteger reloads = new AtomicInteger();
        watcher.watch(config, () -> {
            if (reloads.incrementAndGet() == 1) {
                try {
                    write(file, "config-version: 1\nvalue: 9\nname: alpha\n");
                } catch (Exception e) {
                    throw new IllegalStateException(e);
                }
            }
        });

        write(file, "config-version: 1\nvalue: 5\nname: alpha\n");

        assertThat(await(() -> config.value == 9)).isTrue();
    }

    @Test
    void brokenYamlKeepsOldValues() throws Exception {
        Path file = dir.resolve("config.yml");
        WatchedConfig config = new WatchedConfig();
        config.load(file);
        AtomicInteger reloads = new AtomicInteger();
        watcher.watch(config, reloads::incrementAndGet);

        write(file, "config-version: 1\nvalue: [unclosed\n");
        await(() -> false, 800);
        assertThat(config.value).isEqualTo(1);
        assertThat(reloads).hasValue(0);

        write(file, "config-version: 1\nvalue: 3\nname: beta\n");
        assertThat(await(() -> "beta".equals(config.name))).isTrue();
        assertThat(config.value).isEqualTo(3);
    }

    @Test
    void watchesYamlFilesInADirectory() throws Exception {
        Path lang = Files.createDirectories(dir.resolve("lang"));
        write(lang.resolve("en.yml"), "hello: hi\n");
        AtomicInteger reloads = new AtomicInteger();
        watcher.watch(lang, reloads::incrementAndGet);

        write(lang.resolve("notes.txt"), "ignored");
        await(() -> false, 600);
        assertThat(reloads).hasValue(0);

        write(lang.resolve("tr.yml"), "hello: selam\n");
        assertThat(await(() -> reloads.get() == 1)).isTrue();
    }

    private boolean await(BooleanSupplier condition) throws InterruptedException {
        return await(condition, 10_000);
    }

    private boolean await(BooleanSupplier condition, long millis) throws InterruptedException {
        long end = System.currentTimeMillis() + millis;
        while (System.currentTimeMillis() < end) {
            server.getScheduler().performOneTick();
            if (condition.getAsBoolean()) {
                return true;
            }
            Thread.sleep(20);
        }
        return condition.getAsBoolean();
    }

    private static String read(Path file) {
        try {
            return Files.readString(file, StandardCharsets.UTF_8);
        } catch (java.io.IOException e) {
            return "";
        }
    }

    private static void write(Path file, String text) throws Exception {
        Files.writeString(file, text, StandardCharsets.UTF_8);
    }
}
