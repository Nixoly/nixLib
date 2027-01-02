package dev.nixoly.nixlib.data;

import be.seeseemelk.mockbukkit.MockBukkit;
import be.seeseemelk.mockbukkit.MockUnsafeValues;
import be.seeseemelk.mockbukkit.ServerMock;
import be.seeseemelk.mockbukkit.entity.PlayerMock;
import dev.nixoly.nixlib.NixLib;
import io.papermc.paper.entity.TeleportFlag;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.event.player.PlayerTeleportEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;
import org.jetbrains.annotations.NotNull;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.EnumSet;
import java.util.concurrent.CompletableFuture;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class PlayerSnapshotTest {

    private ServerMock server;
    private PlayerMock player;

    @BeforeEach
    void setUp() {
        ItemValues values = new ItemValues();
        server = MockBukkit.mock(new ServerMock() {
            @Override
            public MockUnsafeValues getUnsafe() {
                return values;
            }
        });
        NixLib.bootstrap(MockBukkit.createMockPlugin("nixlib"));
        player = addPlayer("Alex");
    }

    private PlayerMock addPlayer(String name) {
        PlayerMock created = new FullPlayer(server, name);
        server.addPlayer(created);
        return created;
    }

    private static final class ItemValues extends MockUnsafeValues {

        @Override
        public byte[] serializeItem(ItemStack item) {
            return (item.getType() + " " + item.getAmount()).getBytes(StandardCharsets.UTF_8);
        }

        @Override
        public ItemStack deserializeItem(byte[] data) {
            String[] parts = new String(data, StandardCharsets.UTF_8).split(" ");
            return new ItemStack(Material.valueOf(parts[0]), Integer.parseInt(parts[1]));
        }
    }

    private static final class FullPlayer extends PlayerMock {

        private float exhaustion;

        FullPlayer(ServerMock server, String name) {
            super(server, name);
        }

        @Override
        public float getExhaustion() {
            return exhaustion;
        }

        @Override
        public void setExhaustion(float value) {
            this.exhaustion = value;
        }

        @Override
        public double getMaxHealth() {
            PotionEffect boost = getPotionEffect(PotionEffectType.HEALTH_BOOST);
            return boost == null ? 20.0 : 24.0 + 4.0 * boost.getAmplifier();
        }

        @Override
        public @NotNull CompletableFuture<Boolean> teleportAsync(@NotNull Location location,
                                                                 PlayerTeleportEvent.@NotNull TeleportCause cause,
                                                                 TeleportFlag @NotNull ... flags) {
            return CompletableFuture.completedFuture(teleport(location, cause));
        }
    }

    @AfterEach
    void tearDown() {
        NixLib.shutdown();
        MockBukkit.unmock();
    }

    private void dressUp() {
        player.getInventory().setItem(0, new ItemStack(Material.DIAMOND_SWORD));
        player.getInventory().setItem(8, new ItemStack(Material.BREAD, 12));
        player.getInventory().setHelmet(new ItemStack(Material.IRON_HELMET));
        player.getInventory().setHeldItemSlot(8);
        player.getEnderChest().setItem(3, new ItemStack(Material.EMERALD, 4));
        player.setLevel(7);
        player.setExp(0.5F);
        player.setHealth(9.0);
        player.setFoodLevel(6);
        player.setGameMode(GameMode.ADVENTURE);
        player.addPotionEffect(new PotionEffect(PotionEffectType.SPEED, 600, 1));
    }

    @Test
    void restoresInventoryAndStats() {
        dressUp();
        Location saved = player.getLocation().clone();
        PlayerSnapshot snapshot = PlayerSnapshot.capture(player);

        PlayerSnapshot.reset(player);
        player.setGameMode(GameMode.SURVIVAL);
        player.teleport(saved.clone().add(50, 0, 50));

        assertThat(snapshot.restore(player).join()).isTrue();
        assertSameAsDressed(player);
        assertThat(player.getLocation().getX()).isEqualTo(saved.getX());
        assertThat(player.getLocation().getZ()).isEqualTo(saved.getZ());
    }

    @Test
    void encodeRoundTrip() {
        dressUp();
        player.getInventory().clear();
        player.getEnderChest().clear();
        player.setExhaustion(1.5F);
        byte[] bytes = PlayerSnapshot.capture(player).encode();
        PlayerMock other = addPlayer("Steve");
        other.getInventory().setItem(0, new ItemStack(Material.DIRT));

        PlayerSnapshot decoded = PlayerSnapshot.decode(bytes);

        assertThat(decoded.restore(other).join()).isTrue();
        assertThat(other.getInventory().getItem(0)).isNull();
        assertThat(other.getLevel()).isEqualTo(7);
        assertThat(other.getExp()).isEqualTo(0.5F);
        assertThat(other.getHealth()).isEqualTo(9.0);
        assertThat(other.getFoodLevel()).isEqualTo(6);
        assertThat(other.getExhaustion()).isEqualTo(1.5F);
        assertThat(other.getGameMode()).isEqualTo(GameMode.ADVENTURE);
        assertThat(other.getPotionEffect(PotionEffectType.SPEED).getAmplifier()).isEqualTo(1);
        assertThat(decoded.location()).isEqualTo(player.getLocation());
        assertThatThrownBy(() -> PlayerSnapshot.decode(new byte[]{1, 2, 3, 4, 5}))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void resetClearsPlayer() {
        dressUp();

        PlayerSnapshot.reset(player);

        assertThat(player.getInventory().getItem(0)).isNull();
        assertThat(player.getInventory().getHelmet()).isNull();
        assertThat(player.getActivePotionEffects()).isEmpty();
        assertThat(player.getHealth()).isEqualTo(20.0);
        assertThat(player.getFoodLevel()).isEqualTo(20);
        assertThat(player.getLevel()).isZero();
    }

    @Test
    void restoresOnlyTheRequestedParts() {
        dressUp();
        PlayerSnapshot snapshot = PlayerSnapshot.capture(player);
        PlayerSnapshot.reset(player);

        snapshot.restore(player, EnumSet.of(PlayerSnapshot.Part.INVENTORY)).join();

        assertThat(player.getInventory().getItem(0)).isEqualTo(new ItemStack(Material.DIAMOND_SWORD));
        assertThat(player.getLevel()).isZero();
        assertThat(player.getActivePotionEffects()).isEmpty();
    }

    @Test
    void itemLiftedAfterTheCaptureIsNotDoubled() {
        player.getInventory().setItem(0, new ItemStack(Material.DIAMOND, 10));
        PlayerSnapshot snapshot = PlayerSnapshot.capture(player);
        player.setItemOnCursor(player.getInventory().getItem(0));
        player.getInventory().setItem(0, null);

        snapshot.restore(player, EnumSet.of(PlayerSnapshot.Part.INVENTORY)).join();

        assertThat(player.getInventory().getItem(0)).isEqualTo(new ItemStack(Material.DIAMOND, 10));
        assertThat(player.getItemOnCursor().getType()).isEqualTo(Material.AIR);
    }

    @Test
    void itemOnTheCursorComesBack() {
        player.setItemOnCursor(new ItemStack(Material.DIAMOND, 10));
        PlayerSnapshot snapshot = PlayerSnapshot.capture(player);
        PlayerMock other = addPlayer("Steve");

        PlayerSnapshot.reset(player);
        snapshot.restore(player).join();
        PlayerSnapshot.decode(snapshot.encode()).restore(other).join();

        assertThat(player.getItemOnCursor()).isEqualTo(new ItemStack(Material.DIAMOND, 10));
        assertThat(other.getItemOnCursor()).isEqualTo(new ItemStack(Material.DIAMOND, 10));
    }

    @Test
    void snapshotsOfOlderVersionsStillLoad() {
        PlayerSnapshot old = PlayerSnapshot.decode(Base64.getDecoder().decode(
                "TlhQUwEAAAAFTkkBKQAAAAAFTkkBGwAAAAAAAAAABz8AAAAAAAAAQCIAAAAAAAAAAAAGQKAAAD/AAAD////sAAABLAAJQURWRU5U"
                        + "VVJFAAABJ/KOmdpbRT6Qt6NnOB+jjgAAAAAAAAAAQBQAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAQAPbWluZWNyYWZ0OnNw"
                        + "ZWVkAAACWAAAAAEBAQE="));
        player.setItemOnCursor(new ItemStack(Material.DIRT));

        old.restore(player).join();

        assertThat(player.getLevel()).isEqualTo(7);
        assertThat(player.getHealth()).isEqualTo(9.0);
        assertThat(player.getGameMode()).isEqualTo(GameMode.ADVENTURE);
        assertThat(player.getPotionEffect(PotionEffectType.SPEED).getAmplifier()).isEqualTo(1);
        assertThat(player.getItemOnCursor().getType()).isEqualTo(Material.AIR);
    }

    @Test
    void healthFromAHealthBoostComesBack() {
        player.addPotionEffect(new PotionEffect(PotionEffectType.HEALTH_BOOST, 600, 1));
        player.setHealth(28.0);
        PlayerSnapshot snapshot = PlayerSnapshot.capture(player);
        PlayerSnapshot.reset(player);

        snapshot.restore(player).join();

        assertThat(player.getHealth()).isEqualTo(28.0);
    }

    @Test
    void snapshotOfADeadPlayerDoesNotKill() {
        player.setHealth(0.0);
        PlayerSnapshot snapshot = PlayerSnapshot.capture(player);
        PlayerMock other = addPlayer("Steve");

        snapshot.restore(other).join();

        assertThat(other.isDead()).isFalse();
        assertThat(other.getHealth()).isEqualTo(1.0);
    }

    @Test
    void restoreFromAnotherThreadWaitsForTheServerThread() {
        dressUp();
        PlayerSnapshot snapshot = PlayerSnapshot.capture(player);
        PlayerSnapshot.reset(player);

        CompletableFuture<Boolean> restored = CompletableFuture.supplyAsync(() -> snapshot.restore(player)).join();
        assertThat(restored).isNotDone();
        server.getScheduler().performOneTick();

        assertThat(restored).isCompletedWithValue(true);
        assertSameAsDressed(player);
    }

    @Test
    void restoreFailsWhenThePlayerLeftOrThePluginIsDisabled() {
        PlayerSnapshot snapshot = PlayerSnapshot.capture(player);

        CompletableFuture<Boolean> left = CompletableFuture.supplyAsync(() -> snapshot.restore(player)).join();
        player.disconnect();
        server.getScheduler().performOneTick();
        assertThat(left).isCompletedExceptionally();

        server.getPluginManager().disablePlugin(NixLib.get().plugin());
        assertThat(CompletableFuture.supplyAsync(() -> snapshot.restore(player)).join()).isCompletedExceptionally();
    }

    private static void assertSameAsDressed(PlayerMock target) {
        assertThat(target.getInventory().getItem(0)).isEqualTo(new ItemStack(Material.DIAMOND_SWORD));
        assertThat(target.getInventory().getItem(8)).isEqualTo(new ItemStack(Material.BREAD, 12));
        assertThat(target.getInventory().getHelmet()).isEqualTo(new ItemStack(Material.IRON_HELMET));
        assertThat(target.getInventory().getHeldItemSlot()).isEqualTo(8);
        assertThat(target.getEnderChest().getItem(3)).isEqualTo(new ItemStack(Material.EMERALD, 4));
        assertThat(target.getLevel()).isEqualTo(7);
        assertThat(target.getExp()).isEqualTo(0.5F);
        assertThat(target.getHealth()).isEqualTo(9.0);
        assertThat(target.getFoodLevel()).isEqualTo(6);
        assertThat(target.getGameMode()).isEqualTo(GameMode.ADVENTURE);
        assertThat(target.getPotionEffect(PotionEffectType.SPEED)).isNotNull();
        assertThat(target.getPotionEffect(PotionEffectType.SPEED).getAmplifier()).isEqualTo(1);
    }
}
