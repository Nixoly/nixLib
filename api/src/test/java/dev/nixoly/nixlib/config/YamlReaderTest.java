package dev.nixoly.nixlib.config;

import dev.nixoly.nixlib.config.yaml.Nodes;
import dev.nixoly.nixlib.config.yaml.YamlReader;
import org.assertj.core.util.Throwables;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.yaml.snakeyaml.error.YAMLException;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowableOfType;

class YamlReaderTest {

    @Test
    void keepsClockTimesOctalsAndDatesAsText() {
        Map<String, Object> data = YamlReader.read("""
                reset-at: 1:30
                pin: 0755
                code: 010
                release: 2024-01-01
                """);

        assertThat(data.get("reset-at")).isEqualTo("1:30");
        assertThat(data.get("pin")).isEqualTo("0755");
        assertThat(data.get("code")).isEqualTo("010");
        assertThat(data.get("release")).isEqualTo("2024-01-01");
    }

    @Test
    void stillReadsRealNumbersAndBooleans() {
        Map<String, Object> data = YamlReader.read("""
                count: 10
                big: 3000000000
                negative: -4
                hex: 0x1F
                ratio: 1.5
                tiny: .25
                sci: 1e3
                underscore: 1_000
                enabled: yes
                off-switch: off
                missing: ~
                """);

        assertThat(data.get("count")).isEqualTo(10);
        assertThat(data.get("big")).isEqualTo(3_000_000_000L);
        assertThat(data.get("negative")).isEqualTo(-4);
        assertThat(data.get("hex")).isEqualTo(31);
        assertThat(data.get("ratio")).isEqualTo(1.5);
        assertThat(data.get("tiny")).isEqualTo(0.25);
        assertThat(data.get("sci")).isEqualTo(1000.0);
        assertThat(data.get("underscore")).isEqualTo(1000);
        assertThat(data.get("enabled")).isEqualTo(true);
        assertThat(data.get("off-switch")).isEqualTo(false);
        assertThat(data).containsKey("missing");
        assertThat(data.get("missing")).isNull();
    }

    @Test
    void readsEveryNestedKeyAsText() {
        Map<String, Object> data = YamlReader.read("""
                slots:
                  10: sword
                  on: lamp
                  1.5: half
                """);

        assertThat(Nodes.get(data, "slots.10")).isEqualTo("sword");
        assertThat(Nodes.get(data, "slots.on")).isEqualTo("lamp");
        @SuppressWarnings("unchecked")
        Map<String, Object> slots = (Map<String, Object>) data.get("slots");
        assertThat(slots.keySet()).containsExactly("10", "on", "1.5");
    }

    @Test
    void resolvesMergeKeys() {
        String yaml = """
                base: &base
                  material: STONE
                  amount: 1
                item:
                  <<: *base
                  amount: 5
                """;

        for (Map<String, Object> data : List.of(YamlReader.read(yaml), YamlReader.readMergingDuplicates(yaml))) {
            assertThat(Nodes.get(data, "item.material")).isEqualTo("STONE");
            assertThat(Nodes.get(data, "item.amount")).isEqualTo(5);
        }
    }

    @Test
    @SuppressWarnings("unchecked")
    void mergesRepeatedSectionsInsteadOfTurningThemIntoLists() {
        Map<String, Object> data = YamlReader.readMergingDuplicates("""
                messages:
                  hello: hi
                messages:
                  bye: later
                """);

        assertThat(data.get("messages")).isInstanceOf(Map.class);
        Map<String, Object> messages = (Map<String, Object>) data.get("messages");
        assertThat(messages).containsEntry("hello", "hi").containsEntry("bye", "later");
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "password: hunter2: x",
            "password: *hunter2",
            "password: !hunter2",
            "password: !!hunter2",
            "password: !!int hunter2",
            "password: !!float hunter2",
            "password: !!timestamp hunter2",
            "password: !h!hunter2 x",
            "password: %hunter2",
            "password: @hunter2",
            "password: |hunter2",
            "password: \"hunter2",
            "password: \"\\hunter2\"",
            "password: \"\\uhunter2\"",
            "password: [hunter2",
            "password: {hunter2",
            "password: hunter2\u0007",
            "password: x\n\thunter2: y",
            "password: x\nhunter2",
            "password: x\nhunter2\nlimit: 1",
            "hunter2: 1\nhunter2: 2",
            "%TAG !h! hunter2\n%TAG !h! hunter2\n---\na: 1",
            "password: x\n---\nhunter2: y"
    })
    void errorsNeverQuoteTheFile(String broken) {
        YAMLException error = catchThrowableOfType(() -> YamlReader.read(broken), YAMLException.class);

        assertThat(Throwables.getStackTrace(error)).doesNotContain("hunter2");
    }

    @Test
    void errorsNameTheProblemAndItsPlace() {
        assertThat(errorIn("name: x\npassword: hunter2: x\n"))
                .isEqualTo("mapping values are not allowed here at line 2, column 18");
        assertThat(errorIn("database:\n\thost: x\n"))
                .isEqualTo("while scanning for the next token, found a tab that cannot start any token at line 2, column 1");
        assertThat(errorIn("message: %player% joined\n"))
                .isEqualTo("while scanning for the next token, found a character that cannot start any token at line 1, column 10");
        assertThat(errorIn("password: \"hunter2\nlimit: 3\n")).isEqualTo("while scanning a quoted scalar at line 1, column 11, "
                + "found unexpected end of stream at line 3, column 1");
        assertThat(errorIn("limit: 1\nlimit: 2\n")).isEqualTo("while constructing a mapping at line 1, column 1, "
                + "found duplicate key at line 2, column 1");
        assertThat(errorIn("name: x\npassword: \u0081\n")).isEqualTo("special characters are not allowed at line 2, column 11");
        assertThat(errorIn("limit: 1\n---\nlimit: 2\n")).isEqualTo("expected a single document in the stream at line 1, column 1, "
                + "but found another document at line 2, column 1");
    }

    private static String errorIn(String yaml) {
        return catchThrowableOfType(() -> YamlReader.read(yaml), YAMLException.class).getMessage();
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "commands: &all\n  - a\n  - *all\n",
            "defaults: &all\n  nested:\n    <<: *all\n",
            "defaults: &all\n  nested: *all\n"
    })
    void rejectsAnchorsThatContainThemselves(String yaml) {
        assertThat(errorIn(yaml)).startsWith("found a recursive anchor at line ");
        assertThat(catchThrowableOfType(() -> YamlReader.readMergingDuplicates(yaml), YAMLException.class)).isNotNull();
    }

    @Test
    void hexPrefixWithoutDigitsIsText() {
        assertThat(YamlReader.read("code: 0x_\nmask: 0x_ff\n")).containsEntry("code", "0x_").containsEntry("mask", 255);
    }
}
