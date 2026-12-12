package dev.nixoly.nixlib.world;

import org.bukkit.Location;
import org.bukkit.Particle;
import org.bukkit.World;
import org.bukkit.entity.Player;
import org.bukkit.util.Vector;

import java.util.Arrays;
import java.util.Collection;

public final class ParticleShape {

    private final double[] xs;
    private final double[] ys;
    private final double[] zs;

    private ParticleShape(double[] xs, double[] ys, double[] zs) {
        this.xs = xs;
        this.ys = ys;
        this.zs = zs;
    }

    public static ParticleShape line(Vector from, Vector to, double spacing) {
        Vector delta = to.clone().subtract(from);
        int points = Math.max(2, (int) Math.ceil(delta.length() / positive(spacing)) + 1);
        Points out = new Points(points);
        for (int i = 0; i < points; i++) {
            double t = (double) i / (points - 1);
            out.add(from.getX() + delta.getX() * t, from.getY() + delta.getY() * t, from.getZ() + delta.getZ() * t);
        }
        return out.shape();
    }

    public static ParticleShape circle(double radius, int points) {
        Points out = new Points(atLeast(points, 3));
        for (int i = 0; i < points; i++) {
            double angle = 2 * Math.PI * i / points;
            out.add(Math.cos(angle) * radius, 0, Math.sin(angle) * radius);
        }
        return out.shape();
    }

    public static ParticleShape sphere(double radius, int points) {
        Points out = new Points(atLeast(points, 4));
        double golden = Math.PI * (3 - Math.sqrt(5));
        for (int i = 0; i < points; i++) {
            double y = 1 - 2.0 * (i + 0.5) / points;
            double ring = Math.sqrt(1 - y * y);
            double angle = golden * i;
            out.add(Math.cos(angle) * ring * radius, y * radius, Math.sin(angle) * ring * radius);
        }
        return out.shape();
    }

    public static ParticleShape helix(double radius, double height, double turns, int points) {
        Points out = new Points(atLeast(points, 2));
        for (int i = 0; i < points; i++) {
            double t = (double) i / (points - 1);
            double angle = 2 * Math.PI * turns * t;
            out.add(Math.cos(angle) * radius, height * t, Math.sin(angle) * radius);
        }
        return out.shape();
    }

    public static ParticleShape cuboidEdges(Vector min, Vector max, double spacing) {
        double x0 = Math.min(min.getX(), max.getX());
        double y0 = Math.min(min.getY(), max.getY());
        double z0 = Math.min(min.getZ(), max.getZ());
        double x1 = Math.max(min.getX(), max.getX());
        double y1 = Math.max(min.getY(), max.getY());
        double z1 = Math.max(min.getZ(), max.getZ());
        double[][] corners = {
                {x0, y0, z0}, {x1, y0, z0}, {x1, y0, z1}, {x0, y0, z1},
                {x0, y1, z0}, {x1, y1, z0}, {x1, y1, z1}, {x0, y1, z1}};
        int[][] edges = {{0, 1}, {1, 2}, {2, 3}, {3, 0}, {4, 5}, {5, 6}, {6, 7}, {7, 4}, {0, 4}, {1, 5}, {2, 6}, {3, 7}};
        Points out = new Points(64);
        for (int[] edge : edges) {
            double[] a = corners[edge[0]];
            double[] b = corners[edge[1]];
            double length = Math.sqrt(sq(b[0] - a[0]) + sq(b[1] - a[1]) + sq(b[2] - a[2]));
            int steps = Math.max(1, (int) Math.ceil(length / positive(spacing)));
            for (int i = 0; i < steps; i++) {
                double t = (double) i / steps;
                out.add(a[0] + (b[0] - a[0]) * t, a[1] + (b[1] - a[1]) * t, a[2] + (b[2] - a[2]) * t);
            }
        }
        return out.shape();
    }

    public int size() {
        return xs.length;
    }

    public ParticleShape rotateY(double radians) {
        double cos = Math.cos(radians);
        double sin = Math.sin(radians);
        double[] nx = new double[xs.length];
        double[] nz = new double[zs.length];
        for (int i = 0; i < xs.length; i++) {
            nx[i] = xs[i] * cos - zs[i] * sin;
            nz[i] = xs[i] * sin + zs[i] * cos;
        }
        return new ParticleShape(nx, ys.clone(), nz);
    }

    public ParticleShape scale(double factor) {
        double[] nx = xs.clone();
        double[] ny = ys.clone();
        double[] nz = zs.clone();
        for (int i = 0; i < nx.length; i++) {
            nx[i] *= factor;
            ny[i] *= factor;
            nz[i] *= factor;
        }
        return new ParticleShape(nx, ny, nz);
    }

    public Vector point(int index) {
        return new Vector(xs[index], ys[index], zs[index]);
    }

    public void spawn(Location origin, Particle particle) {
        spawn(origin, particle, null);
    }

    public <T> void spawn(Location origin, Particle particle, T data) {
        World world = origin.getWorld();
        if (world == null) {
            return;
        }
        double ox = origin.getX();
        double oy = origin.getY();
        double oz = origin.getZ();
        for (int i = 0; i < xs.length; i++) {
            world.spawnParticle(particle, ox + xs[i], oy + ys[i], oz + zs[i], 1, 0, 0, 0, 0, data);
        }
    }

    public <T> void show(Collection<? extends Player> viewers, Location origin, Particle particle, T data) {
        double ox = origin.getX();
        double oy = origin.getY();
        double oz = origin.getZ();
        for (Player viewer : viewers) {
            for (int i = 0; i < xs.length; i++) {
                viewer.spawnParticle(particle, ox + xs[i], oy + ys[i], oz + zs[i], 1, 0, 0, 0, 0, data);
            }
        }
    }

    public <T> void showFrame(Collection<? extends Player> viewers, Location origin, Particle particle, T data,
                              int frame, int pointsPerFrame) {
        if (xs.length == 0) {
            return;
        }
        int start = Math.floorMod(frame * pointsPerFrame, xs.length);
        double ox = origin.getX();
        double oy = origin.getY();
        double oz = origin.getZ();
        for (Player viewer : viewers) {
            for (int n = 0; n < Math.min(pointsPerFrame, xs.length); n++) {
                int i = (start + n) % xs.length;
                viewer.spawnParticle(particle, ox + xs[i], oy + ys[i], oz + zs[i], 1, 0, 0, 0, 0, data);
            }
        }
    }

    private static double sq(double v) {
        return v * v;
    }

    private static double positive(double spacing) {
        if (!(spacing > 0)) {
            throw new IllegalArgumentException("spacing must be positive, got " + spacing);
        }
        return spacing;
    }

    private static int atLeast(int points, int min) {
        if (points < min) {
            throw new IllegalArgumentException("need at least " + min + " points, got " + points);
        }
        return points;
    }

    private static final class Points {
        double[] xs;
        double[] ys;
        double[] zs;
        int size;

        Points(int capacity) {
            xs = new double[capacity];
            ys = new double[capacity];
            zs = new double[capacity];
        }

        void add(double x, double y, double z) {
            if (size == xs.length) {
                xs = Arrays.copyOf(xs, size * 2);
                ys = Arrays.copyOf(ys, size * 2);
                zs = Arrays.copyOf(zs, size * 2);
            }
            xs[size] = x;
            ys[size] = y;
            zs[size] = z;
            size++;
        }

        ParticleShape shape() {
            return new ParticleShape(Arrays.copyOf(xs, size), Arrays.copyOf(ys, size), Arrays.copyOf(zs, size));
        }
    }
}
