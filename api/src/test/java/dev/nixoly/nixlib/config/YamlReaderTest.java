package dev.nixoly.nixlib.config;

import dev.nixoly.nixlib.config.yaml.Nodes;
import dev.nixoly.nixlib.config.yaml.YamlReader;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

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
}
