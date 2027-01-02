package dev.nixoly.nixlib.display;

import be.seeseemelk.mockbukkit.MockBukkit;
import be.seeseemelk.mockbukkit.ServerMock;
import be.seeseemelk.mockbukkit.entity.PlayerMock;
import dev.nixoly.nixlib.NixLib;
import net.kyori.adventure.bossbar.BossBar;
import net.kyori.adventure.text.Component;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class SharedBossBarTest {

    private static final class BarPlayer extends PlayerMock {

        private final Set<BossBar> bars = new HashSet<>();

        BarPlayer(ServerMock server, String name) {
            super(server, name, UUID.nameUUIDFromBytes(name.getBytes(StandardCharsets.UTF_8)));
        }

        @Override
        public void showBossBar(BossBar bar) {
            bars.add(bar);
        }

        @Override
        public void hideBossBar(BossBar bar) {
            bars.remove(bar);
        }

        BossBar only() {
            assertThat(bars).hasSize(1);
            return bars.iterator().next();
        }
    }

    private final Map<String, Double> progress = new HashMap<>(Map.of("Alex", 0.25, "Steve", 7D));
    private final Set<String> hidden = new HashSet<>();
    private ServerMock server;
    private BarPlayer alex;
    private BarPlayer steve;
    private SharedBossBar bar;

    @BeforeEach
    void setUp() {
        server = MockBukkit.mock();
        NixLib.bootstrap(MockBukkit.createMockPlugin("nixlib"));
        alex = join("Alex");
        steve = join("Steve");
        bar = SharedBossBar.builder(player -> Component.text("Hi " + player.getName()))
                .progress(player -> progress.get(player.getName()))
                .visibleTo(player -> !hidden.contains(player.getName()))
                .refreshEvery(Duration.ofMillis(500))
                .start();
        server.getScheduler().performTicks(1);
    }

    @AfterEach
    void tearDown() {
        bar.close();
        NixLib.shutdown();
        MockBukkit.unmock();
    }

    @Test
    void everyPlayerSeesTheirOwnTextAndProgress() {
        assertThat(alex.only().name()).isEqualTo(Component.text("Hi Alex"));
        assertThat(alex.only().progress()).isEqualTo(0.25F);
        assertThat(steve.only().progress()).isEqualTo(1F);

        progress.put("Alex", 0.5);
        BossBar before = alex.only();
        server.getScheduler().performTicks(10);

        assertThat(alex.only()).isSameAs(before);
        assertThat(before.progress()).isEqualTo(0.5F);
    }

    @Test
    void filterHidesAndShowsTheBar() {
        hidden.add("Alex");
        server.getScheduler().performTicks(10);
        assertThat(alex.bars).isEmpty();
        assertThat(bar.viewers()).containsExactly(steve.getUniqueId());

        hidden.clear();
        server.getScheduler().performTicks(10);
        assertThat(alex.bars).hasSize(1);
    }

    @Test
    void quittersAreForgottenAndCloseHidesTheBar() {
        steve.disconnect();
        server.getScheduler().performTicks(10);
        assertThat(bar.viewers()).containsExactly(alex.getUniqueId());

        bar.close();
        server.getScheduler().performTicks(20);
        assertThat(alex.bars).isEmpty();
        assertThat(bar.viewers()).isEmpty();
    }

    @Test
    void rejoinBeforeTheNextRefreshShowsTheBarAgain() {
        steve.disconnect();
        BarPlayer back = join("Steve");
        server.getScheduler().performTicks(10);

        assertThat(back.only().name()).isEqualTo(Component.text("Hi Steve"));
        assertThat(bar.viewers()).hasSize(2);
    }

    @Test
    void progressWithoutAValueShowsAnEmptyBar() {
        progress.put("Alex", 0D / 0D);
        server.getScheduler().performTicks(10);

        assertThat(alex.only().progress()).isZero();
    }

    @Test
    void failureForOnePlayerLeavesTheOthersAlone() {
        progress.remove("Alex");
        progress.put("Steve", 0.75);

        assertThatThrownBy(() -> bar.refresh()).isInstanceOf(NullPointerException.class);

        assertThat(steve.only().progress()).isEqualTo(0.75F);
    }

    @Test
    void shutdownHidesTheBar() {
        NixLib.shutdown();

        assertThat(alex.bars).isEmpty();
        assertThat(steve.bars).isEmpty();
    }

    private BarPlayer join(String name) {
        BarPlayer player = new BarPlayer(server, name);
        server.addPlayer(player);
        return player;
    }
}
