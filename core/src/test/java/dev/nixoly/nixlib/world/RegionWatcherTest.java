package dev.nixoly.nixlib.world;

import be.seeseemelk.mockbukkit.MockBukkit;
import be.seeseemelk.mockbukkit.ServerMock;
import be.seeseemelk.mockbukkit.entity.PlayerMock;
import dev.nixoly.nixlib.NixLib;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.event.player.PlayerMoveEvent;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class RegionWatcherTest {

    private ServerMock server;
    private World world;
    private PlayerMock player;
    private final RegionIndex<String> regions = new RegionIndex<>();
    private final List<String> log = new ArrayList<>();
    private RegionWatcher<String> watcher;

    @BeforeEach
    void setUp() {
        server = MockBukkit.mock();
        NixLib.bootstrap(MockBukkit.createMockPlugin("nixlib"));
        world = server.addSimpleWorld("world");
        player = server.addPlayer();
        regions.add(Cuboid.of("world", 0, 0, 0, 9, 100, 9), "spawn");
        regions.add(Cuboid.of("world", 5, 0, 5, 20, 100, 20), "market");
        regions.add(Cuboid.of("world", 30, 0, 30, 40, 100, 40), "vault");
        watcher = RegionWatcher.watch(regions)
                .onEnter((p, region) -> log.add("enter " + region))
                .onLeave((p, region) -> log.add("leave " + region))
                .canEnter((p, region) -> !region.equals("vault") || p.hasPermission("vault.enter"))
                .start();
    }

    @AfterEach
    void tearDown() {
        watcher.close();
        NixLib.shutdown();
        MockBukkit.unmock();
    }

    @Test
    void firesEnterAndLeaveAsPlayersCrossBorders() {
        move(-5, -5, 2, 2);
        move(2, 2, 6, 6);
        move(6, 6, 6.5, 6.5);
        move(6.5, 6.5, 15, 15);
        move(15, 15, 25, 25);

        assertThat(log).containsExactly("enter spawn", "enter market", "leave spawn", "leave market");
        assertThat(watcher.regionsOf(player)).isEmpty();
    }

    @Test
    void deniedEntryCancelsTheMove() {
        PlayerMoveEvent blocked = move(25, 25, 35, 35);

        assertThat(blocked.isCancelled()).isTrue();
        assertThat(log).isEmpty();

        player.addAttachment(MockBukkit.createMockPlugin(), "vault.enter", true);
        assertThat(move(25, 25, 35, 35).isCancelled()).isFalse();
        assertThat(log).containsExactly("enter vault");
    }

    @Test
    void quittingLeavesEveryRegion() {
        move(-5, -5, 7, 7);
        player.disconnect();

        assertThat(log).containsExactly("enter spawn", "enter market", "leave spawn", "leave market");
    }

    private PlayerMoveEvent move(double fromX, double fromZ, double toX, double toZ) {
        PlayerMoveEvent event = new PlayerMoveEvent(player, new Location(world, fromX, 64, fromZ), new Location(world, toX, 64, toZ));
        server.getPluginManager().callEvent(event);
        return event;
    }
}
