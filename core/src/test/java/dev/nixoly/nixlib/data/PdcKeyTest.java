package dev.nixoly.nixlib.data;

import be.seeseemelk.mockbukkit.MockBukkit;
import be.seeseemelk.mockbukkit.MockPlugin;
import be.seeseemelk.mockbukkit.ServerMock;
import be.seeseemelk.mockbukkit.entity.PlayerMock;
import org.bukkit.GameMode;
import org.bukkit.Material;
import org.bukkit.inventory.ItemStack;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

class PdcKeyTest {

    enum Rank { Vip, ADMIN }

    private ServerMock server;
    private MockPlugin plugin;

    @BeforeEach
    void setUp() {
        server = MockBukkit.mock();
        plugin = MockBukkit.createMockPlugin("nixlib");
    }

    @AfterEach
    void tearDown() {
        MockBukkit.unmock();
    }

    @Test
    void storesUuidAndEnumOnItems() {
        PdcKey<UUID> owner = PdcKey.uuid(plugin, "owner");
        PdcKey<GameMode> mode = PdcKey.enumKey(plugin, "mode", GameMode.class);
        ItemStack sword = new ItemStack(Material.DIAMOND_SWORD);
        UUID id = UUID.randomUUID();

        assertThat(owner.get(sword)).isNull();
        assertThat(owner.has(sword)).isFalse();
        assertThat(owner.set(sword, id)).isTrue();
        assertThat(mode.set(sword, GameMode.CREATIVE)).isTrue();

        assertThat(owner.get(sword)).isEqualTo(id);
        assertThat(mode.get(sword)).isEqualTo(GameMode.CREATIVE);
        assertThat(owner.remove(sword)).isTrue();
        assertThat(owner.remove(sword)).isFalse();
        assertThat(owner.getOrDefault(sword, id)).isEqualTo(id);
    }

    @Test
    void enumNamesKeepTheirCase() {
        PdcKey<Rank> rank = PdcKey.enumKey(plugin, "rank", Rank.class);
        PlayerMock player = server.addPlayer();

        rank.set(player, Rank.Vip);
        assertThat(rank.get(player)).isEqualTo(Rank.Vip);

        PdcKey.string(plugin, "rank").set(player, "admin");
        assertThat(rank.get(player)).isEqualTo(Rank.ADMIN);
    }

    @Test
    void wrongStoredTypeReadsAsMissing() {
        PdcKey<String> asString = PdcKey.string(plugin, "level");
        PdcKey<Integer> asInt = PdcKey.integer(plugin, "level");
        PlayerMock player = server.addPlayer();

        asString.set(player, "ten");
        assertThat(asInt.get(player)).isNull();
        assertThat(asInt.getOrDefault(player, 1)).isEqualTo(1);

        asInt.set(player, 10);
        assertThat(asInt.get(player)).isEqualTo(10);
        asInt.set(player, null);
        assertThat(asInt.has(player)).isFalse();
    }

    @Test
    void booleanAndNumbersRoundTripOnEntities() {
        PlayerMock player = server.addPlayer();
        PdcKey<Boolean> vanished = PdcKey.bool(plugin, "vanished");
        PdcKey<Long> joined = PdcKey.longKey(plugin, "joined");
        PdcKey<Double> balance = PdcKey.doubleKey(plugin, "balance");

        vanished.set(player, true);
        joined.set(player, 1_700_000_000_000L);
        balance.set(player, 12.5D);

        assertThat(vanished.get(player)).isTrue();
        assertThat(joined.get(player)).isEqualTo(1_700_000_000_000L);
        assertThat(balance.get(player)).isEqualTo(12.5D);
        assertThat(vanished).isEqualTo(PdcKey.bool(plugin, "vanished"));
    }

    @Test
    void nullItemReadsAsMissing() {
        PdcKey<String> tag = PdcKey.string(plugin, "tag");
        assertThat(tag.get((ItemStack) null)).isNull();
        assertThat(tag.has((ItemStack) null)).isFalse();
        assertThat(tag.remove((ItemStack) null)).isFalse();
    }
}
