package dev.nixoly.nixlib.bench;

import be.seeseemelk.mockbukkit.MockBukkit;
import be.seeseemelk.mockbukkit.MockPlugin;
import be.seeseemelk.mockbukkit.entity.PlayerMock;
import dev.nixoly.nixlib.messages.Messages;
import net.kyori.adventure.text.Component;
import org.openjdk.jmh.annotations.Benchmark;
import org.openjdk.jmh.annotations.BenchmarkMode;
import org.openjdk.jmh.annotations.Mode;
import org.openjdk.jmh.annotations.OutputTimeUnit;
import org.openjdk.jmh.annotations.Scope;
import org.openjdk.jmh.annotations.Setup;
import org.openjdk.jmh.annotations.State;
import org.openjdk.jmh.annotations.TearDown;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Locale;
import java.util.concurrent.TimeUnit;

@State(Scope.Benchmark)
@BenchmarkMode(Mode.AverageTime)
@OutputTimeUnit(TimeUnit.NANOSECONDS)
public class MessagesBenchmark {

    private static final String LANG = """
            prefix: "&8[&bServer&8] "
            welcome: "{prefix}&7Welcome back, have fun!"
            paid: "{prefix}&7You paid &e{amount} &7to &b{player}&7."
            fancy: "{prefix}<gradient:red:gold>Season 4</gradient> &7starts in &e{time}"
            """;

    private Messages messages;
    private PlayerMock player;
    private int amount;

    @Setup
    public void setUp() throws IOException {
        player = MockBukkit.mock().addPlayer("Steve");
        player.setLocale(Locale.GERMANY);
        MockPlugin plugin = MockBukkit.createMockPlugin("bench");
        Path lang = plugin.getDataFolder().toPath().resolve("lang");
        Files.createDirectories(lang);
        Files.writeString(lang.resolve("en.yml"), LANG);
        messages = Messages.builder(plugin).build();
    }

    @TearDown
    public void tearDown() {
        MockBukkit.unmock();
    }

    @Benchmark
    public Component plainMessage() {
        return messages.get(player, "welcome");
    }

    @Benchmark
    public Component messageWithTwoValues() {
        return messages.get(player, "paid", "amount", amount++, "player", "Alex");
    }

    @Benchmark
    public Component gradientMessageWithValue() {
        return messages.get(player, "fancy", "time", amount++);
    }
}
