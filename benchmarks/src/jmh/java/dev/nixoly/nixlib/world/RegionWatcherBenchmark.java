package dev.nixoly.nixlib.world;

import be.seeseemelk.mockbukkit.MockBukkit;
import be.seeseemelk.mockbukkit.ServerMock;
import be.seeseemelk.mockbukkit.entity.PlayerMock;
import dev.nixoly.nixlib.NixLib;
import org.bukkit.Location;
import org.bukkit.World;
import org.openjdk.jmh.annotations.Benchmark;
import org.openjdk.jmh.annotations.BenchmarkMode;
import org.openjdk.jmh.annotations.Mode;
import org.openjdk.jmh.annotations.OutputTimeUnit;
import org.openjdk.jmh.annotations.Scope;
import org.openjdk.jmh.annotations.Setup;
import org.openjdk.jmh.annotations.State;
import org.openjdk.jmh.annotations.TearDown;

import java.util.concurrent.TimeUnit;

@State(Scope.Benchmark)
@BenchmarkMode(Mode.AverageTime)
@OutputTimeUnit(TimeUnit.NANOSECONDS)
public class RegionWatcherBenchmark {

    private RegionWatcher<String> watcher;
    private PlayerMock player;
    private Location a;
    private Location aNudged;
    private Location b;
    private Location c;
    private boolean flip;

    @Setup
    public void setUp() {
        ServerMock server = MockBukkit.mock();
        NixLib.bootstrap(MockBukkit.createMockPlugin("bench"));
        World world = server.addSimpleWorld("world");
        player = server.addPlayer();
        RegionIndex<String> regions = new RegionIndex<>();
        for (int i = 0; i < 50; i++) {
            int x = (i % 10) * 200;
            int z = (i / 10) * 200;
            regions.add(Cuboid.of("world", x, 0, z, x + 120, 255, z + 120), "region-" + i);
        }
        regions.add(Cuboid.of("world", -30_000, 0, -30_000, 30_000, 255, 30_000), "wilderness");
        watcher = RegionWatcher.watch(regions).onEnter((p, r) -> { }).onLeave((p, r) -> { });
        a = new Location(world, 10.2, 64, 10.2);
        aNudged = new Location(world, 10.7, 64, 10.4);
        b = new Location(world, 11.5, 64, 10.5);
        c = new Location(world, 150.5, 64, 10.5);
        watcher.move(player, null, a);
    }

    @TearDown
    public void tearDown() {
        NixLib.shutdown();
        MockBukkit.unmock();
    }

    @Benchmark
    public boolean moveInsideBlock() {
        return watcher.move(player, a, aNudged);
    }

    @Benchmark
    public boolean moveSameRegions() {
        flip = !flip;
        return flip ? watcher.move(player, a, b) : watcher.move(player, b, a);
    }

    @Benchmark
    public boolean moveAcrossBorder() {
        flip = !flip;
        return flip ? watcher.move(player, a, c) : watcher.move(player, c, a);
    }
}
