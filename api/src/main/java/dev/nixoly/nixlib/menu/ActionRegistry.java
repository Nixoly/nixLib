package dev.nixoly.nixlib.menu;

import dev.nixoly.nixlib.utils.Warnings;
import org.bukkit.plugin.Plugin;
import org.jetbrains.annotations.NotNull;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

public final class ActionRegistry {

    private final Map<String, MenuAction> actions = new HashMap<>();

    public @NotNull ActionRegistry register(@NotNull String token, @NotNull MenuAction action) {
        actions.put(ActionLine.normalize(token), action);
        return this;
    }

    public boolean has(@NotNull String token) {
        return actions.containsKey(ActionLine.normalize(token));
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
        run(ActionLine.parse(line), context);
    }

    void runParsed(List<ActionLine> lines, ActionContext context) {
        for (ActionLine line : lines) {
            if (context.halted()) {
                return;
            }
            run(line, context);
        }
    }

    private void run(ActionLine line, ActionContext context) {
        String token = line.token();
        if (token == null) {
            return;
        }
        MenuAction action = actions.get(token);
        if (action == null) {
            Warnings.once("action:" + token, "Unknown menu action [" + token + "] in configuration.");
            return;
        }
        String argument = context.apply(line.argument()).trim();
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
}
