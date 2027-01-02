package dev.nixoly.nixlib.world;

import be.seeseemelk.mockbukkit.MockBukkit;
import be.seeseemelk.mockbukkit.ServerMock;
import be.seeseemelk.mockbukkit.entity.PlayerMock;
import dev.nixoly.nixlib.NixLib;
import dev.nixoly.nixlib.events.Events;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.event.EventPriority;
import org.bukkit.event.player.PlayerMoveEvent;
import org.bukkit.event.player.PlayerRespawnEvent;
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

    @Test
    void aMoveThatAnotherPluginStopsIsNotAnEntry() {
        Events.listen(PlayerMoveEvent.class).priority(EventPriority.HIGHEST).handler(event -> event.setCancelled(true));
        move(-5, -5, 2, 2);

        assertThat(log).isEmpty();
        assertThat(watcher.regionsOf(player)).isEmpty();
    }

    @Test
    void handlersSeeWhereAnotherPluginSentThePlayer() {
        Events.listen(PlayerMoveEvent.class).priority(EventPriority.HIGHEST)
                .handler(event -> event.setTo(new Location(world, 15, 64, 15)));
        move(-5, -5, 2, 2);

        assertThat(log).containsExactly("enter market");
    }

    @Test
    void aHandlerThatTeleportsLeavesNoStaleRegion() {
        watcher.onEnter((p, region) -> {
            if (region.equals("spawn")) {
                p.teleport(new Location(world, 60, 64, 60));
            }
        });
        move(-5, -5, 7, 7);

        assertThat(log).containsExactly("enter spawn", "leave spawn");
        assertThat(watcher.regionsOf(player)).isEmpty();
    }

    @Test
    void handlersCanAskWhereThePlayerIsNow() {
        List<List<String>> seen = new ArrayList<>();
        watcher.onLeave((p, region) -> seen.add(watcher.regionsOf(p)));
        move(-5, -5, 2, 2);
        move(2, 2, 15, 15);
        player.disconnect();

        assertThat(log).containsExactly("enter spawn", "leave spawn", "enter market", "leave market");
        assertThat(seen).containsExactly(List.of("market"), List.of());
    }

    @Test
    void aFailingHandlerDoesNotSwallowTheOtherRegions() {
        watcher.onEnter((p, region) -> {
            if (region.equals("spawn")) {
                throw new IllegalStateException("broken handler");
            }
        });
        try {
            move(-5, -5, 7, 7);
        } catch (RuntimeException passedOnByTheMock) {
            assertThat(log).containsExactly("enter spawn");
        }
        move(7, 7, 8, 8);

        assertThat(log).containsExactly("enter spawn", "enter market");
    }

    @Test
    void overlappingAreasOfOneRegionCountOnce() {
        regions.add(Cuboid.of("world", -30, 0, -30, -20, 100, -20), "castle");
        regions.add(Cuboid.of("world", -25, 0, -25, -15, 100, -15), "castle");
        move(-5, -5, -22, -22);
        move(-22, -22, -5, -5);

        assertThat(log).containsExactly("enter castle", "leave castle");
    }

    @Test
    void respawningSomewhereElseLeavesTheRegion() {
        move(-5, -5, 2, 2);
        server.getPluginManager().callEvent(new PlayerRespawnEvent(player, new Location(world, 60, 64, 60), false));

        assertThat(log).containsExactly("enter spawn", "leave spawn");
    }

    @Test
    void aPlayerWhoIsTeleportedWhileQuittingStartsFreshOnTheNextJoin() {
        watcher.onLeave((p, region) -> p.teleport(new Location(world, 15, 64, 15)));
        move(-5, -5, 2, 2);
        player.disconnect();

        assertThat(log).containsExactly("enter spawn", "leave spawn");
        assertThat(watcher.regionsOf(player)).isEmpty();
    }

    private PlayerMoveEvent move(double fromX, double fromZ, double toX, double toZ) {
        PlayerMoveEvent event = new PlayerMoveEvent(player, new Location(world, fromX, 64, fromZ), new Location(world, toX, 64, toZ));
        server.getPluginManager().callEvent(event);
        return event;
    }
}
