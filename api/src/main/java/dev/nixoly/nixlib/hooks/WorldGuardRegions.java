package dev.nixoly.nixlib.hooks;

import com.sk89q.worldedit.bukkit.BukkitAdapter;
import com.sk89q.worldedit.math.BlockVector3;
import com.sk89q.worldguard.LocalPlayer;
import com.sk89q.worldguard.WorldGuard;
import com.sk89q.worldguard.bukkit.WorldGuardPlugin;
import com.sk89q.worldguard.protection.flags.Flag;
import com.sk89q.worldguard.protection.flags.Flags;
import com.sk89q.worldguard.protection.flags.StateFlag;
import com.sk89q.worldguard.protection.flags.registry.FlagConflictException;
import com.sk89q.worldguard.protection.flags.registry.FlagRegistry;
import com.sk89q.worldguard.protection.managers.RegionManager;
import com.sk89q.worldguard.protection.regions.ProtectedCuboidRegion;
import com.sk89q.worldguard.protection.regions.ProtectedRegion;
import com.sk89q.worldguard.protection.regions.RegionContainer;
import com.sk89q.worldguard.protection.regions.RegionQuery;
import dev.nixoly.nixlib.NixLib;
import dev.nixoly.nixlib.world.Cuboid;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.entity.Player;

import java.util.ArrayList;
import java.util.List;

final class WorldGuardRegions {

    private static final int MIN_Y = -4096;
    private static final int MAX_Y = 4096;

    List<String> ids(Location location) {
        List<String> ids = new ArrayList<>();
        for (ProtectedRegion region : query().getApplicableRegions(BukkitAdapter.adapt(location))) {
            ids.add(region.getId());
        }
        return ids;
    }

    boolean contains(Location location, String id) {
        for (ProtectedRegion region : query().getApplicableRegions(BukkitAdapter.adapt(location))) {
            if (region.getId().equalsIgnoreCase(id)) {
                return true;
            }
        }
        return false;
    }

    boolean inChunk(World world, int chunkX, int chunkZ) {
        RegionManager manager = container().get(BukkitAdapter.adapt(world));
        if (manager == null) {
            return false;
        }
        int x = chunkX << 4;
        int z = chunkZ << 4;
        ProtectedRegion column = new ProtectedCuboidRegion("nixlib_chunk", true,
                BlockVector3.at(x, MIN_Y, z), BlockVector3.at(x + 15, MAX_Y, z + 15));
        for (ProtectedRegion region : manager.getApplicableRegions(column)) {
            if (!region.getId().equals(ProtectedRegion.GLOBAL_REGION)) {
                return true;
            }
        }
        return false;
    }

    Cuboid bounds(World world, String id) {
        RegionManager manager = container().get(BukkitAdapter.adapt(world));
        ProtectedRegion region = manager == null ? null : manager.getRegion(id);
        if (region == null || !region.isPhysicalArea()) {
            return null;
        }
        BlockVector3 min = region.getMinimumPoint();
        BlockVector3 max = region.getMaximumPoint();
        return Cuboid.of(world.getName(), min.getBlockX(), min.getBlockY(), min.getBlockZ(),
                max.getBlockX(), max.getBlockY(), max.getBlockZ());
    }

    Boolean flag(Location location, Player player, String name) {
        Flag<?> flag = registry().get(name);
        if (!(flag instanceof StateFlag state)) {
            return null;
        }
        LocalPlayer subject = player == null ? null : WorldGuardPlugin.inst().wrapPlayer(player);
        StateFlag.State value = query().queryState(BukkitAdapter.adapt(location), subject, state);
        return value == null ? null : value == StateFlag.State.ALLOW;
    }

    boolean canBuild(Player player, Location location) {
        LocalPlayer subject = WorldGuardPlugin.inst().wrapPlayer(player);
        return WorldGuard.getInstance().getPlatform().getSessionManager().hasBypass(subject, BukkitAdapter.adapt(location.getWorld()))
                || query().testBuild(BukkitAdapter.adapt(location), subject);
    }

    boolean canPvp(Player attacker, Player victim) {
        LocalPlayer subject = WorldGuardPlugin.inst().wrapPlayer(attacker);
        RegionQuery query = query();
        return query.testBuild(BukkitAdapter.adapt(victim.getLocation()), subject, Flags.PVP)
                && query.queryState(BukkitAdapter.adapt(attacker.getLocation()), subject, Flags.PVP) != StateFlag.State.DENY;
    }

    boolean registerFlag(String name, boolean allowedByDefault) {
        Flag<?> existing = registry().get(name);
        if (existing != null) {
            return existing instanceof StateFlag;
        }
        try {
            registry().register(new StateFlag(name, allowedByDefault));
            return true;
        } catch (FlagConflictException | IllegalStateException tooLate) {
            NixLib.logger().warning("Could not register the WorldGuard flag '" + name + "': " + tooLate.getMessage()
                    + ". Flags must be registered in onLoad.");
            return false;
        }
    }

    private static FlagRegistry registry() {
        return WorldGuard.getInstance().getFlagRegistry();
    }

    private static RegionContainer container() {
        return WorldGuard.getInstance().getPlatform().getRegionContainer();
    }

    private static RegionQuery query() {
        return container().createQuery();
    }
}
