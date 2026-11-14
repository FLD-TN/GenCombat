package com.dex.gencombat;

import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.data.BlockData;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerMoveEvent;
import org.bukkit.util.Vector;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Safe zones (spawn...): a player in combat cannot walk in. A red glass wall only they see marks the edge
 * (fake blocks, gone when combat ends or they walk away).
 */
public final class SafeZones implements Listener {

    private final GenCombatPlugin plugin;
    /** fake blocks shown to a player */
    private final Map<UUID, Set<Location>> shown = new HashMap<>();

    public SafeZones(GenCombatPlugin plugin) {
        this.plugin = plugin;
    }

    private boolean safe(Location l) {
        return plugin.areas().at(l).has(Areas.Flag.SAFE_ZONE);
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onMove(PlayerMoveEvent event) {
        Location from = event.getFrom();
        Location to = event.getTo();
        if (from.getBlockX() == to.getBlockX() && from.getBlockZ() == to.getBlockZ()
                && from.getBlockY() == to.getBlockY()) return;
        Player p = event.getPlayer();
        if (!plugin.combat().inCombat(p)) return;
        if (!safe(to) || safe(from)) return;
        // pushed back out
        Location back = from.clone();
        back.setYaw(to.getYaw());
        back.setPitch(to.getPitch());
        event.setTo(back);
        Vector away = from.toVector().subtract(to.toVector()).setY(0);
        if (away.lengthSquared() > 0.0001) {
            p.setVelocity(away.normalize().multiply(plugin.getConfig().getDouble("safe-zone.push-back", 0.6)).setY(0.2));
        }
        plugin.actionbar(p, "safe-zone", "seconds", plugin.combat().secondsLeft(p));
    }

    /** Every half second: the fake wall around players in combat near a safe zone. */
    public void tick() {
        if (!plugin.getConfig().getBoolean("safe-zone.barrier", true)) return;
        Material m = Material.matchMaterial(plugin.getConfig().getString("safe-zone.barrier-block", "RED_STAINED_GLASS"));
        BlockData glass = (m == null ? Material.RED_STAINED_GLASS : m).createBlockData();
        int r = Math.max(2, Math.min(8, plugin.getConfig().getInt("safe-zone.barrier-radius", 5)));
        for (UUID id : plugin.combat().tagged().keySet()) {
            Player p = Bukkit.getPlayer(id);
            if (p == null) continue;
            Set<Location> now = new HashSet<>();
            Block feet = p.getLocation().getBlock();
            World w = p.getWorld();
            for (int dx = -r; dx <= r; dx++) {
                for (int dz = -r; dz <= r; dz++) {
                    Block column = feet.getRelative(dx, 0, dz);
                    if (!safe(column.getLocation()) || !edge(column)) continue;
                    for (int dy = -1; dy <= 2; dy++) {
                        Block b = column.getRelative(0, dy, 0);
                        if (b.getType().isAir()) now.add(b.getLocation());
                    }
                }
            }
            Set<Location> old = shown.getOrDefault(id, Set.of());
            Map<Location, BlockData> changes = new HashMap<>();
            for (Location l : old) if (!now.contains(l) && l.getWorld() == w) changes.put(l, l.getBlock().getBlockData());
            for (Location l : now) if (!old.contains(l)) changes.put(l, glass);
            if (!changes.isEmpty()) p.sendMultiBlockChange(changes);
            if (now.isEmpty()) shown.remove(id);
            else shown.put(id, now);
        }
    }

    /** A safe block with an unsafe block next to it (the edge seen from outside). */
    private boolean edge(Block b) {
        return !safe(b.getRelative(1, 0, 0).getLocation()) || !safe(b.getRelative(-1, 0, 0).getLocation())
                || !safe(b.getRelative(0, 0, 1).getLocation()) || !safe(b.getRelative(0, 0, -1).getLocation());
    }

    /** Real blocks back (combat over, quit). */
    public void clear(Player p) {
        Set<Location> old = shown.remove(p.getUniqueId());
        if (old == null || old.isEmpty()) return;
        Map<Location, BlockData> changes = new HashMap<>();
        for (Location l : old) if (l.getWorld() == p.getWorld()) changes.put(l, l.getBlock().getBlockData());
        if (!changes.isEmpty()) p.sendMultiBlockChange(changes);
    }

    public void forget(UUID id) {
        shown.remove(id);
    }
}
