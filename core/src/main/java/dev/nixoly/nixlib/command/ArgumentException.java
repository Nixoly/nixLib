package dev.nixoly.nixlib.command;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.jetbrains.annotations.NotNull;

import java.util.Objects;

public class ArgumentException extends RuntimeException {

    private final transient Component component;

    public ArgumentException(@NotNull Component component) {
        super(PlainTextComponentSerializer.plainText().serialize(component), null, false, false);
        this.component = Objects.requireNonNull(component, "component");
    }

    public @NotNull Component component() {
        return component;
    }
}
