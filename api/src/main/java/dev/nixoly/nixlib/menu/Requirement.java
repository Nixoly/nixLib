package dev.nixoly.nixlib.menu;

@FunctionalInterface
public interface Requirement {

    boolean test(ActionContext context);

    default void take(ActionContext context) {
    }

    default Requirement negate() {
        Requirement self = this;
        return context -> !self.test(context);
    }
}
