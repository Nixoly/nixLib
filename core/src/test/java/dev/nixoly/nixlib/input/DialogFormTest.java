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

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class DialogFormTest {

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
    void chatFallbackWalksEveryField() {
        List<DialogForm.Response> responses = new ArrayList<>();
        DialogForm.builder("&6Create shop")
                .text("name", "Shop name?", "", 16)
                .number("price", "Price per item?", 1, 1000, 1, 10)
                .toggle("public", "Open to everyone?", true)
                .open(player, responses::add);

        assertThat(DialogForm.supported()).isFalse();
        chat("Diamond Corner");
        chat("abc");
        chat("2000");
        chat("25");
        chat("yes");

        assertThat(responses).hasSize(1);
        DialogForm.Response response = responses.get(0);
        assertThat(response.text("name")).isEqualTo("Diamond Corner");
        assertThat(response.number("price")).isEqualTo(25F);
        assertThat(response.toggle("public")).isTrue();
    }

    @Test
    void rejectsBadFieldKeys() {
        assertThatThrownBy(() -> DialogForm.builder("x").text("Bad Key", "?", "", 0)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> DialogForm.builder("x").toggle("a", "?", true).toggle("a", "?", false))
                .isInstanceOf(IllegalArgumentException.class);
    }

    private void chat(String text) {
        Component message = Component.text(text);
        server.getPluginManager().callEvent(new AsyncChatEvent(false, player, new HashSet<>(), ChatRenderer.defaultRenderer(),
                message, message, null));
        server.getScheduler().performTicks(1);
    }
}
