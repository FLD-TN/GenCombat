package com.dex.gencombat;

import com.sk89q.worldedit.bukkit.BukkitAdapter;
import com.sk89q.worldguard.WorldGuard;
import com.sk89q.worldguard.protection.managers.RegionManager;
import com.sk89q.worldguard.protection.regions.ProtectedRegion;
import org.bukkit.Location;
import org.bukkit.World;

/** The only class touching WorldGuard: loaded only when WorldGuard is enabled. */
final class WorldGuardHook {

    static final int NONE = Integer.MIN_VALUE;

    private WorldGuardHook() {
    }

    /** WorldGuard priority of region {@code id} when it contains {@code l}, else {@link #NONE}. */
    static int priorityAt(Location l, String id) {
        World w = l.getWorld();
        if (w == null) return NONE;
        RegionManager rm = WorldGuard.getInstance().getPlatform().getRegionContainer().get(BukkitAdapter.adapt(w));
        if (rm == null) return NONE;
        ProtectedRegion r = rm.getRegion(id);
        if (r == null || !r.contains(l.getBlockX(), l.getBlockY(), l.getBlockZ())) return NONE;
        return r.getPriority();
    }

    /** The region exists in some loaded world (for the load check). */
    static boolean exists(Iterable<World> worlds, String world, String id) {
        for (World w : worlds) {
            if (world != null && !w.getName().equalsIgnoreCase(world)) continue;
            RegionManager rm = WorldGuard.getInstance().getPlatform().getRegionContainer().get(BukkitAdapter.adapt(w));
            if (rm != null && rm.getRegion(id) != null) return true;
        }
        return false;
    }
}
