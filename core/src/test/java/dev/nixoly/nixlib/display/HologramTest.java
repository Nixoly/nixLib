package dev.nixoly.nixlib.display;

import be.seeseemelk.mockbukkit.MockBukkit;
import be.seeseemelk.mockbukkit.ServerMock;
import be.seeseemelk.mockbukkit.entity.PlayerMock;
import dev.nixoly.nixlib.NixLib;
import dev.nixoly.nixlib.scheduler.Scheduler;
import net.kyori.adventure.text.Component;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.entity.Entity;
import org.bukkit.entity.TextDisplay;
import org.bukkit.plugin.Plugin;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.lang.ref.Reference;
import java.lang.reflect.Field;
import java.lang.reflect.Proxy;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;

class HologramTest {

    private ServerMock server;

    @BeforeEach
    void setUp() {
        server = MockBukkit.mock();
        NixLib.bootstrap(MockBukkit.createMockPlugin());
    }

    @AfterEach
    void tearDown() {
        NixLib.shutdown();
        MockBukkit.unmock();
    }

    @Test
    void removeAllReachesEveryHologramAfterAWorldIsGone() throws Exception {
        Hologram[] holograms = new Hologram[6];
        for (int i = 0; i < holograms.length; i++) {
            Location at = new Location(server.addSimpleWorld("world" + i), 5000, 80, 5000);
            holograms[i] = Hologram.at(at).text("before").show();
            if (i % 2 == 0) {
                collectWorld(at);
            }
        }

        Hologram.removeAll();

        for (Hologram hologram : holograms) {
            hologram.line(0, "after");
            assertThat(hologram.lines()).extracting(Object::toString).noneMatch(line -> line.contains("after"));
        }
    }

    @Test
    void hologramCanMoveOutOfAWorldThatIsGone() throws Exception {
        Location arena = new Location(server.addSimpleWorld("arena"), 5000, 80, 5000);
        Location lobby = new Location(server.addSimpleWorld("lobby"), 5000, 80, 5000);
        Hologram hologram = Hologram.at(arena).text("hi").show();
        collectWorld(arena);

        hologram.moveTo(lobby);

        assertThat(hologram.location()).isEqualTo(lobby);
    }

    @Test
    void personalHologramIsHiddenAgainAfterARelog() {
        TextDisplay display = fake(TextDisplay.class, null);
        World world = fake(World.class, display);
        Scheduler scheduler = NixLib.get().scheduler();
        HologramEntities entities = new HologramEntities(new Location(world, 0, 80, 0),
                List.of(HologramLine.text(Component.text("hi"))), new HologramStyle(1F, 48F, false, false, null), true, false);
        Viewer before = new Viewer(server);
        server.addPlayer(before);
        entities.showOnlyTo(scheduler, Set.of(Viewer.ID));
        before.disconnect();

        Viewer after = new Viewer(server);
        server.addPlayer(after);
        entities.showOnlyTo(scheduler, Set.of(Viewer.ID));
        assertThat(after.visible).containsExactly(display);

        entities.showOnlyTo(scheduler, Set.of());
        assertThat(after.visible).isEmpty();
    }

    @Test
    void linesChangedByTwoThreadsAreBothKept() throws Exception {
        Hologram hologram = Hologram.at(new Location(server.addSimpleWorld("world"), 5000, 80, 5000)).text("a", "b").show();
        int rounds = 3_000;
        CyclicBarrier round = new CyclicBarrier(2);
        Thread other = new Thread(() -> {
            for (int i = 0; i < rounds; i++) {
                await(round);
                hologram.line(1, HologramLine.text(Component.text(i)));
                await(round);
            }
        });
        other.setDaemon(true);
        other.start();

        for (int i = 0; i < rounds; i++) {
            await(round);
            hologram.line(0, HologramLine.text(Component.text(i)));
            await(round);
            HologramLine expected = HologramLine.text(Component.text(i));
            assertThat(hologram.lines()).containsExactly(expected, expected);
        }
    }

    private static void await(CyclicBarrier barrier) {
        try {
            barrier.await(10, TimeUnit.SECONDS);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    private static <T> T fake(Class<T> type, Object spawned) {
        return type.cast(Proxy.newProxyInstance(type.getClassLoader(), new Class<?>[]{type}, (self, method, args) -> switch (method.getName()) {
            case "spawn" -> spawned;
            case "equals" -> self == args[0];
            case "hashCode" -> System.identityHashCode(self);
            default -> null;
        }));
    }

    private static final class Viewer extends PlayerMock {

        static final UUID ID = UUID.randomUUID();

        private final Set<Entity> visible = new HashSet<>();

        Viewer(ServerMock server) {
            super(server, "Steve", ID);
        }

        @Override
        public boolean canSee(Entity entity) {
            return visible.contains(entity);
        }

        @Override
        public void showEntity(Plugin plugin, Entity entity) {
            visible.add(entity);
        }

        @Override
        public void hideEntity(Plugin plugin, Entity entity) {
            visible.remove(entity);
        }
    }

    private static void collectWorld(Location location) throws Exception {
        Field world = Location.class.getDeclaredField("world");
        world.setAccessible(true);
        ((Reference<?>) world.get(location)).clear();
    }
}
