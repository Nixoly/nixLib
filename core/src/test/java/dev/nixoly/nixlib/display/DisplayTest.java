package dev.nixoly.nixlib.display;

import be.seeseemelk.mockbukkit.MockBukkit;
import be.seeseemelk.mockbukkit.ServerMock;
import be.seeseemelk.mockbukkit.entity.PlayerMock;
import dev.nixoly.nixlib.NixLib;
import net.kyori.adventure.bossbar.BossBar;
import net.kyori.adventure.text.Component;
import org.bukkit.scoreboard.DisplaySlot;
import org.bukkit.scoreboard.Objective;
import org.bukkit.scoreboard.Scoreboard;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class DisplayTest {

    private ServerMock server;

    @BeforeEach
    void setUp() {
        server = MockBukkit.mock();
        NixLib.bootstrap(MockBukkit.createMockPlugin("nixlib"));
    }

    @AfterEach
    void tearDown() {
        server.getOnlinePlayers().forEach(p -> {
            Hud.clear(p.getUniqueId());
            Sidebar.forget(p.getUniqueId());
        });
        NixLib.shutdown();
        MockBukkit.unmock();
    }

    @Test
    void sidebarWritesLinesTopDownAndSkipsUnchangedPrefixes() {
        PlayerMock player = server.addPlayer();
        Sidebar sidebar = Sidebar.show(player, Component.text("Stats"));
        Scoreboard board = player.getScoreboard();
        Objective objective = board.getObjective(DisplaySlot.SIDEBAR);

        sidebar.lines(List.of(Component.text("Kills: 1"), Component.text("Deaths: 0")));

        assertThat(objective).isNotNull();
        assertThat(board.getTeam("nixlib_line_0").prefix()).isEqualTo(Component.text("Kills: 1"));
        assertThat(board.getTeam("nixlib_line_1").prefix()).isEqualTo(Component.text("Deaths: 0"));
        assertThat(objective.getScore("§0§r").getScore())
                .isGreaterThan(objective.getScore("§1§r").getScore());
        assertThat(Sidebar.of(player.getUniqueId())).isSameAs(sidebar);

        sidebar.line(3, Component.text("Coins: 5"));
        assertThat(sidebar.size()).isEqualTo(4);
        assertThat(sidebar.line(2)).isEqualTo(Component.empty());

        sidebar.removeLine(0);
        assertThat(sidebar.size()).isEqualTo(3);
        assertThat(sidebar.line(0)).isEqualTo(Component.text("Deaths: 0"));
        assertThat(board.getTeam("nixlib_line_0").prefix()).isEqualTo(Component.text("Deaths: 0"));
        assertThat(objective.getScore("§3§r").getScore()).isZero();

        sidebar.title(Component.text("Season 2"));
        assertThat(objective.displayName()).isEqualTo(Component.text("Season 2"));
    }

    @Test
    void sidebarRejectsTooManyLinesAndRestoresMainBoardOnClose() {
        PlayerMock player = server.addPlayer();
        Sidebar sidebar = Sidebar.show(player, Component.text("x"));
        List<Component> tooMany = new ArrayList<>();
        for (int i = 0; i <= Sidebar.MAX_LINES; i++) {
            tooMany.add(Component.text(i));
        }
        assertThatThrownBy(() -> sidebar.lines(tooMany)).isInstanceOf(IllegalArgumentException.class);

        sidebar.close();
        assertThat(player.getScoreboard()).isSameAs(server.getScoreboardManager().getMainScoreboard());
        assertThat(Sidebar.of(player.getUniqueId())).isNull();
        assertThat(sidebar.isDisplayed()).isFalse();
    }

    @Test
    void actionBarIsResentUntilItExpires() {
        CountingPlayer player = new CountingPlayer(server);
        server.addPlayer(player);

        Hud.actionBar(player, Component.text("Combat"), Duration.ofSeconds(5));
        assertThat(player.actionBars).hasSize(1);
        assertThat(Hud.ticking()).isTrue();

        server.getScheduler().performTicks(41);
        assertThat(player.actionBars).hasSize(2);

        server.getScheduler().performTicks(80);
        assertThat(Hud.tracked()).isZero();
        assertThat(Hud.ticking()).isFalse();
        int sent = player.actionBars.size();
        server.getScheduler().performTicks(60);
        assertThat(player.actionBars).hasSize(sent);
    }

    @Test
    void timedBossBarDrainsAndHides() {
        PlayerMock player = server.addPlayer();
        BossBar bar = BossBar.bossBar(Component.text("Event"), 0.3F, BossBar.Color.RED, BossBar.Overlay.PROGRESS);

        Hud.bossBar(player, bar, Duration.ofSeconds(2), true);
        assertThat(bar.progress()).isEqualTo(1.0F);
        assertThat(player.getBossBars()).contains(bar);

        server.getScheduler().performTicks(21);
        assertThat(bar.progress()).isBetween(0.4F, 0.6F);

        server.getScheduler().performTicks(20);
        assertThat(player.getBossBars()).doesNotContain(bar);
        assertThat(Hud.tracked()).isZero();
    }

    @Test
    void clearHidesEverythingForThePlayer() {
        PlayerMock player = server.addPlayer();
        BossBar bar = BossBar.bossBar(Component.text("a"), 1F, BossBar.Color.BLUE, BossBar.Overlay.PROGRESS);
        Hud.bossBar(player, bar, Duration.ofMinutes(1), false);
        Hud.actionBar(player, Component.text("b"), Duration.ofMinutes(1));

        Hud.clear(player.getUniqueId());

        assertThat(player.getBossBars()).isEmpty();
        assertThat(Hud.tracked()).isZero();
    }

    @Test
    void shutdownTakesEverythingOffTheScreen() {
        PlayerMock player = server.addPlayer();
        Sidebar sidebar = Sidebar.show(player, Component.text("Stats"));
        BossBar bar = BossBar.bossBar(Component.text("a"), 1F, BossBar.Color.BLUE, BossBar.Overlay.PROGRESS);
        Hud.bossBar(player, bar, Duration.ofMinutes(1), false);

        NixLib.shutdown();

        assertThat(player.getBossBars()).isEmpty();
        assertThat(Hud.tracked()).isZero();
        assertThat(player.getScoreboard()).isSameAs(server.getScoreboardManager().getMainScoreboard());
        assertThat(sidebar.isDisplayed()).isFalse();
    }

    private static final class CountingPlayer extends PlayerMock {

        final List<Component> actionBars = new ArrayList<>();

        CountingPlayer(ServerMock server) {
            super(server, "Counter", UUID.randomUUID());
        }

        @Override
        public void sendActionBar(Component message) {
            actionBars.add(message);
        }
    }

    @Test
    void lowerPriorityActionBarWaitsForTheHigherOne() {
        PlayerMock player = server.addPlayer();

        assertThat(Hud.actionBar(player, Component.text("Combat"), Duration.ofSeconds(5), 10)).isTrue();
        assertThat(Hud.actionBar(player, Component.text("Coins +1"), Duration.ofSeconds(2), 0)).isFalse();
        assertThat(Hud.actionBar(player, Component.text("Boss!"), Duration.ofSeconds(2), 10)).isTrue();
    }

    @Test
    void sharedSidebarKeepsTheOtherPluginsScoreboard() {
        PlayerMock player = server.addPlayer();
        Scoreboard foreign = server.getScoreboardManager().getNewScoreboard();
        foreign.registerNewTeam("red");
        player.setScoreboard(foreign);

        Sidebar sidebar = Sidebar.show(player, Component.text("Stats"), true);
        sidebar.lines(List.of(Component.text("Kills: 1")));

        assertThat(sidebar.isShared()).isTrue();
        assertThat(player.getScoreboard()).isSameAs(foreign);
        assertThat(foreign.getObjective(DisplaySlot.SIDEBAR)).isNotNull();

        sidebar.close();

        assertThat(player.getScoreboard()).isSameAs(foreign);
        assertThat(foreign.getTeam("red")).isNotNull();
        assertThat(foreign.getTeam("nixlib_line_0")).isNull();
        assertThat(foreign.getObjective("nixlib_sidebar")).isNull();
    }
}
