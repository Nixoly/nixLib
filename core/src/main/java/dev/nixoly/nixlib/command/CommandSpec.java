package dev.nixoly.nixlib.command;

import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.time.Duration;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.function.BiConsumer;

public final class CommandSpec {

    private final String label;
    private final List<String> aliases;
    private final String description;
    private final String permission;
    private final CommandAction rootAction;
    private final CommandAction fallback;
    private final CommandAction permissionDenied;
    private final List<Sub> subs;
    private final List<SuggestionProvider> rootArgs;
    private final List<Argument> rootArguments;
    private final BiConsumer<CommandContext, ArgumentProblem> invalidArgument;
    private final Duration cooldown;
    private final Duration confirm;
    private final String cooldownBypass;
    private final String cooldownMessage;
    private final String confirmMessage;
    private final boolean help;
    private final int helpPageSize;
    private final String helpHeader;
    private final String helpLine;

    private CommandSpec(Builder builder) {
        this.label = builder.label;
        this.aliases = List.copyOf(builder.aliases);
        this.description = builder.description;
        this.permission = builder.permission;
        this.rootAction = builder.rootAction;
        this.fallback = builder.fallback;
        this.permissionDenied = builder.permissionDenied;
        this.subs = List.copyOf(builder.subs);
        this.rootArgs = List.copyOf(builder.rootArgs);
        this.rootArguments = checked(builder.rootArguments, builder.rootArgs);
        this.invalidArgument = builder.invalidArgument;
        this.cooldown = builder.cooldown;
        this.confirm = builder.confirm;
        this.cooldownBypass = builder.cooldownBypass;
        this.cooldownMessage = builder.cooldownMessage;
        this.confirmMessage = builder.confirmMessage;
        this.help = builder.help;
        this.helpPageSize = builder.helpPageSize;
        this.helpHeader = builder.helpHeader;
        this.helpLine = builder.helpLine;
        if (help && findSub("help") != null) {
            throw new IllegalStateException("autoHelp() adds its own help sub-command; remove the custom one");
        }
    }

    public static Builder builder(@NotNull String label) {
        return new Builder(label);
    }

    public static Sub.Builder sub(@NotNull String name) {
        return new Sub.Builder(name);
    }

    public @NotNull String label() {
        return label;
    }

    public @NotNull List<String> aliases() {
        return aliases;
    }

    public @NotNull String description() {
        return description;
    }

    public @Nullable String permission() {
        return permission;
    }

    public @Nullable CommandAction rootAction() {
        return rootAction;
    }

    public @Nullable CommandAction fallback() {
        return fallback;
    }

    public @Nullable CommandAction permissionDenied() {
        return permissionDenied;
    }

    public @NotNull List<Sub> subs() {
        return subs;
    }

    public @NotNull List<SuggestionProvider> rootArgSuggestions() {
        return rootArgs;
    }

    @NotNull List<Argument> rootArguments() {
        return rootArguments;
    }

    @Nullable BiConsumer<CommandContext, ArgumentProblem> invalidArgument() {
        return invalidArgument;
    }

    public @Nullable Duration cooldown() {
        return cooldown;
    }

    public @Nullable Duration confirm() {
        return confirm;
    }

    @Nullable String cooldownBypass() {
        return cooldownBypass;
    }

    @NotNull String cooldownMessage() {
        return cooldownMessage;
    }

    @NotNull String confirmMessage() {
        return confirmMessage;
    }

    public boolean help() {
        return help;
    }

    int helpPageSize() {
        return helpPageSize;
    }

    @NotNull String helpHeader() {
        return helpHeader;
    }

    @NotNull String helpLine() {
        return helpLine;
    }

    public @Nullable Sub findSub(@NotNull String token) {
        for (Sub sub : subs) {
            for (String name : sub.names()) {
                if (name.equalsIgnoreCase(token)) {
                    return sub;
                }
            }
        }
        return null;
    }

    private static List<Argument> checked(List<Argument> arguments, List<SuggestionProvider> suggestions) {
        if (!arguments.isEmpty() && !suggestions.isEmpty()) {
            throw new IllegalStateException("use either arg(suggestions) or typed arg(name, type) on one command, not both");
        }
        Set<String> names = new HashSet<>();
        boolean optionalSeen = false;
        for (int i = 0; i < arguments.size(); i++) {
            Argument argument = arguments.get(i);
            if (!names.add(argument.name())) {
                throw new IllegalStateException("duplicate argument <" + argument.name() + ">");
            }
            if (argument.optional()) {
                optionalSeen = true;
            } else if (optionalSeen) {
                throw new IllegalStateException("required argument <" + argument.name() + "> comes after an optional one");
            }
            if (argument.type().greedy() && i != arguments.size() - 1) {
                throw new IllegalStateException("greedy argument <" + argument.name() + "> must be the last one");
            }
        }
        return List.copyOf(arguments);
    }

    private static Duration positive(Duration duration) {
        if (duration != null && (duration.isNegative() || duration.isZero())) {
            throw new IllegalArgumentException("duration must be positive: " + duration);
        }
        return duration;
    }

    private static Argument argument(String name, ArgumentType<?> type, boolean optional, Object fallback) {
        if (name == null || name.isBlank() || name.indexOf(' ') >= 0) {
            throw new IllegalArgumentException("argument name must be one word");
        }
        return new Argument(name, Objects.requireNonNull(type, "type"), optional, fallback);
    }

    record Argument(String name, ArgumentType<?> type, boolean optional, Object fallback) {

        String usage() {
            String label = type.greedy() ? name + "..." : name;
            return optional ? "[" + label + "]" : "<" + label + ">";
        }
    }

    public static final class Sub {

        private final List<String> names;
        private final String permission;
        private final CommandAction action;
        private final List<SuggestionProvider> argSuggestions;
        private final List<Argument> arguments;
        private final String description;
        private final Duration cooldown;
        private final Duration confirm;

        private Sub(Builder builder) {
            this.names = List.copyOf(builder.names);
            this.description = builder.description;
            this.cooldown = builder.cooldown;
            this.confirm = builder.confirm;
            this.permission = builder.permission;
            this.action = builder.action;
            this.argSuggestions = List.copyOf(builder.argSuggestions);
            this.arguments = checked(builder.arguments, builder.argSuggestions);
        }

        public @NotNull List<String> names() {
            return names;
        }

        public @NotNull String primary() {
            return names.get(0);
        }

        public @Nullable String permission() {
            return permission;
        }

        public @Nullable CommandAction action() {
            return action;
        }

        public @NotNull List<SuggestionProvider> argSuggestions() {
            return argSuggestions;
        }

        @NotNull List<Argument> arguments() {
            return arguments;
        }

        public @NotNull String description() {
            return description;
        }

        public @Nullable Duration cooldown() {
            return cooldown;
        }

        public @Nullable Duration confirm() {
            return confirm;
        }

        public static final class Builder {

            private final List<String> names = new ArrayList<>();
            private String permission;
            private CommandAction action;
            private final List<SuggestionProvider> argSuggestions = new ArrayList<>();
            private final List<Argument> arguments = new ArrayList<>();
            private String description = "";
            private Duration cooldown;
            private Duration confirm;

            Builder(@NotNull String name) {
                this.names.add(name);
            }

            public Builder aliases(@Nullable Collection<String> aliases) {
                if (aliases != null) {
                    for (String alias : aliases) {
                        if (alias != null && !alias.isBlank()) {
                            names.add(alias);
                        }
                    }
                }
                return this;
            }

            public Builder permission(@Nullable String permission) {
                this.permission = permission;
                return this;
            }

            public Builder description(@NotNull String description) {
                this.description = Objects.requireNonNull(description, "description");
                return this;
            }

            public Builder cooldown(@Nullable Duration cooldown) {
                this.cooldown = positive(cooldown);
                return this;
            }

            public Builder confirm(@Nullable Duration window) {
                this.confirm = positive(window);
                return this;
            }

            public Builder action(@Nullable CommandAction action) {
                this.action = action;
                return this;
            }

            public Builder arg(@NotNull SuggestionProvider suggestions) {
                this.argSuggestions.add(suggestions);
                return this;
            }

            public Builder arg(@NotNull Collection<String> options) {
                List<String> snapshot = List.copyOf(options);
                this.argSuggestions.add(context -> snapshot);
                return this;
            }

            public Builder argNone() {
                this.argSuggestions.add(context -> Collections.emptyList());
                return this;
            }

            public Builder arg(@NotNull String name, @NotNull ArgumentType<?> type) {
                this.arguments.add(argument(name, type, false, null));
                return this;
            }

            public Builder optional(@NotNull String name, @NotNull ArgumentType<?> type, @Nullable Object fallback) {
                this.arguments.add(argument(name, type, true, fallback));
                return this;
            }

            public Sub build() {
                return new Sub(this);
            }
        }
    }

    public static final class Builder {

        private final String label;
        private final List<String> aliases = new ArrayList<>();
        private String description = "";
        private String permission;
        private CommandAction rootAction;
        private CommandAction fallback;
        private CommandAction permissionDenied;
        private final List<Sub> subs = new ArrayList<>();
        private final List<SuggestionProvider> rootArgs = new ArrayList<>();
        private final List<Argument> rootArguments = new ArrayList<>();
        private BiConsumer<CommandContext, ArgumentProblem> invalidArgument;
        private Duration cooldown;
        private Duration confirm;
        private String cooldownBypass;
        private String cooldownMessage = "&cWait {time} before using this again.";
        private String confirmMessage = "&eRun the command again within {seconds}s to confirm.";
        private boolean help;
        private int helpPageSize = 8;
        private String helpHeader = "&8&m        &r &6{label} help &7{page}/{pages} &8&m        ";
        private String helpLine = "&e{usage} &8- &7{description}";

        Builder(@NotNull String label) {
            this.label = label;
        }

        public Builder aliases(@Nullable Collection<String> aliases) {
            if (aliases != null) {
                for (String alias : aliases) {
                    if (alias != null && !alias.isBlank()) {
                        this.aliases.add(alias);
                    }
                }
            }
            return this;
        }

        public Builder description(@NotNull String description) {
            this.description = description;
            return this;
        }

        public Builder permission(@Nullable String permission) {
            this.permission = permission;
            return this;
        }

        public Builder onRoot(@Nullable CommandAction action) {
            this.rootAction = action;
            return this;
        }

        public Builder onUnknown(@Nullable CommandAction action) {
            this.fallback = action;
            return this;
        }

        public Builder onPermissionDenied(@Nullable CommandAction action) {
            this.permissionDenied = action;
            return this;
        }

        public Builder sub(@NotNull Sub sub) {
            this.subs.add(sub);
            return this;
        }

        public Builder sub(@NotNull Sub.Builder sub) {
            return sub(sub.build());
        }

        public Builder arg(@NotNull SuggestionProvider suggestions) {
            this.rootArgs.add(suggestions);
            return this;
        }

        public Builder arg(@NotNull Collection<String> options) {
            List<String> snapshot = List.copyOf(options);
            this.rootArgs.add(context -> snapshot);
            return this;
        }

        public Builder arg(@NotNull String name, @NotNull ArgumentType<?> type) {
            this.rootArguments.add(argument(name, type, false, null));
            return this;
        }

        public Builder optional(@NotNull String name, @NotNull ArgumentType<?> type, @Nullable Object fallback) {
            this.rootArguments.add(argument(name, type, true, fallback));
            return this;
        }

        public Builder onInvalidArgument(@Nullable BiConsumer<CommandContext, ArgumentProblem> handler) {
            this.invalidArgument = handler;
            return this;
        }

        public Builder cooldown(@Nullable Duration cooldown) {
            this.cooldown = positive(cooldown);
            return this;
        }

        public Builder confirm(@Nullable Duration window) {
            this.confirm = positive(window);
            return this;
        }

        public Builder cooldownBypass(@Nullable String permission) {
            this.cooldownBypass = permission;
            return this;
        }

        public Builder messages(@NotNull String cooldown, @NotNull String confirm) {
            this.cooldownMessage = Objects.requireNonNull(cooldown, "cooldown");
            this.confirmMessage = Objects.requireNonNull(confirm, "confirm");
            return this;
        }

        public Builder autoHelp() {
            this.help = true;
            return this;
        }

        public Builder autoHelp(int pageSize, @NotNull String header, @NotNull String line) {
            if (pageSize < 1) {
                throw new IllegalArgumentException("help page size must be at least 1");
            }
            this.help = true;
            this.helpPageSize = pageSize;
            this.helpHeader = Objects.requireNonNull(header, "header");
            this.helpLine = Objects.requireNonNull(line, "line");
            return this;
        }

        public CommandSpec build() {
            return new CommandSpec(this);
        }
    }
}
