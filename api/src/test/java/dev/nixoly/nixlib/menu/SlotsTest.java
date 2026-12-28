package dev.nixoly.nixlib.menu;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class SlotsTest {

    @Test
    void readsNumbersRangesAndLists() {
        assertThat(Slots.parse(4, 27)).containsExactly(4);
        assertThat(Slots.parse("0-2, 8", 27)).containsExactly(0, 1, 2, 8);
        assertThat(Slots.parse(List.of("10-11", 13), 27)).containsExactly(10, 11, 13);
        assertThatThrownBy(() -> Slots.parse(27, 27)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void sectionsMayBeIncompleteOrTooLargeForTheMenu() {
        assertThat(Slots.of(Map.of("slot", "5"), 9)).containsExactly(5);
        assertThat(Slots.of(Map.of("slots", List.of(7, 20)), 9)).containsExactly(7);
        assertThat(Slots.of(Map.of("slot", -1), 9)).isEmpty();
        assertThat(Slots.of(Map.of("slot", "middle"), 9)).isEmpty();
        assertThat(Slots.of(Map.of(), 9)).isEmpty();
        assertThat(Slots.of(null, 9)).isEmpty();
    }
}
