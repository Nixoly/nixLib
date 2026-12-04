package dev.nixoly.nixlib.world;

import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.block.Block;

import java.util.Objects;
import java.util.function.Consumer;

public final class Cuboid {

    private final String world;
    private final int minX;
    private final int minY;
    private final int minZ;
    private final int maxX;
    private final int maxY;
    private final int maxZ;

    private Cuboid(String world, int x1, int y1, int z1, int x2, int y2, int z2) {
        this.world = Objects.requireNonNull(world, "world");
        this.minX = Math.min(x1, x2);
        this.minY = Math.min(y1, y2);
        this.minZ = Math.min(z1, z2);
        this.maxX = Math.max(x1, x2);
        this.maxY = Math.max(y1, y2);
        this.maxZ = Math.max(z1, z2);
    }

    public static Cuboid of(String world, int x1, int y1, int z1, int x2, int y2, int z2) {
        return new Cuboid(world, x1, y1, z1, x2, y2, z2);
    }

    public static Cuboid of(Location a, Location b) {
        World worldA = Objects.requireNonNull(a.getWorld(), "first corner has no world");
        World worldB = Objects.requireNonNull(b.getWorld(), "second corner has no world");
        if (!worldA.equals(worldB)) {
            throw new IllegalArgumentException("corners are in different worlds: " + worldA.getName() + " and " + worldB.getName());
        }
        return new Cuboid(worldA.getName(),
                a.getBlockX(), a.getBlockY(), a.getBlockZ(),
                b.getBlockX(), b.getBlockY(), b.getBlockZ());
    }

    public static Cuboid parse(String text) {
        String[] parts = text.trim().split("\\s*[;,]\\s*");
        if (parts.length != 7) {
            throw new IllegalArgumentException("expected world;x1,y1,z1;x2,y2,z2 but got '" + text + "'");
        }
        try {
            return new Cuboid(parts[0],
                    Integer.parseInt(parts[1]), Integer.parseInt(parts[2]), Integer.parseInt(parts[3]),
                    Integer.parseInt(parts[4]), Integer.parseInt(parts[5]), Integer.parseInt(parts[6]));
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException("bad coordinate in '" + text + "'", e);
        }
    }

    public String world() {
        return world;
    }

    public World bukkitWorld() {
        return Bukkit.getWorld(world);
    }

    public int minX() { return minX; }
    public int minY() { return minY; }
    public int minZ() { return minZ; }
    public int maxX() { return maxX; }
    public int maxY() { return maxY; }
    public int maxZ() { return maxZ; }

    public int sizeX() {
        return maxX - minX + 1;
    }

    public int sizeY() {
        return maxY - minY + 1;
    }

    public int sizeZ() {
        return maxZ - minZ + 1;
    }

    public long volume() {
        return (long) sizeX() * sizeY() * sizeZ();
    }

    public boolean contains(int x, int y, int z) {
        return x >= minX && x <= maxX && y >= minY && y <= maxY && z >= minZ && z <= maxZ;
    }

    public boolean contains(String world, int x, int y, int z) {
        return contains(x, y, z) && this.world.equals(world);
    }

    public boolean contains(Location location) {
        World w = location.getWorld();
        return w != null && contains(w.getName(), location.getBlockX(), location.getBlockY(), location.getBlockZ());
    }

    public boolean contains(Cuboid other) {
        return world.equals(other.world)
                && other.minX >= minX && other.maxX <= maxX
                && other.minY >= minY && other.maxY <= maxY
                && other.minZ >= minZ && other.maxZ <= maxZ;
    }

    public boolean intersects(Cuboid other) {
        return world.equals(other.world)
                && other.minX <= maxX && other.maxX >= minX
                && other.minY <= maxY && other.maxY >= minY
                && other.minZ <= maxZ && other.maxZ >= minZ;
    }

    public Cuboid expand(int amount) {
        return new Cuboid(world, minX - amount, minY - amount, minZ - amount, maxX + amount, maxY + amount, maxZ + amount);
    }

    public Cuboid shift(int dx, int dy, int dz) {
        return new Cuboid(world, minX + dx, minY + dy, minZ + dz, maxX + dx, maxY + dy, maxZ + dz);
    }

    public Location center(World bukkitWorld) {
        return new Location(bukkitWorld, (minX + maxX + 1) / 2.0, (minY + maxY + 1) / 2.0, (minZ + maxZ + 1) / 2.0);
    }

    public int minChunkX() {
        return minX >> 4;
    }

    public int maxChunkX() {
        return maxX >> 4;
    }

    public int minChunkZ() {
        return minZ >> 4;
    }

    public int maxChunkZ() {
        return maxZ >> 4;
    }

    public long chunkCount() {
        return (long) (maxChunkX() - minChunkX() + 1) * (maxChunkZ() - minChunkZ() + 1);
    }

    public void forEachBlock(World bukkitWorld, Consumer<Block> action) {
        for (int y = minY; y <= maxY; y++) {
            for (int z = minZ; z <= maxZ; z++) {
                for (int x = minX; x <= maxX; x++) {
                    action.accept(bukkitWorld.getBlockAt(x, y, z));
                }
            }
        }
    }

    public String serialize() {
        return world + ";" + minX + "," + minY + "," + minZ + ";" + maxX + "," + maxY + "," + maxZ;
    }

    @Override
    public boolean equals(Object o) {
        return o instanceof Cuboid c
                && minX == c.minX && minY == c.minY && minZ == c.minZ
                && maxX == c.maxX && maxY == c.maxY && maxZ == c.maxZ
                && world.equals(c.world);
    }

    @Override
    public int hashCode() {
        int h = world.hashCode();
        h = 31 * h + minX;
        h = 31 * h + minY;
        h = 31 * h + minZ;
        h = 31 * h + maxX;
        h = 31 * h + maxY;
        return 31 * h + maxZ;
    }

    @Override
    public String toString() {
        return "Cuboid{" + serialize() + "}";
    }
}
