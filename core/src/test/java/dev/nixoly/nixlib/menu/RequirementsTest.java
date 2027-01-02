package dev.nixoly.nixlib.menu;

import be.seeseemelk.mockbukkit.MockBukkit;
import be.seeseemelk.mockbukkit.ServerMock;
import be.seeseemelk.mockbukkit.entity.PlayerMock;
import org.bukkit.Material;
import org.bukkit.inventory.ItemStack;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class RequirementsTest {

    private ServerMock server;
    private PlayerMock player;
    private final RequirementRegistry registry = RequirementRegistry.createDefault();
    private final List<String> ran = new ArrayList<>();
    private ActionRegistry actions;

    @BeforeEach
    void setUp() {
        server = MockBukkit.mock();
        player = server.addPlayer();
        actions = new ActionRegistry().register("record", (ctx, arg) -> ran.add(arg));
    }

    @AfterEach
    void tearDown() {
        MockBukkit.unmock();
    }

    @Test
    void shortLinesSupportNegation() {
        player.addAttachment(MockBukkit.createMockPlugin(), "shop.vip", true);
        Requirements vip = Requirements.parse(List.of("[permission] shop.vip", "![permission] shop.banned"), registry);
        Requirements banned = Requirements.parse(List.of("[permission] shop.banned"), registry);

        assertThat(vip.test(ActionContext.of(player))).isTrue();
        assertThat(banned.test(ActionContext.of(player))).isFalse();
    }

    @Test
    void itemRequirementTakesOnlyAfterEveryCheckPasses() {
        player.getInventory().addItem(new ItemStack(Material.DIAMOND, 10));
        player.setLevel(5);
        Map<String, Object> section = Map.of(
                "requirements", ordered(
                        "gems", Map.of("type", "item", "material", "DIAMOND", "amount", 4, "take", true),
                        "level", Map.of("type", "level", "amount", "%need%", "deny-actions", List.of("[record] level-too-low"))),
                "deny-actions", List.of("[record] denied"),
                "success-actions", List.of("[record] bought"));
        Requirements buy = Requirements.parse(section, registry);

        ActionContext poor = ActionContext.of(player, text -> text.replace("%need%", "10"));
        assertThat(buy.apply(poor, actions)).isFalse();
        assertThat(player.getInventory().contains(Material.DIAMOND, 10)).isTrue();

        ActionContext ok = ActionContext.of(player, text -> text.replace("%need%", "3"));
        assertThat(buy.apply(ok, actions)).isTrue();
        assertThat(player.getInventory().contains(Material.DIAMOND, 6)).isTrue();
        assertThat(ran).containsExactly("level-too-low", "denied", "bought");
    }

    @Test
    void minimumLetsSomeChecksFail() {
        Map<String, Object> section = Map.of(
                "minimum-requirements", 1,
                "requirements", ordered(
                        "a", Map.of("type", "compare", "input", "%rank%", "operator", "~=", "output", "vip"),
                        "b", Map.of("type", "expression", "expression", "%kills% >= 100")));
        Requirements either = Requirements.parse(section, registry);

        assertThat(either.test(ActionContext.of(player, text -> text.replace("%rank%", "VIP").replace("%kills%", "3")))).isTrue();
        assertThat(either.test(ActionContext.of(player, text -> text.replace("%rank%", "member").replace("%kills%", "1,250")))).isTrue();
        assertThat(either.test(ActionContext.of(player, text -> text.replace("%rank%", "member").replace("%kills%", "3")))).isFalse();
    }

    @Test
    void comparisonLinesHandleNumbersAndText() {
        Requirements numeric = Requirements.parse(List.of("[placeholder] %balance% >= 1000", "[placeholder] %world% != world_nether"), registry);

        assertThat(numeric.test(ActionContext.of(player, text -> text.replace("%balance%", "1,500").replace("%world%", "world")))).isTrue();
        assertThat(numeric.test(ActionContext.of(player, text -> text.replace("%balance%", "999").replace("%world%", "world")))).isFalse();

        assertThat(holds("1.20.4 == 1.20.4")).isTrue();
        assertThat(holds("1.20.4 != 1.20.4")).isFalse();
        assertThat(holds("- == -")).isTrue();
        assertThat(holds("1,000 == 1000.0")).isTrue();
    }

    private boolean holds(String comparison) {
        return Requirements.parse(List.of("[compare] " + comparison), registry).test(ActionContext.of(player));
    }

    @Test
    void checksOutsideTheRequirementsKeyFailAtLoadTime() {
        Map<String, Object> free = Map.of("money", Map.of("type", "money", "amount", 500), "deny-actions", List.of("[record] no"));

        assertThatThrownBy(() -> Requirements.parse(free, registry))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("'money' must be below 'requirements'");
    }

    @Test
    void unknownTypesFailAtLoadTime() {
        assertThatThrownBy(() -> Requirements.parse(List.of("[teleport] spawn"), registry))
                .hasMessageContaining("unknown requirement type 'teleport'");
        assertThatThrownBy(() -> Requirements.parse(List.of("[expression] 1 +"), registry))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void unknownOperatorsFailAtLoadTime() {
        Map<String, Object> level = Map.of("requirements", Map.of("level",
                Map.of("type", "compare", "input", "5", "operator", "=>", "output", "3")));

        assertThatThrownBy(() -> Requirements.parse(level, registry))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("=>");
    }

    private static Map<String, Object> ordered(Object... pairs) {
        Map<String, Object> out = new LinkedHashMap<>();
        for (int i = 0; i < pairs.length; i += 2) {
            out.put((String) pairs[i], pairs[i + 1]);
        }
        return out;
    }
}
