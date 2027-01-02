package dev.nixoly.nixlib.serializers;

import be.seeseemelk.mockbukkit.MockBukkit;
import be.seeseemelk.mockbukkit.MockUnsafeValues;
import be.seeseemelk.mockbukkit.ServerMock;
import org.bukkit.Material;
import org.bukkit.inventory.ItemStack;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.util.Arrays;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ItemArrayCodecTest {

    private static final class LimitedValues extends MockUnsafeValues {

        @Override
        public byte[] serializeItem(ItemStack item) {
            if (item.getAmount() > 99) {
                throw new IllegalStateException("Value must be within range [1;99]: " + item.getAmount());
            }
            return (item.getType() + " " + item.getAmount()).getBytes(StandardCharsets.UTF_8);
        }

        @Override
        public ItemStack deserializeItem(byte[] data) {
            String[] parts = new String(data, StandardCharsets.UTF_8).split(" ");
            return new ItemStack(Material.valueOf(parts[0]), Integer.parseInt(parts[1]));
        }
    }

    @BeforeEach
    void setUp() {
        LimitedValues values = new LimitedValues();
        MockBukkit.mock(new ServerMock() {
            @Override
            public MockUnsafeValues getUnsafe() {
                return values;
            }
        });
    }

    @AfterEach
    void tearDown() {
        MockBukkit.unmock();
    }

    @Test
    void stacksAboveTheServerLimitKeepTheirAmount() {
        ItemStack[] items = {new ItemStack(Material.DIAMOND_SWORD), null, new ItemStack(Material.STONE, 127), new ItemStack(Material.DIRT, 6400)};

        ItemStack[] read = ItemArrayCodec.decode(ItemArrayCodec.encode(items));

        assertThat(read).containsExactly(items);
        assertThat(items[3].getAmount()).isEqualTo(6400);
    }

    @Test
    void usualStacksStayReadableForOlderVersions() {
        byte[] data = ItemArrayCodec.encode(new ItemStack[]{new ItemStack(Material.STONE, 99), null});

        assertThat(data[2]).isEqualTo((byte) 1);
        assertThat(ItemArrayCodec.decode(data)).containsExactly(new ItemStack(Material.STONE, 99), null);
    }

    @Test
    void damagedDataIsRefused() {
        byte[] data = ItemArrayCodec.encode(new ItemStack[]{new ItemStack(Material.STONE, 200)});

        for (int length = 0; length < data.length; length++) {
            byte[] cut = Arrays.copyOf(data, length);
            assertThatThrownBy(() -> ItemArrayCodec.decode(cut)).isInstanceOf(IllegalArgumentException.class);
        }
    }
}
