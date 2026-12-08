package dev.nixoly.nixlib.command;

import be.seeseemelk.mockbukkit.MockBukkit;
import be.seeseemelk.mockbukkit.ServerMock;
import be.seeseemelk.mockbukkit.entity.PlayerMock;
import dev.nixoly.nixlib.utils.ColorUtils;
import org.bukkit.GameMode;
import org.bukkit.entity.Player;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class TypedArgumentsTest {

    private ServerMock server;
    private PlayerMock sender;
    private PlayerMock target;

    @BeforeEach
    void setUp() {
        server = MockBukkit.mock();
        MockBukkit.createMockPlugin("nixlib");
        sender = server.addPlayer("Alex");
        target = server.addPlayer("Steve");
    }

    @AfterEach
    void tearDown() {
        MockBukkit.unmock();
    }

    private NixCommand eco(AtomicReference<String> result, List<ArgumentProblem> problems) {
        return new NixCommand(CommandSpec.builder("eco")
                .sub(CommandSpec.sub("give")
                        .arg("target", Args.player())
                        .arg("amount", Args.integer(1, 64))
                        .optional("reason", Args.greedyString(), "none")
                        .action(ctx -> {
                            Player p = ctx.get("target");
                            int amount = ctx.get("amount");
                            result.set(p.getName() + ":" + amount + ":" + ctx.get("reason"));
                        }))
                .sub(CommandSpec.sub("mode")
                        .arg("mode", Args.enumValue(GameMode.class))
                        .optional("for", Args.duration(), Duration.ofMinutes(1))
                        .action(ctx -> result.set(ctx.<GameMode>get("mode") + "/" + ctx.<Duration>get("for").toSeconds())))
                .onInvalidArgument(problems == null ? null : (ctx, problem) -> problems.add(problem))
                .build());
    }

    @Test
    void parsesTypedArgs() {
        AtomicReference<String> result = new AtomicReference<>();
        NixCommand cmd = eco(result, new ArrayList<>());

        cmd.execute(sender, "eco", new String[]{"give", "Steve", "10"});
        assertThat(result.get()).isEqualTo("Steve:10:none");

        cmd.execute(sender, "eco", new String[]{"mode", "Creative", "2m"});
        assertThat(result.get()).isEqualTo("CREATIVE/120");
    }

    @Test
    void greedyTakesRest() {
        AtomicReference<String> result = new AtomicReference<>();
        NixCommand cmd = eco(result, new ArrayList<>());

        cmd.execute(sender, "eco", new String[]{"give", "Steve", "3", "for", "the", "event"});

        assertThat(result.get()).isEqualTo("Steve:3:for the event");
    }

    @Test
    void missingArgReportsUsage() {
        AtomicReference<String> result = new AtomicReference<>();
        List<ArgumentProblem> problems = new ArrayList<>();
        NixCommand cmd = eco(result, problems);

        cmd.execute(sender, "eco", new String[]{"give", "Steve"});

        assertThat(result.get()).isNull();
        assertThat(problems).hasSize(1);
        assertThat(problems.get(0).argument()).isEqualTo("amount");
        assertThat(problems.get(0).input()).isNull();
        assertThat(problems.get(0).usage()).isEqualTo("/eco give <target> <amount> [reason...]");
    }

    @Test
    void rejectsOutOfRange() {
        AtomicReference<String> result = new AtomicReference<>();
        NixCommand cmd = eco(result, null);

        cmd.execute(sender, "eco", new String[]{"give", "Steve", "65"});
        cmd.execute(sender, "eco", new String[]{"give", "Nobody", "1"});

        assertThat(result.get()).isNull();
        assertThat(ColorUtils.stripColor(sender.nextComponentMessage())).isEqualTo("Must be between 1 and 64: 65");
        assertThat(ColorUtils.stripColor(sender.nextComponentMessage())).isEqualTo("Usage: /eco give <target> <amount> [reason...]");
        assertThat(ColorUtils.stripColor(sender.nextComponentMessage())).isEqualTo("Player not found: Nobody");
    }

    @Test
    void rejectsTooManyArguments() {
        AtomicReference<String> result = new AtomicReference<>();
        List<ArgumentProblem> problems = new ArrayList<>();
        NixCommand cmd = eco(result, problems);

        cmd.execute(sender, "eco", new String[]{"mode", "survival", "1m", "extra"});

        assertThat(result.get()).isNull();
        assertThat(problems.get(0).input()).isEqualTo("extra");
    }

    @Test
    void rootTypedArgsAndSubsLiveTogether() {
        AtomicReference<String> result = new AtomicReference<>();
        NixCommand cmd = new NixCommand(CommandSpec.builder("tpa")
                .arg("target", Args.player())
                .onRoot(ctx -> result.set("tpa " + ctx.<Player>get("target").getName()))
                .sub(CommandSpec.sub("accept").action(ctx -> result.set("accept")))
                .onInvalidArgument((ctx, problem) -> result.set("problem " + problem.argument()))
                .build());

        cmd.execute(sender, "tpa", new String[]{"Steve"});
        assertThat(result.get()).isEqualTo("tpa Steve");
        cmd.execute(sender, "tpa", new String[]{"accept"});
        assertThat(result.get()).isEqualTo("accept");
        cmd.execute(sender, "tpa", new String[0]);
        assertThat(result.get()).isEqualTo("problem target");
        assertThat(cmd.tabComplete(sender, "tpa", new String[]{"S"})).containsExactly("Steve");
        assertThat(cmd.tabComplete(sender, "tpa", new String[]{"a"})).containsExactly("accept", "Alex");
    }

    @Test
    void suggestsFromType() {
        NixCommand cmd = eco(new AtomicReference<>(), new ArrayList<>());

        assertThat(cmd.tabComplete(sender, "eco", new String[]{"give", "St"})).containsExactly("Steve");
        assertThat(cmd.tabComplete(sender, "eco", new String[]{"give", "Steve", ""})).isEmpty();
        assertThat(cmd.tabComplete(sender, "eco", new String[]{"mode", "sp"})).containsExactly("spectator");
        assertThat(cmd.tabComplete(sender, "eco", new String[]{"mode", "survival", ""}))
                .containsExactly("30s", "5m", "1h", "1d");
    }

    @Test
    void mixedStylesFailAtBuild() {
        assertThatThrownBy(() -> CommandSpec.sub("x").arg(List.of("a")).arg("n", Args.word()).build())
                .isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> CommandSpec.sub("x").optional("a", Args.word(), null).arg("b", Args.word()).build())
                .isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> CommandSpec.sub("x").arg("a", Args.greedyString()).arg("b", Args.word()).build())
                .isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> CommandSpec.sub("x").arg("a", Args.word()).arg("a", Args.word()).build())
                .isInstanceOf(IllegalStateException.class);
    }

    @Test
    void builtInTypesParse() {
        CommandContext ctx = new CommandContext(sender, "x", new String[0]);
        assertThat(Args.bool().parse(ctx, "YES")).isTrue();
        assertThat(Args.decimal(0, 10).parse(ctx, "2.5")).isEqualTo(2.5);
        assertThatThrownBy(() -> Args.decimal(0, 10).parse(ctx, "NaN")).isInstanceOf(ArgumentException.class);
        assertThat(Args.choice(List.of("Red", "Blue")).parse(ctx, "blue")).isEqualTo("Blue");
        assertThat(Args.world().parse(ctx, server.getWorlds().get(0).getName())).isEqualTo(server.getWorlds().get(0));
        assertThat(Args.offlinePlayer().parse(ctx, "Steve")).isEqualTo(target);
        assertThatThrownBy(() -> Args.integer().parse(ctx, "1.5")).isInstanceOf(ArgumentException.class)
                .hasMessage("Not a whole number: 1.5");
    }
}
