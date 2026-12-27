package dev.nixoly.nixlib.menu;

import org.junit.jupiter.api.Test;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.SplittableRandom;

import static org.assertj.core.api.Assertions.assertThat;

class TokensTest {

    private static final String[] PIECES = {"{a}", "{b}", "{long_key}", "{", "}", "{x}", "{a", "b}", "{{a}}", "text ", "&7", "%p%", ""};
    private static final String[] VALUES = {"1,250", "", "Steve", "$1\\", "{b}", "{", "a}", "%x%"};

    @Test
    void fillsKnownTokensAndKeepsTheRest() {
        assertThat(Tokens.fill("{name} has {coins} {unknown}", Map.of("name", "Alex", "coins", "5")))
                .isEqualTo("Alex has 5 {unknown}");
    }

    @Test
    void readsTheSameAsReplacingEachValueInOrder() {
        SplittableRandom random = new SplittableRandom(11);
        for (int round = 0; round < 100_000; round++) {
            Map<String, String> values = new LinkedHashMap<>();
            for (String key : new String[]{"a", "b", "long_key"}) {
                if (random.nextInt(4) > 0) {
                    values.put(key, VALUES[random.nextInt(VALUES.length)]);
                }
            }
            StringBuilder text = new StringBuilder();
            for (int i = random.nextInt(6); i >= 0; i--) {
                text.append(PIECES[random.nextInt(PIECES.length)]);
            }
            String expected = text.toString();
            for (Map.Entry<String, String> entry : values.entrySet()) {
                expected = expected.replace("{" + entry.getKey() + "}", entry.getValue());
            }
            assertThat(Tokens.fill(text.toString(), values)).as("%s with %s", text, values).isEqualTo(expected);
        }
    }
}
