package dev.nixoly.nixlib.config;

import dev.nixoly.nixlib.config.yaml.Nodes;
import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class NodesTest {

    private static Map<String, Object> tree() {
        Map<String, Object> inner = new HashMap<>();
        inner.put("enabled", true);
        inner.put("", "blank");
        inner.put("nothing", null);
        Map<String, Object> root = new HashMap<>();
        root.put("combat", inner);
        root.put("flat", 5);
        return root;
    }

    @Test
    void readsNestedAndTopLevelValues() {
        assertThat(Nodes.get(tree(), "combat.enabled")).isEqualTo(true);
        assertThat(Nodes.get(tree(), "flat")).isEqualTo(5);
    }

    @Test
    void missingOrScalarParentGivesNull() {
        assertThat(Nodes.get(tree(), "combat.missing")).isNull();
        assertThat(Nodes.get(tree(), "flat.deeper")).isNull();
        assertThat(Nodes.get(tree(), "nope.enabled")).isNull();
    }

    @Test
    void keepsSplitSemanticsForOddPaths() {
        Map<String, Object> root = tree();
        assertThat(Nodes.get(root, "combat.enabled.")).isEqualTo(true);
        assertThat(Nodes.get(root, "combat..")).isSameAs(root.get("combat"));
        assertThat(Nodes.get(root, "combat.")).isSameAs(root.get("combat"));
        assertThat(Nodes.get(root, "...")).isSameAs(root);
        assertThat(Nodes.get(root, "")).isNull();
    }

    @Test
    void containsSeesNullLeaves() {
        assertThat(Nodes.contains(tree(), "combat.nothing")).isTrue();
        assertThat(Nodes.contains(tree(), "combat.enabled")).isTrue();
        assertThat(Nodes.contains(tree(), "combat.absent")).isFalse();
        assertThat(Nodes.contains(tree(), "flat.deeper")).isFalse();
    }

    @Test
    void boolAtFollowsTheSameWalk() {
        assertThat(MapCoercion.boolAt(tree(), "combat.enabled", false)).isTrue();
        assertThat(MapCoercion.boolAt(tree(), "combat.absent", true)).isTrue();
        assertThat(MapCoercion.boolAt(Map.of("a", Map.of("b", "true")), "a.b", false)).isTrue();
    }
}
