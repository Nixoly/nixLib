package dev.nixoly.nixlib.utils;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class StringUtilsTest {

    @Test
    void blankAndEmptyDetected() {
        assertThat(StringUtils.isBlank(null)).isTrue();
        assertThat(StringUtils.isBlank("   ")).isTrue();
        assertThat(StringUtils.isBlank("x")).isFalse();
    }

    @Test
    void orDefaultPicksFallback() {
        assertThat(StringUtils.orDefault("", "x")).isEqualTo("x");
        assertThat(StringUtils.orDefault(null, "x")).isEqualTo("x");
        assertThat(StringUtils.orDefault("y", "x")).isEqualTo("y");
    }

    @Test
    void capitalizeOnlyFirstLetter() {
        assertThat(StringUtils.capitalize("hello")).isEqualTo("Hello");
        assertThat(StringUtils.capitalize("HELLO")).isEqualTo("Hello");
        assertThat(StringUtils.capitalize("")).isEmpty();
    }

    @Test
    void prettyEnumSpaces() {
        assertThat(StringUtils.prettyEnum(Sample.WARRIOR_OF_LIGHT)).isEqualTo("Warrior Of Light");
        assertThat(StringUtils.prettyEnum(Sample.MAGE)).isEqualTo("Mage");
    }

    @Test
    void wrapBreaksLongLines() {
        List<String> wrapped = StringUtils.wrap("the quick brown fox jumps over the lazy dog", 12);
        assertThat(wrapped).hasSizeGreaterThanOrEqualTo(3);
        for (String line : wrapped) assertThat(line.length()).isLessThanOrEqualTo(12);
    }

    @Test
    void truncateWithEllipsis() {
        assertThat(StringUtils.truncate("hello world", 5, "...")).isEqualTo("he...");
        assertThat(StringUtils.truncate("hi", 5, "...")).isEqualTo("hi");
    }

    enum Sample { WARRIOR_OF_LIGHT, MAGE }

    @Test
    void truncateNeverExceedsTheLimit() {
        assertThat(StringUtils.truncate("hello", 2, "...")).isEqualTo("he");
        assertThat(StringUtils.truncate("hello", 3, "...")).isEqualTo("hel");
    }

    @Test
    void truncateKeepsEmojiWhole() {
        assertThat(StringUtils.truncate("ab\uD83D\uDE00cd", 3, "")).isEqualTo("ab");
        assertThat(StringUtils.truncate("ab\uD83D\uDE00cd", 4, "")).isEqualTo("ab\uD83D\uDE00");
        assertThat(StringUtils.truncate("ab\uD83D\uDE00cdef", 4, ".")).isEqualTo("ab.");
        assertThat(StringUtils.truncate("\uD83D\uDE00cdef", 1, "...")).isEmpty();
    }

    enum Odd { _A, B_, C__D, E1_2F }

    @Test
    void prettyEnumKeepsInnerGaps() {
        assertThat(StringUtils.prettyEnum(Odd._A)).isEqualTo(" A");
        assertThat(StringUtils.prettyEnum(Odd.B_)).isEqualTo("B");
        assertThat(StringUtils.prettyEnum(Odd.C__D)).isEqualTo("C  D");
        assertThat(StringUtils.prettyEnum(Odd.E1_2F)).isEqualTo("E1 2f");
    }

    @Test
    void wrapCollapsesWhitespace() {
        assertThat(StringUtils.wrap("  one\t two\n\nthree ", 7)).containsExactly("one two", "three");
        assertThat(StringUtils.wrap("averyveryverylongword end", 5)).containsExactly("averyveryverylongword", "end");
        assertThat(StringUtils.wrap(" ", 5)).containsExactly("");
    }
}
