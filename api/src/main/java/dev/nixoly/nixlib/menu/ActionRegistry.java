package dev.nixoly.nixlib.menu;

import dev.nixoly.nixlib.utils.Warnings;
import org.bukkit.plugin.Plugin;
import org.jetbrains.annotations.NotNull;

import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

public final class ActionRegistry {

    private final Map<String, MenuAction> actions = new HashMap<>();

    public @NotNull ActionRegistry register(@NotNull String token, @NotNull MenuAction action) {
        actions.put(normalize(token), action);
        return this;
    }

    public boolean has(@NotNull String token) {
        return actions.containsKey(normalize(token));
    }

    public void runAll(@NotNull List<String> lines, @NotNull ActionContext context) {
        for (String line : lines) {
            if (context.halted()) {
                return;
            }
            run(line, context);
        }
    }

    public void run(@NotNull String line, @NotNull ActionContext context) {
        String trimmed = line.trim();
        if (trimmed.isEmpty() || trimmed.charAt(0) != '[') {
            return;
        }
        int end = trimmed.indexOf(']');
        if (end < 1) {
            return;
        }
        String token = normalize(trimmed.substring(1, end));
        MenuAction action = actions.get(token);
        if (action == null) {
            Warnings.once("action:" + token, "Unknown menu action [" + token + "] in configuration.");
            return;
        }
        String raw = end + 1 < trimmed.length() ? trimmed.substring(end + 1) : "";
        String argument = context.apply(raw).trim();
        try {
            action.run(context, argument);
        } catch (RuntimeException | LinkageError t) {
            context.halt();
            Warnings.once("action-error:" + token,
                    "Menu action [" + token + "] failed: " + t.getMessage());
        }
    }

    public static @NotNull ActionRegistry createDefault(@NotNull Plugin plugin) {
        ActionRegistry registry = new ActionRegistry();
        DefaultActions.install(registry, plugin);
        return registry;
    }

    private static String normalize(String token) {
        return token.trim().toLowerCase(Locale.ROOT)
                .replace("[", "").replace("]", "");
    }
}
