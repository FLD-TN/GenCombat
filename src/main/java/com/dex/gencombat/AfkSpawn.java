package com.dex.gencombat;

import com.dex.gencore.api.GenMenuApi;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerQuitEvent;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/**
 * Owner 06/12/2026: a player with PvP off ({@code afk-spawn.only-pvp-off: true}) who stays AFK for
 * {@code afk-spawn.minutes} (30) is sent to /spawn; PvP on = nothing happens.
 * <p>
 * Active = moved more than {@code radius-blocks} from where the AFK timer started AND turned the camera since. Water
 * streams / pistons push a player around without the camera moving, so AFK pools do not count as playing.
 */
public final class AfkSpawn implements Listener {

    private static final class Anchor {
        Location loc;
        long sinceMs;
        float yaw;
        float pitch;
        boolean turned;

        Anchor(Location loc, long sinceMs) {
            reset(loc, sinceMs);
        }

        void reset(Location l, long now) {
            loc = l.clone();
            sinceMs = now;
            yaw = l.getYaw();
            pitch = l.getPitch();
            turned = false;
        }
    }

    private final GenCombatPlugin plugin;
    private final Map<UUID, Anchor> anchors = new HashMap<>();

    public AfkSpawn(GenCombatPlugin plugin) {
        this.plugin = plugin;
    }

    public void tick() {
        if (!plugin.getConfig().getBoolean("afk-spawn.enabled", true)) {
            anchors.clear();
            return;
        }
        boolean onlyPvpOff = plugin.getConfig().getBoolean("afk-spawn.only-pvp-off", true);
        long limitMs = Math.max(1, plugin.getConfig().getInt("afk-spawn.minutes", 30)) * 60_000L;
        double r = Math.max(0.5, plugin.getConfig().getDouble("afk-spawn.radius-blocks", 2.0));
        double radiusSq = r * r;
        long now = System.currentTimeMillis();
        String cmd = plugin.getConfig().getString("afk-spawn.command", "spawn");
        if (cmd.startsWith("/")) cmd = cmd.substring(1);

        for (Player p : Bukkit.getOnlinePlayers()) {
            UUID id = p.getUniqueId();
            Location cur = p.getLocation();
            Anchor a = anchors.get(id);
            if (a == null) {
                anchors.put(id, new Anchor(cur, now));
                continue;
            }
            if (p.hasPermission("gencombat.afk.bypass") || p.hasPermission("gencombat.bypass")
                    || (onlyPvpOff && !plugin.pvpToggle().isOff(p))
                    || GenMenuApi.inSpawn(cur) || plugin.areas().at(cur).has(Areas.Flag.SAFE_ZONE)) {
                a.reset(cur, now);
                continue;
            }
            if (Math.abs(cur.getYaw() - a.yaw) > 1f || Math.abs(cur.getPitch() - a.pitch) > 1f) {
                a.turned = true;
                a.yaw = cur.getYaw();
                a.pitch = cur.getPitch();
            }
            boolean moved = a.loc.getWorld() != cur.getWorld() || a.loc.distanceSquared(cur) > radiusSq;
            if (moved && a.turned) {
                a.reset(cur, now);
                continue;
            }
            if (now - a.sinceMs >= limitMs) {
                a.reset(cur, now);
                if (!cmd.isBlank()) p.performCommand(cmd);
                plugin.send(p, "afk-spawn-teleported", "minutes", limitMs / 60_000L);
            }
        }
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onQuit(PlayerQuitEvent event) {
        anchors.remove(event.getPlayer().getUniqueId());
    }
}
