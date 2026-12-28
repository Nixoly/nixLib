package dev.nixoly.nixlib.placeholders;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class PlaceholderRegistryTest {

    @Test
    void resolvesSimpleToken() {
        PlaceholderRegistry r = new PlaceholderRegistry();
        r.register("name", (p, a) -> "nixoly");

        assertThat(r.apply(null, "hello %name%!")).isEqualTo("hello nixoly!");
    }

    @Test
    void resolvesArgumentVariant() {
        PlaceholderRegistry r = new PlaceholderRegistry();
        r.register("upper", (p, a) -> a == null ? "" : a.toUpperCase());

        assertThat(r.apply(null, "[%upper:hello world%]")).isEqualTo("[HELLO WORLD]");
    }

    @Test
    void leavesUnknownTokensIntact() {
        PlaceholderRegistry r = new PlaceholderRegistry();
        assertThat(r.apply(null, "%mystery%")).isEqualTo("%mystery%");
    }

    @Test
    void multipleTokensInOneString() {
        PlaceholderRegistry r = new PlaceholderRegistry();
        r.register("a", (p, x) -> "1");
        r.register("b", (p, x) -> "2");

        assertThat(r.apply(null, "%a%-%b%-%a%")).isEqualTo("1-2-1");
    }

    @Test
    void rejectsBlankKey() {
        PlaceholderRegistry r = new PlaceholderRegistry();
        assertThatThrownBy(() -> r.register("", (p, a) -> "x"))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void caseInsensitiveLookup() {
        PlaceholderRegistry r = new PlaceholderRegistry();
        r.register("Foo", (p, a) -> "bar");
        assertThat(r.apply(null, "%FOO%")).isEqualTo("bar");
    }

    @Test
    void percentSignsAroundTokensStayAsWritten() {
        PlaceholderRegistry r = new PlaceholderRegistry().register("sale", (p, a) -> "SUMMER");

        assertThat(r.apply(null, "50% off, use %sale% at 100%")).isEqualTo("50% off, use SUMMER at 100%");
        assertThat(r.apply(null, "%sale:%")).isEqualTo("%sale:%");
        assertThat(r.apply(null, "%%sale%%")).isEqualTo("%SUMMER%");
    }

    @Test
    void returnsTheSameStringWhenNothingMatches() {
        PlaceholderRegistry r = new PlaceholderRegistry().register("a", (p, arg) -> "x");
        String input = "%server_online% players online";

        assertThat(r.apply(null, input)).isSameAs(input);
    }

    @Test
    void rejectsKeysTheParserCannotReach() {
        assertThatThrownBy(() -> new PlaceholderRegistry().register("has space", (p, a) -> ""))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void longestPrefixGetsTheRestOfTheToken() {
        PlaceholderRegistry r = new PlaceholderRegistry()
                .register("level_total", (p, a) -> "all")
                .registerPrefix("level_", (p, a) -> "level " + a)
                .registerPrefix("level_exact_", (p, a) -> "exact " + a);

        assertThat(r.apply(null, "%level_Mining% / %LEVEL_exact_Mining% / %level_total%")).isEqualTo("level Mining / exact Mining / all");
        assertThat(r.apply(null, "%level_%")).isEqualTo("%level_%");
        r.unregister("level_exact_");
        assertThat(r.resolve(null, "level_exact_Mining")).isEqualTo("level exact_Mining");
    }

    @Test
    void unknownTokenResolvesToNull() {
        PlaceholderRegistry r = new PlaceholderRegistry().register("empty", (p, a) -> null);

        assertThat(r.resolve(null, "mystery")).isNull();
        assertThat(r.resolve(null, "empty")).isEmpty();
    }
}
