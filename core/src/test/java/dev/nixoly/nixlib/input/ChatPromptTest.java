package dev.nixoly.nixlib.input;

import be.seeseemelk.mockbukkit.MockBukkit;
import be.seeseemelk.mockbukkit.ServerMock;
import be.seeseemelk.mockbukkit.entity.PlayerMock;
import dev.nixoly.nixlib.NixLib;
import io.papermc.paper.chat.ChatRenderer;
import io.papermc.paper.event.player.AsyncChatEvent;
import net.kyori.adventure.text.Component;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;

class ChatPromptTest {

    private ServerMock server;
    private PlayerMock player;

    @BeforeEach
    void setUp() {
        server = MockBukkit.mock();
        NixLib.bootstrap(MockBukkit.createMockPlugin("nixlib"));
        player = server.addPlayer();
    }

    @AfterEach
    void tearDown() {
        ChatPrompt.cancelAll();
        NixLib.shutdown();
        MockBukkit.unmock();
    }

    @Test
    void deliversParsedValue() {
        AtomicReference<Integer> answer = new AtomicReference<>();
        ChatPrompt.ask(player)
                .message(Component.text("Amount?"))
                .parse(Integer::valueOf, Component.text("Not a number"))
                .then(answer::set);

        AsyncChatEvent event = chat(" 42 ");
        server.getScheduler().performTicks(1);

        assertThat(event.isCancelled()).isTrue();
        assertThat(answer.get()).isEqualTo(42);
        assertThat(ChatPrompt.isWaiting(player.getUniqueId())).isFalse();
        assertThat(player.nextComponentMessage()).isEqualTo(Component.text("Amount?"));
        assertThat(chat("hello").isCancelled()).isFalse();
    }

    @Test
    void invalidInputKeepsPromptOpen() {
        AtomicReference<Integer> answer = new AtomicReference<>();
        ChatPrompt.ask(player).parse(Integer::valueOf, Component.text("Not a number")).then(answer::set);

        chat("abc");
        server.getScheduler().performTicks(1);
        assertThat(player.nextComponentMessage()).isEqualTo(Component.text("Not a number"));
        assertThat(ChatPrompt.isWaiting(player.getUniqueId())).isTrue();

        chat("5");
        server.getScheduler().performTicks(1);
        assertThat(answer.get()).isEqualTo(5);
    }

    @Test
    void tooManyAttemptsEndsPrompt() {
        List<ChatPrompt.Reason> reasons = new ArrayList<>();
        ChatPrompt.ask(player).parse(Integer::valueOf, null).maxAttempts(2).onCancel(reasons::add).then(v -> {});

        chat("a");
        chat("b");
        server.getScheduler().performTicks(1);

        assertThat(reasons).containsExactly(ChatPrompt.Reason.TOO_MANY_ATTEMPTS);
        assertThat(ChatPrompt.isWaiting(player.getUniqueId())).isFalse();
    }

    @Test
    void cancelWordEndsPrompt() {
        AtomicReference<String> answer = new AtomicReference<>();
        for (String typed : List.of("IPTAL", "\u0130ptal", "\u0130PTAL", " iptal ", "Cancel")) {
            List<ChatPrompt.Reason> reasons = new ArrayList<>();
            ChatPrompt.ask(player).cancelWords("iptal", "cancel").onCancel(reasons::add).then(answer::set);

            chat(typed);
            server.getScheduler().performTicks(1);

            assertThat(reasons).as(typed).containsExactly(ChatPrompt.Reason.CANCELLED);
        }
        assertThat(answer.get()).isNull();
    }

    @Test
    void aPlayerWhoCameBackIsNotAskedForTheOldSession() {
        List<ChatPrompt.Reason> reasons = new ArrayList<>();
        player.disconnect();
        server.addPlayer(new PlayerMock(server, player.getName(), player.getUniqueId()));

        ChatPrompt.ask(player).onCancel(reasons::add).then(v -> {});
        server.getScheduler().performTicks(1);

        assertThat(reasons).containsExactly(ChatPrompt.Reason.QUIT);
        assertThat(ChatPrompt.isWaiting(player.getUniqueId())).isFalse();
    }

    @Test
    void quitCancels() {
        List<ChatPrompt.Reason> reasons = new ArrayList<>();
        ChatPrompt.ask(player).onCancel(reasons::add).then(v -> {});

        player.disconnect();

        assertThat(reasons).containsExactly(ChatPrompt.Reason.QUIT);
        assertThat(ChatPrompt.isWaiting(player.getUniqueId())).isFalse();
    }

    @Test
    void playerWhoLeftIsNotAsked() {
        List<ChatPrompt.Reason> reasons = new ArrayList<>();
        player.disconnect();

        ChatPrompt.ask(player).onCancel(reasons::add).then(v -> {});

        assertThat(reasons).containsExactly(ChatPrompt.Reason.QUIT);
        assertThat(ChatPrompt.isWaiting(player.getUniqueId())).isFalse();
    }

    @Test
    void timesOutAndReplaces() {
        List<ChatPrompt.Reason> first = new ArrayList<>();
        List<ChatPrompt.Reason> second = new ArrayList<>();
        ChatPrompt.ask(player).onCancel(first::add).then(v -> {});
        ChatPrompt.ask(player).timeout(Duration.ofSeconds(1)).onCancel(second::add).then(v -> {});

        server.getScheduler().performTicks(25);

        assertThat(first).containsExactly(ChatPrompt.Reason.REPLACED);
        assertThat(second).containsExactly(ChatPrompt.Reason.TIMEOUT);
    }

    private AsyncChatEvent chat(String text) {
        Component message = Component.text(text);
        AsyncChatEvent event = new AsyncChatEvent(false, player, new HashSet<>(), ChatRenderer.defaultRenderer(),
                message, message, null);
        server.getPluginManager().callEvent(event);
        return event;
    }
}
