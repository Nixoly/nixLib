package dev.nixoly.nixlib.bench;

import dev.nixoly.nixlib.utils.Cooldown;
import dev.nixoly.nixlib.world.Cuboid;
import dev.nixoly.nixlib.world.RegionIndex;
import org.openjdk.jmh.annotations.Benchmark;
import org.openjdk.jmh.annotations.BenchmarkMode;
import org.openjdk.jmh.annotations.Mode;
import org.openjdk.jmh.annotations.OutputTimeUnit;
import org.openjdk.jmh.annotations.Scope;
import org.openjdk.jmh.annotations.Setup;
import org.openjdk.jmh.annotations.State;

import java.time.Duration;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.TimeUnit;

@State(Scope.Benchmark)
@BenchmarkMode(Mode.AverageTime)
@OutputTimeUnit(TimeUnit.NANOSECONDS)
public class WorldBenchmark {

    private final RegionIndex<String> regions = new RegionIndex<>();
    private final Cooldown<UUID> cooldown = Cooldown.create();
    private final UUID[] players = new UUID[200];

    @Setup
    public void setUp() {
        for (int i = 0; i < 50; i++) {
            int x = (i % 10) * 200;
            int z = (i / 10) * 200;
            regions.add(Cuboid.of("world", x, 0, z, x + 120, 255, z + 120), "region-" + i);
        }
        regions.add(Cuboid.of("world", -30_000, 0, -30_000, 30_000, 255, 30_000), "wilderness");
        for (int i = 0; i < players.length; i++) {
            players[i] = UUID.randomUUID();
        }
    }

    @Benchmark
    public String regionLookup() {
        ThreadLocalRandom random = ThreadLocalRandom.current();
        return regions.first("world", random.nextInt(2000), 64, random.nextInt(1000));
    }

    @Benchmark
    public boolean cooldownAcquire() {
        UUID id = players[ThreadLocalRandom.current().nextInt(players.length)];
        return cooldown.tryAcquire(id, Duration.ofMillis(500));
    }
}
