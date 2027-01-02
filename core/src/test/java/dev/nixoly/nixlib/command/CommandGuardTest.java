package dev.nixoly.nixlib.command;

import be.seeseemelk.mockbukkit.MockBukkit;
import be.seeseemelk.mockbukkit.ServerMock;
import be.seeseemelk.mockbukkit.entity.PlayerMock;
import dev.nixoly.nixlib.utils.ColorUtils;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.event.ClickEvent;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class CommandGuardTest {

    private ServerMock server;
    private PlayerMock player;

    @BeforeEach
    void setUp() {
        server = MockBukkit.mock();
        MockBukkit.createMockPlugin("nixlib");
        player = server.addPlayer("Alex");
    }

    @AfterEach
    void tearDown() {
        MockBukkit.unmock();
    }

    @Test
    void cooldownBlocksRepeatsUntilBypassed() {
        AtomicInteger kits = new AtomicInteger();
        NixCommand command = new NixCommand(CommandSpec.builder("kit")
                .sub(CommandSpec.sub("daily").cooldown(Duration.ofHours(24)).action(ctx -> kits.incrementAndGet()))
                .cooldownBypass("kit.bypass")
                .messages("&cWait {time}.", "&eAgain within {seconds}s.")
                .build());

        command.execute(player, "kit", new String[]{"daily"});
        command.execute(player, "kit", new String[]{"daily"});

        assertThat(kits).hasValue(1);
        assertThat(messages()).containsExactly("Wait 1d.");
        player.addAttachment(MockBukkit.createMockPlugin(), "kit.bypass", true);
        command.execute(player, "kit", new String[]{"daily"});
        assertThat(kits).hasValue(2);
        command.execute(server.getConsoleSender(), "kit", new String[]{"daily"});
        assertThat(kits).hasValue(3);
    }

    @Test
    void confirmNeedsTheSameCommandTwice() {
        List<String> wiped = new ArrayList<>();
        NixCommand command = new NixCommand(CommandSpec.builder("plot")
                .sub(CommandSpec.sub("clear").arg("name", Args.word()).confirm(Duration.ofSeconds(10))
                        .cooldown(Duration.ofMinutes(1)).action(ctx -> wiped.add(ctx.get("name"))))
                .build());

        command.execute(player, "plot", new String[]{"clear", "home"});
        command.execute(player, "plot", new String[]{"clear", "farm"});
        command.execute(player, "plot", new String[]{"clear", "home"});

        assertThat(wiped).containsExactly("home");
        assertThat(messages()).containsExactly("Run the command again within 10s to confirm.",
                "Run the command again within 10s to confirm.");
    }

    @Test
    void anExtraWordDoesNotAvoidTheRootCooldownOrConfirmation() {
        AtomicInteger heals = new AtomicInteger();
        NixCommand heal = new NixCommand(CommandSpec.builder("heal").onRoot(ctx -> heals.incrementAndGet())
                .cooldown(Duration.ofMinutes(5)).build());
        heal.execute(player, "heal", new String[]{"me"});
        heal.execute(player, "heal", new String[]{"again"});
        heal.execute(player, "heal", new String[0]);
        assertThat(heals).hasValue(1);

        AtomicInteger resets = new AtomicInteger();
        NixCommand reset = new NixCommand(CommandSpec.builder("reset").onRoot(ctx -> resets.incrementAndGet())
                .confirm(Duration.ofSeconds(10)).build());
        reset.execute(player, "reset", new String[]{"now"});
        assertThat(resets).hasValue(0);
        reset.execute(player, "reset", new String[]{"now"});
        assertThat(resets).hasValue(1);
    }

    @Test
    void unknownWordsReachTheirHandlerWithoutCooldown() {
        AtomicInteger unknown = new AtomicInteger();
        NixCommand command = new NixCommand(CommandSpec.builder("heal").onRoot(ctx -> { })
                .onUnknown(ctx -> unknown.incrementAndGet()).cooldown(Duration.ofMinutes(5)).build());
        command.execute(player, "heal", new String[]{"what"});
        command.execute(player, "heal", new String[]{"what"});

        assertThat(unknown).hasValue(2);
        assertThat(messages()).isEmpty();
    }

    @Test
    void autoHelpListsWhatTheSenderMayUse() {
        NixCommand command = new NixCommand(CommandSpec.builder("shop")
                .description("Open the shop")
                .onRoot(ctx -> { })
                .sub(CommandSpec.sub("sell").arg("amount", Args.integer()).description("Sell your hand"))
                .sub(CommandSpec.sub("reload").permission("shop.admin").description("Reload config"))
                .sub(CommandSpec.sub("info"))
                .autoHelp(2, "Help {page}/{pages}", "{usage} - {description}")
                .build());

        command.execute(player, "shop", new String[]{"help"});
        Component header = player.nextComponentMessage();
        Component first = player.nextComponentMessage();
        Component second = player.nextComponentMessage();

        assertThat(ColorUtils.stripColor(header)).isEqualTo("Help 1/2");
        assertThat(ColorUtils.stripColor(first)).isEqualTo("/shop - Open the shop");
        assertThat(ColorUtils.stripColor(second)).isEqualTo("/shop sell <amount> - Sell your hand");
        assertThat(second.clickEvent()).isEqualTo(ClickEvent.suggestCommand("/shop sell "));
        player.nextComponentMessage();

        command.execute(player, "shop", new String[]{"help", "2"});
        player.nextComponentMessage();
        assertThat(ColorUtils.stripColor(player.nextComponentMessage())).isEqualTo("/shop info");
        assertThat(command.tabComplete(player, "shop", new String[]{"he"})).containsExactly("help");
        assertThatThrownBy(() -> CommandSpec.builder("x").sub(CommandSpec.sub("help")).autoHelp().build())
                .isInstanceOf(IllegalStateException.class);
    }

    private List<String> messages() {
        List<String> out = new ArrayList<>();
        Component next;
        while ((next = player.nextComponentMessage()) != null) {
            out.add(ColorUtils.stripColor(next));
        }
        return out;
    }
}
