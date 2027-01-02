package dev.nixoly.nixlib.command;

import dev.nixoly.nixlib.display.ChatPaginator;
import dev.nixoly.nixlib.utils.ColorUtils;
import dev.nixoly.nixlib.utils.Cooldown;
import dev.nixoly.nixlib.utils.TimeUtils;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.event.ClickEvent;
import net.kyori.adventure.text.event.HoverEvent;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.command.Command;
import org.bukkit.command.CommandException;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.jetbrains.annotations.NotNull;

import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.BiConsumer;

public final class NixCommand extends Command {

    private final CommandSpec spec;
    private final Cooldown<String> cooldowns = Cooldown.create();
    private final Map<String, Long> confirmations = new ConcurrentHashMap<>();

    public NixCommand(@NotNull CommandSpec spec) {
        super(spec.label(), spec.description(), "/" + spec.label(),
                spec.aliases().stream().map(alias -> alias.toLowerCase(Locale.ROOT)).toList());
        this.spec = spec;
        String permission = spec.permission();
        if (permission != null && !permission.isBlank()) {
            setPermission(permission);
        }
    }

    public @NotNull CommandSpec spec() {
        return spec;
    }

    @Override
    public boolean execute(@NotNull CommandSender sender, @NotNull String label, @NotNull String[] args) {
        try {
            return run(sender, label, args);
        } catch (Throwable e) {
            throw new CommandException("Unhandled exception executing /" + label, e);
        }
    }

    private boolean run(CommandSender sender, String label, String[] args) {
        CommandContext context = new CommandContext(sender, label, args);

        if (!allowed(sender, spec.permission())) {
            deny(context);
            return true;
        }

        if (spec.help() && args.length > 0 && args[0].equalsIgnoreCase("help")) {
            help(context, label, args.length > 1 ? args[1] : "1");
            return true;
        }

        CommandSpec.Sub sub = args.length == 0 ? null : spec.findSub(args[0]);
        if (sub == null && !spec.rootArguments().isEmpty()) {
            if (parse(context, spec.rootArguments(), 0, usage(label, null, spec.rootArguments()))
                    && spec.rootAction() != null && guard(context, "", spec.cooldown(), spec.confirm())) {
                spec.rootAction().run(context);
            }
            return true;
        }

        if (sub == null) {
            if (args.length > 0 && spec.fallback() != null) {
                spec.fallback().run(context);
            } else if (spec.rootAction() == null) {
                if (spec.help()) {
                    help(context, label, "1");
                }
            } else if (guard(context, "", spec.cooldown(), spec.confirm())) {
                spec.rootAction().run(context);
            }
            return true;
        }

        if (!allowed(sender, sub.permission())) {
            deny(context);
            return true;
        }

        if (!sub.arguments().isEmpty() && !parse(context, sub.arguments(), 1, usage(label, sub, sub.arguments()))) {
            return true;
        }

        if (!guard(context, sub.primary(), sub.cooldown(), sub.confirm())) {
            return true;
        }
        if (sub.action() != null) {
            sub.action().run(context);
        } else if (spec.rootAction() != null) {
            spec.rootAction().run(context);
        }
        return true;
    }

    @Override
    public @NotNull List<String> tabComplete(@NotNull CommandSender sender, @NotNull String alias,
                                             @NotNull String[] args) {
        try {
            return complete(sender, alias, args);
        } catch (Throwable e) {
            throw new CommandException("Unhandled exception completing /" + alias, e);
        }
    }

    private List<String> complete(CommandSender sender, String alias, String[] args) {
        if (args.length == 0 || !allowed(sender, spec.permission())) {
            return new ArrayList<>();
        }

        if (args.length == 1) {
            String prefix = args[0].toLowerCase(Locale.ROOT);
            List<String> out = new ArrayList<>();
            for (CommandSpec.Sub sub : spec.subs()) {
                if (!allowed(sender, sub.permission())) {
                    continue;
                }
                String name = sub.primary();
                if (name.toLowerCase(Locale.ROOT).startsWith(prefix)) {
                    out.add(name);
                }
            }
            if (spec.help() && "help".startsWith(prefix)) {
                out.add("help");
            }
            addMatching(out, rootSuggestions(sender, alias, args, 0), args[0]);
            return out;
        }

        CommandSpec.Sub sub = spec.findSub(args[0]);
        if (sub == null) {
            List<String> out = new ArrayList<>();
            addMatching(out, rootSuggestions(sender, alias, args, args.length - 1), args[args.length - 1]);
            return out;
        }
        if (!allowed(sender, sub.permission())) {
            return new ArrayList<>();
        }
        int position = args.length - 2;
        CommandContext context = new CommandContext(sender, alias, args);
        List<String> out = new ArrayList<>();
        if (!sub.arguments().isEmpty()) {
            addMatching(out, typedSuggestions(sub.arguments(), position, context), args[args.length - 1]);
            return out;
        }
        if (position < 0 || position >= sub.argSuggestions().size()) {
            return out;
        }
        addMatching(out, sub.argSuggestions().get(position).suggest(context), args[args.length - 1]);
        return out;
    }

    private boolean parse(CommandContext context, List<CommandSpec.Argument> arguments, int offset, String usage) {
        String[] args = context.args();
        int index = offset;
        for (CommandSpec.Argument argument : arguments) {
            if (index >= args.length) {
                if (!argument.optional()) {
                    report(context, new ArgumentProblem(argument.name(), null,
                            Component.text("Missing argument <" + argument.name() + ">", NamedTextColor.RED), usage));
                    return false;
                }
                context.put(argument.name(), argument.fallback());
                continue;
            }
            String input;
            if (argument.type().greedy()) {
                input = String.join(" ", Arrays.asList(args).subList(index, args.length));
                index = args.length;
            } else {
                input = args[index++];
            }
            try {
                context.put(argument.name(), argument.type().parse(context, input));
            } catch (ArgumentException e) {
                report(context, new ArgumentProblem(argument.name(), input, e.component(), usage));
                return false;
            }
        }
        if (index < args.length) {
            report(context, new ArgumentProblem(null, args[index],
                    Component.text("Too many arguments", NamedTextColor.RED), usage));
            return false;
        }
        return true;
    }

    private void report(CommandContext context, ArgumentProblem problem) {
        BiConsumer<CommandContext, ArgumentProblem> handler = spec.invalidArgument();
        if (handler != null) {
            handler.accept(context, problem);
            return;
        }
        context.sender().sendMessage(problem.message());
        context.sender().sendMessage(Component.text("Usage: " + problem.usage(), NamedTextColor.GRAY));
    }

    private static String usage(String label, CommandSpec.Sub sub, List<CommandSpec.Argument> arguments) {
        StringBuilder out = new StringBuilder("/").append(label);
        if (sub != null) {
            out.append(' ').append(sub.primary());
        }
        for (CommandSpec.Argument argument : arguments) {
            out.append(' ').append(argument.usage());
        }
        return out.toString();
    }

    private static List<String> typedSuggestions(List<CommandSpec.Argument> arguments, int position, CommandContext context) {
        if (position < 0) {
            return List.of();
        }
        for (int i = 0; i < arguments.size(); i++) {
            CommandSpec.Argument argument = arguments.get(i);
            if (i == position || (argument.type().greedy() && position > i)) {
                return argument.type().suggest(context);
            }
        }
        return List.of();
    }

    private List<String> rootSuggestions(CommandSender sender, String alias, String[] args, int position) {
        if (!spec.rootArguments().isEmpty()) {
            return typedSuggestions(spec.rootArguments(), position, new CommandContext(sender, alias, args));
        }
        List<SuggestionProvider> providers = spec.rootArgSuggestions();
        if (position < 0 || position >= providers.size()) {
            return List.of();
        }
        return providers.get(position).suggest(new CommandContext(sender, alias, args));
    }

    private static void addMatching(List<String> out, List<String> options, String typed) {
        String prefix = typed.toLowerCase(Locale.ROOT);
        Set<String> seen = new HashSet<>(out);
        for (String option : options) {
            if (option != null && option.toLowerCase(Locale.ROOT).startsWith(prefix) && seen.add(option)) {
                out.add(option);
            }
        }
    }

    private boolean guard(CommandContext context, String id, Duration cooldown, Duration confirm) {
        CommandSender sender = context.sender();
        String bypass = spec.cooldownBypass();
        String cooldownKey = cooldown != null && sender instanceof Player player
                && (bypass == null || !sender.hasPermission(bypass)) ? player.getUniqueId() + "|" + id : null;
        if (cooldownKey != null) {
            long remaining = cooldowns.remainingMillis(cooldownKey);
            if (remaining > 0) {
                Duration left = Duration.ofSeconds((remaining + 999L) / 1000L);
                sender.sendMessage(ColorUtils.translate(spec.cooldownMessage().replace("{time}", TimeUtils.format(left))));
                return false;
            }
        }
        if (confirm != null) {
            String key = senderKey(sender) + "|" + String.join(" ", context.args()).toLowerCase(Locale.ROOT);
            long now = System.currentTimeMillis();
            Long until = confirmations.remove(key);
            if (until == null || until < now) {
                if (confirmations.size() > 256) {
                    confirmations.values().removeIf(expiry -> expiry < now);
                }
                confirmations.put(key, now + confirm.toMillis());
                long seconds = Math.max(1L, confirm.toSeconds());
                sender.sendMessage(ColorUtils.translate(spec.confirmMessage().replace("{seconds}", Long.toString(seconds))));
                return false;
            }
        }
        if (cooldownKey != null) {
            cooldowns.put(cooldownKey, cooldown);
        }
        return true;
    }

    private static String senderKey(CommandSender sender) {
        return sender instanceof Player player ? player.getUniqueId().toString() : sender.getName();
    }

    private void help(CommandContext context, String label, String pageText) {
        int page;
        try {
            page = Integer.parseInt(pageText);
        } catch (NumberFormatException e) {
            page = 1;
        }
        CommandSender sender = context.sender();
        List<Component> lines = new ArrayList<>();
        if (spec.rootAction() != null) {
            lines.add(helpLine("/" + label + " ", usage(label, null, spec.rootArguments()), spec.description()));
        }
        for (CommandSpec.Sub sub : spec.subs()) {
            if (allowed(sender, sub.permission())) {
                lines.add(helpLine("/" + label + " " + sub.primary() + " ", usage(label, sub, sub.arguments()), sub.description()));
            }
        }
        ChatPaginator.builder("/" + label + " help {page}")
                .pageSize(spec.helpPageSize())
                .header(spec.helpHeader().replace("{label}", label))
                .build()
                .send(sender, lines, page);
    }

    private Component helpLine(String fill, String usage, String description) {
        String template = spec.helpLine();
        if (description.isEmpty()) {
            int cut = template.indexOf("{usage}");
            template = cut < 0 ? template : template.substring(0, cut + "{usage}".length());
        }
        return ColorUtils.translate(template.replace("{usage}", usage).replace("{description}", description))
                .clickEvent(ClickEvent.suggestCommand(fill))
                .hoverEvent(HoverEvent.showText(Component.text(usage)));
    }

    static boolean allowed(@NotNull CommandSender sender, String permission) {
        return permission == null || permission.isBlank() || sender.hasPermission(permission);
    }

    private void deny(@NotNull CommandContext context) {
        if (spec.permissionDenied() != null) {
            spec.permissionDenied().run(context);
        }
    }
}
