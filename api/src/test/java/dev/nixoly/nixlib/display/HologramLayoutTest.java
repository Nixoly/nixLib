package dev.nixoly.nixlib.display;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.JoinConfiguration;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class HologramLayoutTest {

    private static final HologramLine TOP = HologramLine.text(Component.text("top"));
    private static final HologramLine LOW = HologramLine.text(Component.text("low"));
    private static final HologramLine ITEM = new HologramLine.Item(null);

    @Test
    void neighbouringTextLinesShareOneEntity() {
        assertThat(HologramLayout.layout(List.of(TOP, LOW), 1)).containsExactly(
                new HologramLayout.TextPart(Component.join(JoinConfiguration.newlines(), Component.text("top"), Component.text("low")), 0));
    }

    @Test
    void itemsSplitTheTextAndStackDownwards() {
        List<HologramLayout.Part> parts = HologramLayout.layout(List.of(TOP, ITEM, LOW), 1);

        assertThat(parts).extracting(HologramLayout.Part::offset).containsExactly(0.75, 0.5, 0.0);
        assertThat(HologramLayout.height(List.of(TOP, ITEM, LOW), 1)).isEqualTo(1.0);
    }

    @Test
    void scaleStretchesTheSpacing() {
        assertThat(HologramLayout.layout(List.of(TOP, ITEM), 2)).extracting(HologramLayout.Part::offset)
                .containsExactly(1.0, 0.5);
    }

    @Test
    void noLinesMeansNoEntities() {
        assertThat(HologramLayout.layout(List.of(), 1)).isEmpty();
    }
}
