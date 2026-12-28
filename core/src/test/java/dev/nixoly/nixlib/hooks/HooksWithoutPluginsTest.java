package dev.nixoly.nixlib.hooks;

import be.seeseemelk.mockbukkit.MockBukkit;
import be.seeseemelk.mockbukkit.ServerMock;
import be.seeseemelk.mockbukkit.entity.PlayerMock;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

class HooksWithoutPluginsTest {

    private PlayerMock player;

    @BeforeEach
    void setUp() {
        ServerMock server = MockBukkit.mock();
        server.addSimpleWorld("world");
        player = server.addPlayer();
    }

    @AfterEach
    void tearDown() {
        MockBukkit.unmock();
    }

    @Test
    void missingWorldGuardRestrictsNothing() {
        assertThat(WorldGuardHook.available()).isFalse();
        assertThat(WorldGuardHook.registerFlag("elytra-target", true)).isFalse();
        assertThat(WorldGuardHook.regions(player.getLocation())).isEmpty();
        assertThat(WorldGuardHook.inRegion(player.getLocation(), "spawn")).isFalse();
        assertThat(WorldGuardHook.flag(player.getLocation(), player, "pvp")).isNull();
        assertThat(WorldGuardHook.hasRegions(player.getWorld(), 0, 0)).isFalse();
        assertThat(WorldGuardHook.bounds(player.getWorld(), "spawn")).isNull();
        assertThat(WorldGuardHook.canBuild(player, player.getLocation())).isTrue();
        assertThat(WorldGuardHook.canPvp(player, player)).isTrue();
    }

    @Test
    void floodgateIdsAreBedrockWithoutThePlugin() {
        assertThat(BedrockPlayers.isBedrock(player)).isFalse();
        assertThat(BedrockPlayers.isBedrock(new UUID(0L, 0x901F2F3A4B5CL))).isTrue();
        assertThat(BedrockPlayers.isBedrock(new UUID(0L, 0L))).isFalse();
    }
}
