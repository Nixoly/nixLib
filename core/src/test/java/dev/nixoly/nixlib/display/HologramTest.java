package dev.nixoly.nixlib.display;

import be.seeseemelk.mockbukkit.MockBukkit;
import be.seeseemelk.mockbukkit.ServerMock;
import dev.nixoly.nixlib.NixLib;
import org.bukkit.Location;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.lang.ref.Reference;
import java.lang.reflect.Field;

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

    private static void collectWorld(Location location) throws Exception {
        Field world = Location.class.getDeclaredField("world");
        world.setAccessible(true);
        ((Reference<?>) world.get(location)).clear();
    }
}
