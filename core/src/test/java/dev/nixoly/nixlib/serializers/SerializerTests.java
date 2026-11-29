package dev.nixoly.nixlib.serializers;

import be.seeseemelk.mockbukkit.MockBukkit;
import be.seeseemelk.mockbukkit.ServerMock;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.inventory.ItemStack;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;

class SerializerTests {

    private ServerMock server;
    private World world;

    @BeforeEach
    void setUp() {
        server = MockBukkit.mock();
        MockBukkit.createMockPlugin("nixlib");
        world = server.addSimpleWorld("test-world");
    }

    @AfterEach
    void tearDown() {
        MockBukkit.unmock();
    }

    @Test
    void bukkitDataPassesTheDeserializationFilter() throws Exception {
        java.io.ByteArrayOutputStream bytes = new java.io.ByteArrayOutputStream();
        try (org.bukkit.util.io.BukkitObjectOutputStream out = new org.bukkit.util.io.BukkitObjectOutputStream(bytes)) {
            out.writeObject(java.util.List.of(org.bukkit.Color.fromRGB(10, 20, 30), new Location(world, 1, 2, 3)));
        }
        try (org.bukkit.util.io.BukkitObjectInputStream in = new org.bukkit.util.io.BukkitObjectInputStream(
                new java.io.ByteArrayInputStream(bytes.toByteArray()))) {
            in.setObjectInputFilter(ItemStackSerializer.FILTER);

            assertThat(in.readObject()).isEqualTo(java.util.List.of(
                    org.bukkit.Color.fromRGB(10, 20, 30), new Location(world, 1, 2, 3)));
        }
    }

    @Test
    void refusesToDeserializeClassesOutsideBukkitData() throws Exception {
        java.io.ByteArrayOutputStream bytes = new java.io.ByteArrayOutputStream();
        try (java.io.ObjectOutputStream out = new java.io.ObjectOutputStream(bytes)) {
            out.writeObject(java.net.URI.create("http://example.org"));
        }
        String payload = java.util.Base64.getEncoder().encodeToString(bytes.toByteArray());

        assertThat(ItemStackSerializer.fromBase64(payload)).isEmpty();
    }

    @Test
    void rejectsArraysWithABogusLength() throws Exception {
        java.io.ByteArrayOutputStream bytes = new java.io.ByteArrayOutputStream();
        try (java.io.ObjectOutputStream out = new java.io.ObjectOutputStream(bytes)) {
            out.writeInt(-5);
        }
        String negative = java.util.Base64.getEncoder().encodeToString(bytes.toByteArray());

        assertThat(ItemStackSerializer.fromBase64Array(negative)).isEmpty();
        assertThat(ItemStackSerializer.fromBase64("not base64 at all!")).isEmpty();
    }

    @Test
    void locationRoundTrip() {
        Location loc = new Location(world, 1.5, 64.0, -7.25, 90f, -45f);
        String encoded = LocationSerializer.toString(loc);
        Optional<Location> decoded = LocationSerializer.fromString(encoded);

        assertThat(decoded).isPresent();
        Location restored = decoded.get();
        assertThat(restored.getWorld()).isSameAs(world);
        assertThat(restored.getX()).isEqualTo(1.5);
        assertThat(restored.getY()).isEqualTo(64.0);
        assertThat(restored.getZ()).isEqualTo(-7.25);
        assertThat(restored.getYaw()).isEqualTo(90f);
        assertThat(restored.getPitch()).isEqualTo(-45f);
    }

    @Test
    void garbageLocationStringRejected() {
        assertThat(LocationSerializer.fromString(null)).isEmpty();
        assertThat(LocationSerializer.fromString("")).isEmpty();
        assertThat(LocationSerializer.fromString("world;notnum;1;2")).isEmpty();
    }

    @Test
    void itemStackBase64ProducesNonEmptyString() {
        ItemStack original = new ItemStack(Material.DIAMOND_SWORD, 3);
        String encoded = ItemStackSerializer.toBase64(original);

        assertThat(encoded).isNotBlank();
    }

    @Test
    void itemStackArrayProducesNonEmptyString() {
        ItemStack[] arr = new ItemStack[] {
                new ItemStack(Material.STONE),
                null,
                new ItemStack(Material.GOLD_INGOT, 5)
        };
        String encoded = ItemStackSerializer.toBase64Array(arr);
        assertThat(encoded).isNotBlank();
    }

    @Test
    void corruptItemStackRejected() {
        assertThat(ItemStackSerializer.fromBase64("not-base64!!!")).isEmpty();
        assertThat(ItemStackSerializer.fromBase64Array("bad")).isEmpty();
    }
}
