package dev.nixoly.nixlib.command;

import be.seeseemelk.mockbukkit.MockBukkit;
import be.seeseemelk.mockbukkit.ServerMock;
import be.seeseemelk.mockbukkit.entity.PlayerMock;
import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.StringReader;
import com.mojang.brigadier.arguments.ArgumentType;
import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import com.mojang.brigadier.suggestion.Suggestion;
import com.mojang.brigadier.tree.ArgumentCommandNode;
import com.mojang.brigadier.tree.CommandNode;
import org.bukkit.command.CommandSender;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.function.Function;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class BrigadierTreeTest {

    private final List<String> calls = new ArrayList<>();
    private final CommandDispatcher<CommandSender> dispatcher = new CommandDispatcher<>();
    private PlayerMock steve;

    @BeforeEach
    void setUp() {
        ServerMock server = MockBukkit.mock();
        steve = server.addPlayer("Steve");
    }

    @AfterEach
    void tearDown() {
        MockBukkit.unmock();
    }

    @Test
    void runsTypedSubCommandsWithTheirValues() throws Exception {
        register(economy());

        dispatcher.execute("eco give Steve 25 for the win", steve);
        dispatcher.execute("eco give Steve 25", steve);

        assertThat(calls).containsExactly("Steve 25 for the win", "Steve 25 none");
    }

    @Test
    void numberLimitsReachTheClientAndBadNumbersStillGetTheUsageLine() throws Exception {
        register(economy());

        CommandNode<CommandSender> amount = dispatcher.findNode(List.of("eco", "give", "target", "amount"));

        IntegerArgumentType type = (IntegerArgumentType) ((Word) ((ArgumentCommandNode<CommandSender, ?>) amount).getType()).shownAs();
        assertThat(type.getMinimum()).isEqualTo(1);
        assertThat(type.getMaximum()).isEqualTo(100);
        dispatcher.execute("eco give Steve lots", steve);
        assertThat(steve.nextMessage()).contains("Not a whole number: lots");
        assertThat(calls).isEmpty();
    }

    @Test
    void customErrorHandlerStillSeesBadNumbers() throws Exception {
        register(economy().onInvalidArgument((ctx, problem) -> calls.add(problem.argument() + "=" + problem.input())));

        dispatcher.execute("eco give Steve lots", steve);

        assertThat(calls).containsExactly("amount=lots");
    }

    @Test
    void suggestsForTheWordBeingTyped() throws Exception {
        register(economy());

        assertThat(suggest("eco ")).contains("give", "tp");
        assertThat(suggest("eco give S")).containsExactly("Steve");
        assertThat(suggest("eco tp ~ ")).contains("~", "~1");
        assertThat(suggest("eco tp ~ ~")).contains("~1");
        assertThat(suggest("eco old re")).containsExactly("red");
    }

    @Test
    void missingAndUnknownWordsReachTheOldHandlers() throws Exception {
        register(economy().onUnknown(ctx -> calls.add("unknown " + Arrays.toString(ctx.args()))));

        dispatcher.execute("eco give", steve);
        dispatcher.execute("eco nope  x", steve);

        assertThat(steve.nextMessage()).contains("Missing argument <target>");
        assertThat(calls).containsExactly("unknown [nope, , x]");
    }

    @Test
    void permissionHidesTheNodeUnlessThereIsADeniedMessage() throws Exception {
        CommandSpec.Sub secret = CommandSpec.sub("secret").permission("eco.secret").action(ctx -> calls.add("ran")).build();
        register(CommandSpec.builder("a").permission("eco.use").sub(secret));
        register(CommandSpec.builder("b").onPermissionDenied(ctx -> calls.add("denied")).sub(secret));

        assertThatThrownBy(() -> dispatcher.execute("a secret", steve)).isInstanceOf(CommandSyntaxException.class);
        dispatcher.execute("b secret", steve);

        assertThat(calls).containsExactly("denied");
    }

    private CommandSpec.Builder economy() {
        return CommandSpec.builder("eco")
                .sub(CommandSpec.sub("give")
                        .arg("target", Args.player())
                        .arg("amount", Args.integer(1, 100))
                        .optional("reason", Args.greedyString(), "none")
                        .action(ctx -> calls.add(ctx.<PlayerMock>get("target").getName() + " " + ctx.get("amount") + " " + ctx.get("reason"))))
                .sub(CommandSpec.sub("tp")
                        .arg("x", Args.coordinate(Args.Axis.X))
                        .arg("y", Args.coordinate(Args.Axis.Y))
                        .action(ctx -> calls.add("tp")))
                .sub(CommandSpec.sub("old").arg(List.of("red", "blue")).action(ctx -> calls.add("old")));
    }

    private void register(CommandSpec.Builder spec) {
        dispatcher.getRoot().addChild(new BrigadierTree<CommandSender>(new NixCommand(spec.build()), Function.identity(),
                Word::new).build());
    }

    private record Word(ArgumentType<?> shownAs) implements ArgumentType<String> {

        @Override
        public String parse(StringReader reader) {
            int start = reader.getCursor();
            while (reader.canRead() && reader.peek() != ' ') {
                reader.skip();
            }
            return reader.getString().substring(start, reader.getCursor());
        }
    }

    private List<String> suggest(String input) throws Exception {
        return dispatcher.getCompletionSuggestions(dispatcher.parse(input, steve)).get().getList().stream()
                .map(Suggestion::getText).toList();
    }

    @Test
    void readsOnlyItsOwnPartOfARedirectedCommand() throws Exception {
        register(economy());
        dispatcher.register(LiteralArgumentBuilder.<CommandSender>literal("execute")
                .then(LiteralArgumentBuilder.<CommandSender>literal("run").redirect(dispatcher.getRoot())));

        dispatcher.execute("execute run eco give Steve 25", steve);

        assertThat(calls).containsExactly("Steve 25 none");
        assertThat(suggest("execute run eco give S")).containsExactly("Steve");
    }

    @Test
    void labelsWithCapitalsAreReachableInLowerCase() throws Exception {
        register(CommandSpec.builder("Shop").onRoot(ctx -> calls.add(ctx.label())));

        dispatcher.execute("shop", steve);

        assertThat(calls).containsExactly("shop");
    }
}
