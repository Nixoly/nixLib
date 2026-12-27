package dev.nixoly.nixlib.command;

import com.mojang.brigadier.arguments.ArgumentType;
import com.mojang.brigadier.arguments.DoubleArgumentType;
import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.builder.ArgumentBuilder;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.builder.RequiredArgumentBuilder;
import com.mojang.brigadier.context.CommandContext;
import com.mojang.brigadier.suggestion.SuggestionProvider;
import com.mojang.brigadier.tree.LiteralCommandNode;
import org.bukkit.command.CommandSender;

import java.util.List;
import java.util.Locale;
import java.util.function.Function;

final class BrigadierTree<S> {

    private static final String REST = "args";

    private final NixCommand command;
    private final Function<S, CommandSender> senders;
    private final Function<ArgumentType<?>, ArgumentType<String>> wordShownAs;
    private final SuggestionProvider<S> suggestions;

    BrigadierTree(NixCommand command, Function<S, CommandSender> senders,
                  Function<ArgumentType<?>, ArgumentType<String>> wordShownAs) {
        this.command = command;
        this.senders = senders;
        this.wordShownAs = wordShownAs;
        this.suggestions = (context, builder) -> {
            String input = ownInput(context);
            String[] words = words(input, -1);
            var last = builder.createOffset(builder.getInput().lastIndexOf(' ') + 1);
            for (String option : command.tabComplete(senders.apply(context.getSource()), label(input), words)) {
                last.suggest(option);
            }
            return last.buildFuture();
        };
    }

    LiteralCommandNode<S> build() {
        CommandSpec spec = command.spec();
        LiteralArgumentBuilder<S> root = literal(spec.label().toLowerCase(Locale.ROOT), spec.permission());
        for (CommandSpec.Sub sub : spec.subs()) {
            for (String name : sub.names()) {
                LiteralArgumentBuilder<S> node = literal(name, sub.permission());
                arguments(node, sub.arguments(), !sub.argSuggestions().isEmpty() || sub.arguments().isEmpty());
                root.then(node);
            }
        }
        boolean mixed = !spec.subs().isEmpty() || spec.help();
        arguments(root, mixed ? List.of() : spec.rootArguments(), mixed || spec.rootArguments().isEmpty());
        return root.build();
    }

    private void arguments(ArgumentBuilder<S, ?> parent, List<CommandSpec.Argument> arguments, boolean open) {
        if (open) {
            parent.then(rest(REST));
        } else {
            parent.then(chain(arguments, 0));
        }
    }

    private ArgumentBuilder<S, ?> chain(List<CommandSpec.Argument> arguments, int index) {
        CommandSpec.Argument argument = arguments.get(index);
        ArgumentType<?> type = clientType(argument.type().syntax());
        if (type == null) {
            return rest(argument.name());
        }
        RequiredArgumentBuilder<S, ?> node = RequiredArgumentBuilder.<S, String>argument(argument.name(), wordShownAs.apply(type))
                .suggests(suggestions)
                .executes(this::run);
        if (index + 1 < arguments.size()) {
            node.then(chain(arguments, index + 1));
        } else {
            node.then(rest(REST));
        }
        return node;
    }

    private static ArgumentType<?> clientType(ArgumentSyntax syntax) {
        if (syntax instanceof ArgumentSyntax.Word) {
            return StringArgumentType.word();
        }
        if (syntax instanceof ArgumentSyntax.Whole whole) {
            return IntegerArgumentType.integer(whole.min(), whole.max());
        }
        if (syntax instanceof ArgumentSyntax.Decimal decimal) {
            return DoubleArgumentType.doubleArg(decimal.min(), decimal.max());
        }
        return null;
    }

    private ArgumentBuilder<S, ?> rest(String name) {
        return RequiredArgumentBuilder.<S, String>argument(name, StringArgumentType.greedyString())
                .suggests(suggestions)
                .executes(this::run);
    }

    private LiteralArgumentBuilder<S> literal(String name, String permission) {
        LiteralArgumentBuilder<S> node = LiteralArgumentBuilder.<S>literal(name).executes(this::run);
        if (permission != null && !permission.isBlank() && command.spec().permissionDenied() == null) {
            node.requires(source -> senders.apply(source).hasPermission(permission));
        }
        return node;
    }

    private int run(CommandContext<S> context) {
        String input = ownInput(context);
        command.execute(senders.apply(context.getSource()), label(input), words(input, 0));
        return com.mojang.brigadier.Command.SINGLE_SUCCESS;
    }

    private static String ownInput(CommandContext<?> context) {
        return context.getInput().substring(context.getLastChild().getRange().getStart());
    }

    private static String label(String input) {
        int end = input.indexOf(' ');
        String label = end < 0 ? input : input.substring(0, end);
        return label.startsWith("/") ? label.substring(1) : label;
    }

    private static String[] words(String input, int limit) {
        int start = input.indexOf(' ');
        return start < 0 || start == input.length() - 1 && limit == 0 ? new String[0] : input.substring(start + 1).split(" ", limit);
    }
}
