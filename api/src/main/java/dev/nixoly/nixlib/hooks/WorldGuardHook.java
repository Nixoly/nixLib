package dev.nixoly.nixlib.hooks;

import dev.nixoly.nixlib.utils.ReflectionUtils;
import dev.nixoly.nixlib.utils.Warnings;
import dev.nixoly.nixlib.world.Cuboid;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;

import java.util.List;

public final class WorldGuardHook {

    private static volatile WorldGuardRegions regions;

    private WorldGuardHook() {
    }

    public static boolean available() {
        Plugin plugin = Bukkit.getPluginManager().getPlugin("WorldGuard");
        return plugin != null && plugin.isEnabled() && regions() != null;
    }

    public static boolean registerFlag(String name, boolean allowedByDefault) {
        if (Bukkit.getPluginManager().getPlugin("WorldGuard") == null || regions() == null) {
            return false;
        }
        return regions().registerFlag(name, allowedByDefault);
    }

    public static List<String> regions(Location location) {
        return available() ? regions().ids(location) : List.of();
    }

    public static boolean inRegion(Location location, String id) {
        return available() && regions().contains(location, id);
    }

    /** Cheap way to skip region checks for players in the wild. The global region does not count. */
    public static boolean hasRegions(World world, int chunkX, int chunkZ) {
        return available() && regions().inChunk(world, chunkX, chunkZ);
    }

    public static Cuboid bounds(World world, String id) {
        return available() ? regions().bounds(world, id) : null;
    }

    public static Boolean flag(Location location, Player player, String name) {
        return available() ? regions().flag(location, player, name) : null;
    }

    public static boolean canBuild(Player player, Location location) {
        return !available() || regions().canBuild(player, location);
    }

    public static boolean canPvp(Player attacker, Player victim) {
        return !available() || regions().canPvp(attacker, victim);
    }

    private static WorldGuardRegions regions() {
        WorldGuardRegions current = regions;
        if (current != null) {
            return current;
        }
        if (!ReflectionUtils.classExists("com.sk89q.worldguard.WorldGuard")) {
            Warnings.once("worldguard-hook", "This WorldGuard version is not supported, region checks are off. WorldGuard 7 is needed.");
            return null;
        }
        current = new WorldGuardRegions();
        regions = current;
        return current;
    }
}
