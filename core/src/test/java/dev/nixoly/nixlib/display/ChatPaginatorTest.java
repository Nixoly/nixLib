package dev.nixoly.nixlib.display;

import be.seeseemelk.mockbukkit.MockBukkit;
import be.seeseemelk.mockbukkit.ServerMock;
import be.seeseemelk.mockbukkit.entity.PlayerMock;
import dev.nixoly.nixlib.utils.ColorUtils;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.event.ClickEvent;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ChatPaginatorTest {

    private ServerMock server;

    @BeforeEach
    void setUp() {
        server = MockBukkit.mock();
    }

    @AfterEach
    void tearDown() {
        MockBukkit.unmock();
    }

    @Test
    void sendsOnePageWithClickableArrows() {
        PlayerMock player = server.addPlayer();
        ChatPaginator paginator = ChatPaginator.builder("/warps {page}").pageSize(3).header("Warps {page}/{pages}").build();
        List<Component> lines = new ArrayList<>();
        for (int i = 1; i <= 7; i++) {
            lines.add(Component.text("warp" + i));
        }

        int shown = paginator.send(player, lines, 99);

        assertThat(shown).isEqualTo(3);
        assertThat(ColorUtils.stripColor(player.nextComponentMessage())).isEqualTo("Warps 3/3");
        assertThat(ColorUtils.stripColor(player.nextComponentMessage())).isEqualTo("warp7");
        Component footer = player.nextComponentMessage();
        assertThat(footer.children()).anySatisfy(child ->
                assertThat(child.clickEvent()).isEqualTo(ClickEvent.runCommand("/warps 2")));
        assertThat(player.nextComponentMessage()).isNull();
    }

    @Test
    void emptyListsSayNothingToShow() {
        PlayerMock player = server.addPlayer();
        ChatPaginator.builder("/x {page}").emptyMessage("&7No warps yet.").build().send(player, List.of(), 1);

        assertThat(ColorUtils.stripColor(player.nextComponentMessage())).isEqualTo("No warps yet.");
        assertThatThrownBy(() -> ChatPaginator.builder("warps")).isInstanceOf(IllegalArgumentException.class);
    }
}
