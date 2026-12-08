package dev.nixoly.nixlib.command;

import net.kyori.adventure.text.Component;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

public record ArgumentProblem(@Nullable String argument, @Nullable String input, @NotNull Component message,
                              @NotNull String usage) {
}
