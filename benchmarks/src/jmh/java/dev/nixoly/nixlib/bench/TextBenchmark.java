package dev.nixoly.nixlib.bench;

import dev.nixoly.nixlib.placeholders.PlaceholderRegistry;
import dev.nixoly.nixlib.utils.ColorUtils;
import net.kyori.adventure.text.Component;
import org.openjdk.jmh.annotations.Benchmark;
import org.openjdk.jmh.annotations.BenchmarkMode;
import org.openjdk.jmh.annotations.Mode;
import org.openjdk.jmh.annotations.OutputTimeUnit;
import org.openjdk.jmh.annotations.Scope;
import org.openjdk.jmh.annotations.Setup;
import org.openjdk.jmh.annotations.State;

import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;

@State(Scope.Benchmark)
@BenchmarkMode(Mode.AverageTime)
@OutputTimeUnit(TimeUnit.NANOSECONDS)
public class TextBenchmark {

    private static final String SIDEBAR_LINE = "&7Kills: &f%kills% &8| &#ff8800Coins: &e%coins%";
    private static final String MINI_LINE = "<gradient:red:gold>Season 4</gradient> <gray>play.example.net";

    private final AtomicLong counter = new AtomicLong();
    private PlaceholderRegistry registry;

    @Setup
    public void setUp() {
        registry = new PlaceholderRegistry()
                .register("kills", (player, arg) -> "42")
                .register("coins", (player, arg) -> "1,250");
    }

    @Benchmark
    public Component translateCachedLine() {
        return ColorUtils.translate(SIDEBAR_LINE);
    }

    @Benchmark
    public Component translateFreshLine() {
        return ColorUtils.translate("&7Position: &f" + counter.incrementAndGet());
    }

    @Benchmark
    public Component parseLegacyCached() {
        return ColorUtils.parse(SIDEBAR_LINE);
    }

    @Benchmark
    public Component miniMessageRepeated() {
        return ColorUtils.miniMessage(MINI_LINE);
    }

    @Benchmark
    public String placeholdersTwoTokens() {
        return registry.apply(null, SIDEBAR_LINE);
    }

    @Benchmark
    public String placeholdersNoKnownToken() {
        return registry.apply(null, "&7Online: %server_online% players");
    }

    @Benchmark
    public Component sidebarLineRendered() {
        return ColorUtils.translate(registry.apply(null, SIDEBAR_LINE));
    }
}
