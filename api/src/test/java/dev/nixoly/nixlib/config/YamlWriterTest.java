package dev.nixoly.nixlib.config;

import dev.nixoly.nixlib.config.yaml.YamlReader;
import dev.nixoly.nixlib.config.yaml.YamlWriter;
import org.junit.jupiter.api.Test;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class YamlWriterTest {

    @Test
    void roundTripsScalarMap() {
        LinkedHashMap<String, Object> data = new LinkedHashMap<>();
        data.put("name", "nixLib");
        data.put("count", 42);
        data.put("enabled", true);
        data.put("ratio", 0.75);

        String yaml = YamlWriter.write(data, Map.of());
        Map<String, Object> parsed = YamlReader.read(yaml);

        assertThat(parsed.get("name")).isEqualTo("nixLib");
        assertThat(((Number) parsed.get("count")).intValue()).isEqualTo(42);
        assertThat(parsed.get("enabled")).isEqualTo(true);
        assertThat(((Number) parsed.get("ratio")).doubleValue()).isEqualTo(0.75);
    }

    @Test
    void writesNestedMaps() {
        LinkedHashMap<String, Object> inner = new LinkedHashMap<>();
        inner.put("deep", "value");
        LinkedHashMap<String, Object> outer = new LinkedHashMap<>();
        outer.put("section", inner);

        String yaml = YamlWriter.write(outer, Map.of());

        assertThat(yaml).contains("section:");
        assertThat(yaml).contains("  deep: value");
    }

    @Test
    void writesListsWithDashStyle() {
        LinkedHashMap<String, Object> data = new LinkedHashMap<>();
        data.put("items", List.of("a", "b", "c"));

        String yaml = YamlWriter.write(data, Map.of());
        assertThat(yaml).contains("items:");
        assertThat(yaml).contains("- a");
        assertThat(yaml).contains("- b");
        assertThat(yaml).contains("- c");
    }

    @Test
    void quotesAmbiguousStrings() {
        LinkedHashMap<String, Object> data = new LinkedHashMap<>();
        data.put("a", "true");
        data.put("b", "123");
        data.put("c", "yes");
        data.put("d", "plain text");

        String yaml = YamlWriter.write(data, Map.of());
        assertThat(yaml).contains("a: \"true\"");
        assertThat(yaml).contains("b: \"123\"");
        assertThat(yaml).contains("c: \"yes\"");
        assertThat(yaml).contains("d: plain text");
    }

    @Test
    void writesCommentsBeforeKeys() {
        LinkedHashMap<String, Object> data = new LinkedHashMap<>();
        data.put("name", "test");

        String yaml = YamlWriter.write(data, Map.of("name", List.of("This is the server name", "Second comment line")));

        assertThat(yaml).contains("# This is the server name\n");
        assertThat(yaml).contains("# Second comment line\n");
        assertThat(yaml.indexOf("# This")).isLessThan(yaml.indexOf("name:"));
    }

    private static final List<String> INDICATOR_VALUES = List.of(
            "-", "?", ":", "- item", "? query", ": colon", "-1", "a: b", "a #b", "#tag",
            " leading", "trailing ", "~", "2024-01-01", "1e3", "0x1F", ".5", "<<", "=",
            "a, b", "[x]", "{x}", "*ref", "&anchor", "!tag", "%dir", "@at", "`tick", "'q", "\"q",
            "tab\there", "line\nbreak", "bell\u0007");

    @Test
    void roundTripsIndicatorLikeStrings() {
        LinkedHashMap<String, Object> data = new LinkedHashMap<>();
        for (int i = 0; i < INDICATOR_VALUES.size(); i++) {
            data.put("v" + i, INDICATOR_VALUES.get(i));
        }
        data.put("list", INDICATOR_VALUES);
        data.put("nested", List.of(INDICATOR_VALUES));

        String first = YamlWriter.write(data, Map.of());
        Map<String, Object> parsed = YamlReader.read(first);

        for (int i = 0; i < INDICATOR_VALUES.size(); i++) {
            assertThat(parsed.get("v" + i)).as(INDICATOR_VALUES.get(i)).isEqualTo(INDICATOR_VALUES.get(i));
        }
        assertThat(parsed.get("list")).isEqualTo(INDICATOR_VALUES);
        assertThat(parsed.get("nested")).isEqualTo(List.of(INDICATOR_VALUES));
        assertThat(YamlWriter.write(parsed, Map.of())).isEqualTo(first);
    }

    @Test
    void quotesLoneIndicators() {
        LinkedHashMap<String, Object> data = new LinkedHashMap<>();
        data.put("unknown", "-");
        data.put("ask", "?");
        data.put("colon", ":");
        data.put("dash", "- x");

        String yaml = YamlWriter.write(data, Map.of());

        assertThat(yaml).contains("unknown: \"-\"");
        assertThat(yaml).contains("ask: \"?\"");
        assertThat(yaml).contains("colon: \":\"");
        assertThat(yaml).contains("dash: \"- x\"");
    }

    @Test
    void keepsMiniMessageTagsPlain() {
        LinkedHashMap<String, Object> data = new LinkedHashMap<>();
        data.put("prefix", "<gray>[<gold>MistBox</gold>]</gray> ");
        data.put("msg", "<red>Unknown player");
        data.put("hyphen", "well-known - value");
        data.put("colon", "time:12");

        String yaml = YamlWriter.write(data, Map.of());

        assertThat(yaml).contains("msg: <red>Unknown player\n");
        assertThat(yaml).contains("hyphen: well-known - value\n");
        assertThat(yaml).contains("colon: time:12\n");
        assertThat(YamlReader.read(yaml).get("prefix")).isEqualTo("<gray>[<gold>MistBox</gold>]</gray> ");
    }

    @Test
    void writesMapsInsideListsAsBlockEntries() {
        LinkedHashMap<String, Object> first = new LinkedHashMap<>();
        first.put("name", "Sword");
        first.put("lore", List.of("sharp", "old"));
        first.put("meta", Map.of("glow", true));
        LinkedHashMap<String, Object> data = new LinkedHashMap<>();
        data.put("rewards", List.of(first, Map.of("name", "Shield")));

        String yaml = YamlWriter.write(data, Map.of());

        assertThat(yaml).isEqualTo("""
                rewards:
                - name: Sword
                  lore:
                  - sharp
                  - old
                  meta:
                    glow: true
                - name: Shield
                """);
        assertThat(YamlReader.read(yaml)).isEqualTo(data);
    }

    @Test
    void writesNestedListsWithMapsWithoutJavaToString() {
        LinkedHashMap<String, Object> data = new LinkedHashMap<>();
        data.put("grid", List.of(List.of(Map.of("x", 1), "plain"), List.of("a", "b"), List.of()));

        String yaml = YamlWriter.write(data, Map.of());

        assertThat(yaml).doesNotContain("{x=1}");
        assertThat(yaml).contains("- [a, b]");
        assertThat(YamlReader.read(yaml)).isEqualTo(data);
    }

    @Test
    void keepsTopLevelCommentsOutOfListEntries() {
        LinkedHashMap<String, Object> data = new LinkedHashMap<>();
        data.put("name", "server");
        data.put("items", List.of(Map.of("name", "inner")));

        String yaml = YamlWriter.write(data, Map.of("name", List.of("Display name")));

        assertThat(yaml.split("# Display name", -1)).hasSize(2);
    }

    @Test
    void writesNonFiniteDoublesAsYamlFloats() {
        LinkedHashMap<String, Object> data = new LinkedHashMap<>();
        data.put("nan", Double.NaN);
        data.put("up", Double.POSITIVE_INFINITY);
        data.put("down", Float.NEGATIVE_INFINITY);
        data.put("big", 1.0E10);

        Map<String, Object> parsed = YamlReader.read(YamlWriter.write(data, Map.of()));

        assertThat((Double) parsed.get("nan")).isNaN();
        assertThat(parsed.get("up")).isEqualTo(Double.POSITIVE_INFINITY);
        assertThat(parsed.get("down")).isEqualTo(Double.NEGATIVE_INFINITY);
        assertThat(parsed.get("big")).isEqualTo(1.0E10);
    }

    @Test
    void quotesTextThatOtherYamlReadersWouldTurnIntoNumbers() {
        LinkedHashMap<String, Object> data = new LinkedHashMap<>();
        data.put("time", "1:30");
        data.put("code", "010");
        data.put("date", "2024-01-01");

        String yaml = YamlWriter.write(data, Map.of());

        assertThat(yaml).contains("time: \"1:30\"", "code: \"010\"", "date: \"2024-01-01\"");
        assertThat(YamlReader.read(yaml)).isEqualTo(data);
    }

    @Test
    void everyCharacterCanBeReadBack() {
        StringBuilder all = new StringBuilder("a");
        for (int c = 0; c <= Character.MAX_VALUE; c++) {
            all.append((char) c).append('b');
        }
        Map<String, Object> data = Map.of("name", all.toString(), "key\u0080", "\u0090 \uFFFF");

        assertThat(YamlReader.read(YamlWriter.write(data, null))).isEqualTo(data);
    }

    @Test
    void enumsAreWrittenByName() {
        assertThat(YamlWriter.write(Map.of("unit", Unit.METRE), null)).isEqualTo("unit: METRE\n");
    }

    private enum Unit {
        METRE;

        @Override
        public String toString() {
            return "m";
        }
    }
}
