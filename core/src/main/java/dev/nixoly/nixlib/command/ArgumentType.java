package dev.nixoly.nixlib.command;

import org.jetbrains.annotations.NotNull;

import java.util.List;

public interface ArgumentType<T> {

    T parse(@NotNull CommandContext context, @NotNull String input);

    default @NotNull List<String> suggest(@NotNull CommandContext context) {
        return List.of();
    }

    default boolean greedy() {
        return false;
    }

    default @NotNull ArgumentSyntax syntax() {
        return ArgumentSyntax.ANY;
    }
}
