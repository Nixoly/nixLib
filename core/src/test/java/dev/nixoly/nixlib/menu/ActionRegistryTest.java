package dev.nixoly.nixlib.menu;

import be.seeseemelk.mockbukkit.MockBukkit;
import be.seeseemelk.mockbukkit.ServerMock;
import be.seeseemelk.mockbukkit.entity.PlayerMock;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class ActionRegistryTest {

    private ServerMock server;
    private PlayerMock player;
    private final List<String> ran = new ArrayList<>();
    private ActionRegistry registry;

    @BeforeEach
    void setUp() {
        server = MockBukkit.mock();
        player = server.addPlayer();
        registry = new ActionRegistry()
                .register("record", (ctx, arg) -> ran.add(arg))
                .register("deny", (ctx, arg) -> ctx.halt())
                .register("boom", (ctx, arg) -> {
                    throw new IllegalStateException("broken");
                });
    }

    @AfterEach
    void tearDown() {
        MockBukkit.unmock();
    }

    @Test
    void placeholderValuesCannotChooseTheAction() {
        ActionContext ctx = ActionContext.of(player, text -> text.replace("{input}", "[deny] x"));

        registry.runAll(List.of("{input}", "[record] {input}"), ctx);

        assertThat(ran).containsExactly("[deny] x");
        assertThat(ctx.halted()).isFalse();
    }

    @Test
    void clickActionsIgnoreCaseAndSkipLinesWithoutAToken() {
        ClickActions actions = ClickActions.parse(Map.of("all", List.of("  [ Record ]  one ", "plain text", "[record]two")));

        actions.dispatch(registry, ActionContext.of(player));

        assertThat(ran).containsExactly("one", "two");
        assertThat(ClickActions.parse(Map.of("all", List.of("plain text"))).isEmpty()).isFalse();
    }

    @Test
    void haltStopsTheRestOfTheList() {
        registry.runAll(List.of("[record] one", "[deny]", "[record] two"), ActionContext.of(player));

        assertThat(ran).containsExactly("one");
    }

    @Test
    void failingActionStopsTheRestOfTheList() {
        registry.runAll(List.of("[boom]", "[record] reward"), ActionContext.of(player));

        assertThat(ran).isEmpty();
    }

    @Test
    void moneyActionsNeedAPositiveFiniteAmount() {
        assertThat(DefaultActions.positiveAmount("-100", "takemoney")).isZero();
        assertThat(DefaultActions.positiveAmount("NaN", "takemoney")).isZero();
        assertThat(DefaultActions.positiveAmount("Infinity", "givemoney")).isZero();
        assertThat(DefaultActions.positiveAmount("0", "givemoney")).isZero();
        assertThat(DefaultActions.positiveAmount("12.5", "givemoney")).isEqualTo(12.5);
    }

    @Test
    void takeMoneyWithoutEconomyStopsTheRewardsAfterIt() {
        ActionRegistry defaults = ActionRegistry.createDefault(MockBukkit.createMockPlugin("nixlib"));
        defaults.register("record", (ctx, arg) -> ran.add(arg));

        defaults.runAll(List.of("[takemoney] 100", "[record] reward"), ActionContext.of(player));

        assertThat(ran).isEmpty();
    }

    @Test
    void commandArgumentsAreFlattenedToOneLine() {
        assertThat(DefaultActions.singleLine("say hi\nop me")).isEqualTo("say hi op me");
        assertThat(DefaultActions.singleLine("plain")).isEqualTo("plain");
    }
}
