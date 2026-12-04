package dev.nixoly.nixlib.world;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class RegionIndexTest {

    @Test
    void cuboidNormalisesCornersAndChecksBounds() {
        Cuboid box = Cuboid.of("world", 10, 70, -5, 0, 60, 5);

        assertThat(box.minX()).isZero();
        assertThat(box.maxY()).isEqualTo(70);
        assertThat(box.volume()).isEqualTo(11L * 11 * 11);
        assertThat(box.contains("world", 0, 60, -5)).isTrue();
        assertThat(box.contains("world", 10, 70, 5)).isTrue();
        assertThat(box.contains("world", 11, 65, 0)).isFalse();
        assertThat(box.contains("nether", 5, 65, 0)).isFalse();
    }

    @Test
    void parsesWhatItSerializes() {
        Cuboid box = Cuboid.of("spawn", -16, 0, -16, 15, 255, 15);
        assertThat(Cuboid.parse(box.serialize())).isEqualTo(box);
        assertThat(Cuboid.parse(" spawn ; 15,255,15 ; -16,0,-16 ")).isEqualTo(box);
        assertThatThrownBy(() -> Cuboid.parse("spawn;1,2")).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void intersectsAndContainsOtherCuboids() {
        Cuboid big = Cuboid.of("w", 0, 0, 0, 100, 100, 100);
        Cuboid inner = Cuboid.of("w", 10, 10, 10, 20, 20, 20);
        Cuboid touching = Cuboid.of("w", 100, 100, 100, 120, 120, 120);
        Cuboid apart = Cuboid.of("w", 101, 0, 0, 120, 10, 10);

        assertThat(big.contains(inner)).isTrue();
        assertThat(big.intersects(touching)).isTrue();
        assertThat(big.intersects(apart)).isFalse();
        assertThat(big.expand(1).intersects(apart)).isTrue();
        assertThat(inner.shift(5, 0, 0).minX()).isEqualTo(15);
    }

    @Test
    void findsRegionsAcrossChunkBordersAndNegativeCoordinates() {
        RegionIndex<String> index = new RegionIndex<>();
        index.add(Cuboid.of("world", -20, 0, -20, 20, 100, 20), "spawn");
        index.add(Cuboid.of("world", 5, 0, 5, 8, 100, 8), "shop");
        index.add(Cuboid.of("nether", -20, 0, -20, 20, 100, 20), "hell");

        assertThat(index.first("world", -17, 50, -1)).isEqualTo("spawn");
        assertThat(index.first("world", 6, 50, 6)).isEqualTo("spawn");
        assertThat(atAll(index, "world", 6, 50, 6)).containsExactly("spawn", "shop");
        assertThat(index.first("world", 21, 50, 0)).isNull();
        assertThat(index.first("world", 0, 101, 0)).isNull();
        assertThat(index.first("the_end", 0, 50, 0)).isNull();
        assertThat(index.first("nether", 0, 50, 0)).isEqualTo("hell");
    }

    @Test
    void hugeRegionsGoToTheLinearListAndStillMatch() {
        RegionIndex<String> index = new RegionIndex<>();
        Cuboid world = Cuboid.of("world", -30_000, -64, -30_000, 30_000, 320, 30_000);
        assertThat(world.chunkCount()).isGreaterThan(RegionIndex.LARGE_REGION_CHUNKS);
        index.add(world, "border");
        index.add(Cuboid.of("world", 0, 0, 0, 3, 3, 3), "tiny");

        assertThat(atAll(index, "world", 1, 1, 1)).containsExactly("tiny", "border");
        assertThat(index.first("world", 29_999, 0, -29_999)).isEqualTo("border");
    }

    @Test
    void removeAndBulkAddRebuildTheIndex() {
        RegionIndex<String> index = new RegionIndex<>();
        Map<String, Cuboid> areas = new LinkedHashMap<>();
        areas.put("a", Cuboid.of("w", 0, 0, 0, 10, 10, 10));
        areas.put("b", Cuboid.of("w", 50, 0, 50, 60, 10, 60));
        index.addAll(areas);
        assertThat(index.size()).isEqualTo(2);

        assertThat(index.remove("a")).isTrue();
        assertThat(index.remove("a")).isFalse();
        assertThat(index.first("w", 5, 5, 5)).isNull();
        assertThat(index.first("w", 55, 5, 55)).isEqualTo("b");
        assertThat(index.intersecting(Cuboid.of("w", 0, 0, 0, 100, 100, 100))).containsExactly("b");

        index.clear();
        assertThat(index.size()).isZero();
        assertThat(index.first("w", 55, 5, 55)).isNull();
    }

    @Test
    void chunkKeysDoNotCollideForNegativeChunks() {
        assertThat(RegionIndex.chunkKey(-1, 0)).isNotEqualTo(RegionIndex.chunkKey(0, -1));
        assertThat(RegionIndex.chunkKey(-1, -1)).isNotEqualTo(RegionIndex.chunkKey(1, 1));
    }

    private static List<String> atAll(RegionIndex<String> index, String world, int x, int y, int z) {
        List<String> found = new ArrayList<>();
        index.forEach(world, x, y, z, found::add);
        return found;
    }
}
