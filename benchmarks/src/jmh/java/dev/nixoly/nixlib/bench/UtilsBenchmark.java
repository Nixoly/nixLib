package dev.nixoly.nixlib.bench;

import dev.nixoly.nixlib.utils.ColorUtils;
import dev.nixoly.nixlib.utils.HexColors;
import dev.nixoly.nixlib.utils.LogThrottle;
import dev.nixoly.nixlib.utils.NumberUtils;
import dev.nixoly.nixlib.utils.StringUtils;
import dev.nixoly.nixlib.utils.TimeUtils;
import net.kyori.adventure.text.Component;
import org.bukkit.Material;
import org.openjdk.jmh.annotations.Benchmark;
import org.openjdk.jmh.annotations.BenchmarkMode;
import org.openjdk.jmh.annotations.Mode;
import org.openjdk.jmh.annotations.OutputTimeUnit;
import org.openjdk.jmh.annotations.Scope;
import org.openjdk.jmh.annotations.Setup;
import org.openjdk.jmh.annotations.State;

import java.time.Duration;
import java.util.concurrent.TimeUnit;
import java.util.logging.Logger;

@State(Scope.Thread)
@BenchmarkMode(Mode.AverageTime)
@OutputTimeUnit(TimeUnit.NANOSECONDS)
public class UtilsBenchmark {

    private LogThrottle throttle;
    private long counter;

    @Setup
    public void setUp() {
        Logger quiet = Logger.getAnonymousLogger();
        quiet.setUseParentHandlers(false);
        throttle = new LogThrottle(quiet, Duration.ofHours(1));
        throttle.warn("db", "down");
    }

    @Benchmark
    public Component parseFreshLine() {
        return ColorUtils.parse("&7Balance: &#ff8800" + counter++);
    }

    @Benchmark
    public String convertMixedLine() {
        return ColorUtils.convertLegacy("<bold>Shop</bold> &7Kills: &f42 &8| &#ff8800Coins: &e1,250");
    }

    @Benchmark
    public String stripPlainName() {
        return ColorUtils.stripColor("Player" + (counter++ & 4095));
    }

    @Benchmark
    public String compactNumber() {
        return NumberUtils.formatCompact(1_000L + (counter++ * 7919L & 0xFFFFFFFL));
    }

    @Benchmark
    public String commaNumber() {
        return NumberUtils.formatWithCommas(counter++ * 7919L & 0xFFFFFFFL);
    }

    @Benchmark
    public String prettyMaterial() {
        return StringUtils.prettyEnum(Material.LIGHT_BLUE_STAINED_GLASS_PANE);
    }

    @Benchmark
    public String wrappedLore() {
        return StringUtils.wrap("Right click to open the shop and browse every item on sale today", 24).get(0);
    }

    @Benchmark
    public String durationText() {
        return TimeUtils.format(Duration.ofSeconds(counter++ & 0xFFFFF));
    }

    @Benchmark
    public String hexInput() {
        return HexColors.normalize("#ff8800");
    }

    @Benchmark
    public boolean suppressedWarning() {
        return throttle.warn("db", "down");
    }
}
