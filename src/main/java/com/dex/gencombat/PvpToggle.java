package com.dex.gencombat;

import com.dex.gencore.api.GenMenuApi;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Sound;
import org.bukkit.entity.Player;
import org.bukkit.event.Cancellable;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerMoveEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerTeleportEvent;
import org.bukkit.util.Vector;

import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * /pvp on|off: only usable at spawn in configured worlds (default: Main), not while in combat, with a 60s cooldown.
 * While PvP is off: no PvP, no raiding, no enemy drops / debuffs, cannot enter GenEvents zones, generator drop sales
 * pay pvp-toggle.drop-sell-multiplier (15%). AFK for 30 minutes sends them to /spawn (AfkSpawn).
 * Owner 10/12/2026: they also cannot enter the WorldGuard regions of pvp-toggle.blocked-regions (the rich map gens up
 * high in Outpost2); someone already inside (join, region set later) is sent to /spawn.
 */
public final class PvpToggle implements Listener {

    private final GenCombatPlugin plugin;
    private final Set<UUID> off = new HashSet<>();
    private final Map<UUID, Long> cooldownUntil = new HashMap<>();
    private final Map<UUID, Long> noticeAt = new HashMap<>();
    private final Map<UUID, Long> kickedAt = new HashMap<>();
    private volatile boolean active;

    public PvpToggle(GenCombatPlugin plugin) {
        this.plugin = plugin;
    }

    public void setActive(boolean active) {
        this.active = active;
    }

    public boolean isOff(Player p) {
        return active && p != null && off.contains(p.getUniqueId());
    }

    public double incomeMultiplier(Player p) {
        if (!active || !plugin.isEnabled() || !isOff(p)) return 1.0;
        return Math.max(0.0, Math.min(1.0, plugin.getConfig().getDouble("pvp-toggle.drop-sell-multiplier", 0.15)));
    }

    private long sellPercent() {
        return Math.round(Math.max(0.0, Math.min(1.0, plugin.getConfig().getDouble("pvp-toggle.drop-sell-multiplier", 0.15))) * 100);
    }

    public void load(Player p) {
        if (plugin.data().getBoolean("pvp-off." + p.getUniqueId(), false)) {
            off.add(p.getUniqueId());
        } else {
            off.remove(p.getUniqueId());
        }
    }

    public void unload(Player p) {
        off.remove(p.getUniqueId());
        noticeAt.remove(p.getUniqueId());
    }

    public void command(Player p, String[] args) {
        if (!plugin.getConfig().getBoolean("pvp-toggle.enabled", true)) {
            plugin.send(p, "pvp-feature-disabled");
            return;
        }
        if (args.length == 0) {
            if (isOff(p)) plugin.send(p, "pvp-status-off", "percent", sellPercent());
            else plugin.send(p, "pvp-status-on");
            return;
        }
        String sub = args[0].toLowerCase(java.util.Locale.ROOT);
        if (!sub.equals("on") && !sub.equals("off")) {
            plugin.send(p, "pvp-usage");
            return;
        }
        if (plugin.combat().inCombat(p)) {
            plugin.send(p, "pvp-in-combat", "seconds", plugin.combat().secondsLeft(p));
            return;
        }
        if (!allowedWorld(p)) {
            plugin.send(p, "pvp-wrong-world");
            return;
        }
        if (plugin.getConfig().getBoolean("pvp-toggle.require-spawn", true) && !atSpawn(p.getLocation())) {
            plugin.send(p, "pvp-need-spawn");
            return;
        }
        long now = System.currentTimeMillis();
        Long until = cooldownUntil.get(p.getUniqueId());
        if (until != null && until > now) {
            plugin.send(p, "pvp-cooldown", "seconds", (until - now + 999) / 1000);
            return;
        }
        boolean wantOff = sub.equals("off");
        if (wantOff == isOff(p)) {
            plugin.send(p, wantOff ? "pvp-already-off" : "pvp-already-on");
            return;
        }
        if (wantOff) {
            off.add(p.getUniqueId());
        } else {
            off.remove(p.getUniqueId());
        }
        plugin.data().set("pvp-off." + p.getUniqueId(), wantOff);
        plugin.saveData();
        int cd = Math.max(0, plugin.getConfig().getInt("pvp-toggle.cooldown-seconds", 60));
        if (cd > 0) cooldownUntil.put(p.getUniqueId(), now + cd * 1000L);
        if (wantOff) plugin.send(p, "pvp-turned-off", "percent", sellPercent());
        else plugin.send(p, "pvp-turned-on");
        p.playSound(p.getLocation(), Sound.BLOCK_NOTE_BLOCK_PLING, 1f, wantOff ? 0.8f : 1.2f);
    }

    private boolean allowedWorld(Player p) {
        List<String> worlds = plugin.getConfig().getStringList("pvp-toggle.allowed-worlds");
        if (worlds.isEmpty()) return true;
        String current = p.getWorld().getName();
        for (String w : worlds) {
            if (w != null && w.equalsIgnoreCase(current)) return true;
        }
        return false;
    }

    private boolean atSpawn(Location l) {
        return GenMenuApi.inSpawn(l) || plugin.areas().at(l).has(Areas.Flag.SAFE_ZONE);
    }

    public void notifyThrottled(Player p, String key, Object... ph) {
        long now = System.currentTimeMillis();
        Long last = noticeAt.get(p.getUniqueId());
        if (last != null && now - last < 1500L) return;
        noticeAt.put(p.getUniqueId(), now);
        plugin.send(p, key, ph);
        p.playSound(p.getLocation(), Sound.BLOCK_NOTE_BLOCK_BASS, 1f, 0.6f);
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onJoin(PlayerJoinEvent event) {
        Player p = event.getPlayer();
        load(p);
        Bukkit.getScheduler().runTaskLater(plugin, () -> {
            if (p.isOnline() && isOff(p) && blockedRegion(p.getLocation()) != null) kickOut(p);
        }, 20L);
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onQuit(PlayerQuitEvent event) {
        unload(event.getPlayer());
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onMove(PlayerMoveEvent event) {
        Location from = event.getFrom();
        Location to = event.getTo();
        if (to == null || (from.getBlockX() == to.getBlockX() && from.getBlockY() == to.getBlockY()
                && from.getBlockZ() == to.getBlockZ())) return;
        if (!checkZone(event.getPlayer(), from, to, event)) return;
        Vector away = from.toVector().subtract(to.toVector()).setY(0);
        if (away.lengthSquared() > 0.0001) {
            event.getPlayer().setVelocity(away.normalize().multiply(0.5).setY(0.2));
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onTeleport(PlayerTeleportEvent event) {
        checkZone(event.getPlayer(), event.getFrom(), event.getTo(), event);
    }

    private boolean checkZone(Player p, Location from, Location to, Cancellable event) {
        if (to == null || !isOff(p)) return false;
        String zone = GenMenuApi.eventZone(to);
        if (zone != null && GenMenuApi.eventZone(from) == null) {
            event.setCancelled(true);
            notifyThrottled(p, "pvp-zone-blocked", "zone", zone);
            return true;
        }
        if (blockedRegion(to) == null) return false;
        if (blockedRegion(from) != null) {
            // already inside (logged in there, region set later): only /spawn gets them out
            if (!(event instanceof PlayerTeleportEvent)) kickOut(p);
            return false;
        }
        event.setCancelled(true);
        notifyThrottled(p, "pvp-region-blocked");
        return true;
    }

    /** First region of pvp-toggle.blocked-regions containing {@code l} ('name' or 'world:name'), else null. */
    private String blockedRegion(Location l) {
        if (l == null || l.getWorld() == null) return null;
        List<String> list = plugin.getConfig().getStringList("pvp-toggle.blocked-regions");
        if (list.isEmpty() || !plugin.getServer().getPluginManager().isPluginEnabled("WorldGuard")) return null;
        String world = l.getWorld().getName();
        for (String entry : list) {
            if (entry == null || entry.isBlank()) continue;
            String id = entry.trim();
            int c = id.indexOf(':');
            if (c >= 0) {
                if (!id.substring(0, c).equalsIgnoreCase(world)) continue;
                id = id.substring(c + 1);
            }
            if (WorldGuardHook.priorityAt(l, id.toLowerCase(java.util.Locale.ROOT)) != WorldGuardHook.NONE) return id;
        }
        return null;
    }

    private void kickOut(Player p) {
        long now = System.currentTimeMillis();
        Long last = kickedAt.get(p.getUniqueId());
        if (last != null && now - last < 3000L) return;
        kickedAt.put(p.getUniqueId(), now);
        String cmd = plugin.getConfig().getString("afk-spawn.command", "spawn");
        if (cmd.startsWith("/")) cmd = cmd.substring(1);
        if (!cmd.isBlank()) p.performCommand(cmd);
        plugin.send(p, "pvp-region-kicked");
    }

    public void cleanup() {
        long now = System.currentTimeMillis();
        cooldownUntil.values().removeIf(t -> t <= now);
        noticeAt.values().removeIf(t -> now - t >= 10_000L);
        kickedAt.values().removeIf(t -> now - t >= 10_000L);
    }
}
