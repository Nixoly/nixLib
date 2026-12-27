package dev.nixoly.nixlib.world;

import dev.nixoly.nixlib.version.ServerType;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.entity.Entity;
import org.jetbrains.annotations.NotNull;

public final class WorldThreadAccess {

    private static final boolean MULTITHREADED = ServerType.detect().isMultithreaded();

    private WorldThreadAccess() {
    }

    public static boolean canReadBlocks(@NotNull Entity entity) {
        if (!MULTITHREADED) {
            return Bukkit.isPrimaryThread();
        }
        return Bukkit.isOwnedByCurrentRegion(entity);
    }

    public static boolean canReadBlocks(@NotNull Location location) {
        if (location.getWorld() == null) {
            return false;
        }
        if (!MULTITHREADED) {
            return Bukkit.isPrimaryThread();
        }
        return Bukkit.isOwnedByCurrentRegion(location);
    }

    public static boolean isMultithreadedServer() {
        return MULTITHREADED;
    }
}
