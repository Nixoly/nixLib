package dev.nixoly.nixlib.math;

import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.within;

class ExpressionTest {

    @Test
    void followsUsualPrecedence() {
        assertThat(Expression.compile("2 + 3 * 4").evaluate()).isEqualTo(14.0);
        assertThat(Expression.compile("(2 + 3) * 4").evaluate()).isEqualTo(20.0);
        assertThat(Expression.compile("2 ^ 3 ^ 2").evaluate()).isEqualTo(512.0);
        assertThat(Expression.compile("-2 ^ 2").evaluate()).isEqualTo(-4.0);
        assertThat(Expression.compile("10 % 4").evaluate()).isEqualTo(2.0);
        assertThat(Expression.compile("1_000 / 8").evaluate()).isEqualTo(125.0);
    }

    @Test
    void foldsConstantsAtCompileTime() {
        assertThat(Expression.compile("max(1, 5, 3) * 2 + round(pi, 2)").isConstant()).isTrue();
        assertThat(Expression.compile("max(1, 5, 3) * 2 + round(pi, 2)").evaluate()).isCloseTo(13.14, within(1e-9));
        assertThat(Expression.compile("random() * 0").isConstant()).isFalse();
    }

    @Test
    void readsNamedAndPlaceholderVariables() {
        Expression price = Expression.compile("base * (1 - %vault_discount% / 100) % 1000");

        assertThat(price.variables()).containsExactly("base", "%vault_discount%");
        assertThat(price.evaluate(Map.of("base", 200, "%vault_discount%", 25))).isEqualTo(150.0);
    }

    @Test
    void comparisonsAndLogicGiveOneOrZero() {
        Expression rule = Expression.compile("%player_level% >= 10 && !(%deaths% > 3) || vip == 1");

        assertThat(rule.test(name -> switch (name) {
            case "%player_level%" -> 12;
            case "%deaths%" -> 1;
            default -> 0;
        })).isTrue();
        assertThat(rule.test(name -> name.equals("%deaths%") ? 5 : 12)).isFalse();
    }

    @Test
    void reportsWhereParsingFailed() {
        assertThatThrownBy(() -> Expression.compile("2 + * 3"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("position 5");
        assertThatThrownBy(() -> Expression.compile("pow(2)")).hasMessageContaining("pow takes 2 arguments");
        assertThatThrownBy(() -> Expression.compile("nope(1)")).hasMessageContaining("unknown function nope");
        assertThatThrownBy(() -> Expression.compile("x + 1").evaluate()).hasMessageContaining("[x]");
        assertThat(Expression.isValid("(1 + 2")).isFalse();
    }

    @Test
    void randomStaysInsideItsRange() {
        Expression roll = Expression.compile("random(5, 10)");
        for (int i = 0; i < 100; i++) {
            assertThat(roll.evaluate()).isBetween(5.0, 10.0);
        }
    }

    @Test
    void randomWithOneArgumentStartsAtZero() {
        Expression roll = Expression.compile("random(5)");
        for (int i = 0; i < 100; i++) {
            assertThat(roll.evaluate()).isBetween(0D, 5D);
        }
    }
}
