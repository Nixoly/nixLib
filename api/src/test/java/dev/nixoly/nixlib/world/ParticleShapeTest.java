package dev.nixoly.nixlib.world;

import org.bukkit.util.Vector;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.within;

class ParticleShapeTest {

    @Test
    void circlePointsSitOnTheRadius() {
        ParticleShape circle = ParticleShape.circle(2.5, 24);

        assertThat(circle.size()).isEqualTo(24);
        for (int i = 0; i < circle.size(); i++) {
            Vector p = circle.point(i);
            assertThat(Math.hypot(p.getX(), p.getZ())).isCloseTo(2.5, within(1e-9));
            assertThat(p.getY()).isZero();
        }
    }

    @Test
    void spherePointsStayOnTheSurface() {
        ParticleShape sphere = ParticleShape.sphere(3, 100);

        for (int i = 0; i < sphere.size(); i++) {
            assertThat(sphere.point(i).length()).isCloseTo(3, within(1e-9));
        }
    }

    @Test
    void lineAndEdgesFollowSpacing() {
        ParticleShape line = ParticleShape.line(new Vector(0, 0, 0), new Vector(10, 0, 0), 0.5);
        ParticleShape box = ParticleShape.cuboidEdges(new Vector(0, 0, 0), new Vector(1, 1, 1), 0.5);

        assertThat(line.size()).isEqualTo(21);
        assertThat(line.point(20).getX()).isEqualTo(10.0);
        assertThat(box.size()).isEqualTo(24);
    }

    @Test
    void rotationKeepsDistances() {
        ParticleShape helix = ParticleShape.helix(1, 4, 2, 50);
        ParticleShape turned = helix.rotateY(Math.PI / 3).scale(2);

        for (int i = 0; i < helix.size(); i++) {
            assertThat(turned.point(i).length()).isCloseTo(helix.point(i).length() * 2, within(1e-9));
        }
        assertThatThrownBy(() -> ParticleShape.line(new Vector(), new Vector(1, 0, 0), 0)).isInstanceOf(IllegalArgumentException.class);
    }
}
