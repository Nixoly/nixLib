package dev.nixoly.nixlib.input;

import be.seeseemelk.mockbukkit.MockBukkit;
import be.seeseemelk.mockbukkit.ServerMock;
import be.seeseemelk.mockbukkit.entity.PlayerMock;
import dev.nixoly.nixlib.NixLib;
import io.papermc.paper.event.player.AsyncChatEvent;
import io.papermc.paper.chat.ChatRenderer;
import net.kyori.adventure.text.Component;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.HashSet;

import static org.assertj.core.api.Assertions.assertThat;

class SignPromptTest {

    private ServerMock server;

    @BeforeEach
    void setUp() {
        server = MockBukkit.mock();
        NixLib.bootstrap(MockBukkit.createMockPlugin("nixlib"));
    }

    @AfterEach
    void tearDown() {
        SignPrompt.cancelAll();
        ChatPrompt.cancelAll();
        NixLib.shutdown();
        MockBukkit.unmock();
    }

    @Test
    void fallsBackToChatWhereVirtualSignsAreMissing() {
        PlayerMock player = server.addPlayer();
        List<List<String>> answers = new ArrayList<>();

        assertThat(SignPrompt.supported()).isFalse();
        SignPrompt.ask(player).line(1, "^^^").chatFallback(Component.text("Type a name")).then(answers::add);
        Component typed = Component.text("Base");
        server.getPluginManager().callEvent(new AsyncChatEvent(false, player, new HashSet<>(), ChatRenderer.defaultRenderer(),
                typed, typed, null));
        server.getScheduler().performTicks(1);

        assertThat(player.nextComponentMessage()).isEqualTo(Component.text("Type a name"));
        assertThat(answers).containsExactly(List.of("Base", "", "", ""));
    }
}
