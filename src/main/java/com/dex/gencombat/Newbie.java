package com.dex.gencombat;

import org.bukkit.Bukkit;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerJoinEvent;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/**
 * New player protection: the first time a player joins they get {@code newbie.minutes} of online time where nobody
 * can hit them. Owner 30/11/2026: one per IP ({@code newbie.one-per-ip}); hitting a player or stepping into an event
 * zone is warned once (the hit does no damage, the step is pushed back), doing it again ends the protection. /newbie
 * off ends it too. Time left in data.yml.
 */
public final class Newbie implements Listener {

    private final GenCombatPlugin plugin;
    /** online players with protection -> ms left */
    private final Map<UUID, Long> left = new HashMap<>();
    private final Map<UUID, Long> confirm = new HashMap<>();
    /** When the "protected, /newbie off to fight" line was last sent (hits come many per second). */
    private final Map<UUID, Long> attackNoticeAt = new HashMap<>();
    private final java.util.Set<UUID> warnedZone = new java.util.HashSet<>();

    public Newbie(GenCombatPlugin plugin) {
        this.plugin = plugin;
    }

    private YamlConfiguration data() {
        return plugin.data();
    }

    private boolean enabled() {
        return plugin.getConfig().getBoolean("newbie.enabled", true);
    }

    public boolean protectedNow(Player p) {
        if (!enabled()) return false;
        // GenBots' bots: never protected, whatever got loaded for them
        if (p.hasMetadata("genbots-bot") || (p.isPermissionSet("genbots.bot") && p.hasPermission("genbots.bot"))) {
            return false;
        }
        Long l = left.get(p.getUniqueId());
        return l != null && l > 0;
    }

    /** Protection left of anyone: online from memory, offline from data.yml. */
    public long msLeft(UUID id) {
        if (!enabled()) return 0;
        Long l = left.get(id);
        if (l != null) return Math.max(0, l);
        if (Bukkit.getPlayer(id) != null) return 0;
        return Math.max(0, data().getLong("newbie." + id, 0));
    }

    /** Raiding another clan while protected: warned the first time (true = stop), then the protection ends. */
    private final java.util.Set<UUID> warnedRaid = new java.util.HashSet<>();

    public boolean warnRaid(Player p) {
        if (!protectedNow(p)) return false;
        if (warnedRaid.add(p.getUniqueId())) {
            plugin.send(p, "newbie-warn-raid");
            p.playSound(p.getLocation(), org.bukkit.Sound.BLOCK_NOTE_BLOCK_BASS, 1f, 0.6f);
            return true;
        }
        end(p, "newbie-lost-raid");
        return false;
    }

    public long msLeft(Player p) {
        Long l = left.get(p.getUniqueId());
        return l == null ? 0 : Math.max(0, l);
    }

    public static String time(long ms) {
        long s = (ms + 999) / 1000;
        long m = s / 60;
        s %= 60;
        return m > 0 ? m + " phút " + s + " giây" : s + " giây";
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onJoin(PlayerJoinEvent event) {
        load(event.getPlayer());
    }

    /** Protection of a player who just joined (or was online at /reload). */
    public void load(Player p) {
        // GenBots' bots: never protected (players fight them like anyone)
        if (p.hasMetadata("genbots-bot")) return;
        String key = "newbie." + p.getUniqueId();
        if (!data().contains(key)) {
            // first time on the server (players who played before GenCombat get none)
            long ms = p.hasPlayedBefore() ? 0 : Math.max(0, plugin.getConfig().getLong("newbie.minutes", 30)) * 60_000L;
            // one per IP (cracked server: a new name is free); a proxy without IP forwarding (loopback) is not counted
            String ip = ipKey(p);
            boolean ipUsed = false;
            if (ms > 0 && ip != null && plugin.getConfig().getBoolean("newbie.one-per-ip", true)) {
                if (data().contains("newbie-ips." + ip)) {
                    ms = 0;
                    ipUsed = true;
                } else {
                    data().set("newbie-ips." + ip, p.getUniqueId().toString());
                }
            }
            data().set(key, ms);
            plugin.saveData();
            if (enabled() && ipUsed) {
                Bukkit.getScheduler().runTaskLater(plugin, () -> plugin.send(p, "newbie-ip-used"), 40L);
            }
            if (enabled() && ms > 0) {
                Bukkit.getScheduler().runTaskLater(plugin, () -> plugin.send(p, "newbie-start", "minutes",
                        plugin.getConfig().getLong("newbie.minutes", 30)), 40L);
            }
        }
        long ms = data().getLong(key, 0);
        if (ms > 0) left.put(p.getUniqueId(), ms);
    }

    /** IP as a data key, null when unknown or loopback (a proxy without IP forwarding). */
    private static String ipKey(Player p) {
        var addr = p.getAddress();
        if (addr == null || addr.getAddress() == null || addr.getAddress().isLoopbackAddress()) return null;
        return addr.getAddress().getHostAddress().replace('.', '_').replace(':', '_');
    }

    /**
     * Owner 01/12/2026: a protected player hitting another player never loses the protection (no misclick): the hit
     * is cancelled and he is told how long is left and that /newbie off ends it (at most every 3 seconds).
     */
    public void blockedAttack(Player p) {
        long now = System.currentTimeMillis();
        Long at = attackNoticeAt.get(p.getUniqueId());
        if (at != null && now - at < 3000) return;
        attackNoticeAt.put(p.getUniqueId(), now);
        long ms = msLeft(p);
        plugin.send(p, "newbie-attack-blocked", "minutes", Math.max(1, (ms + 59_999) / 60_000), "time", time(ms));
        p.playSound(p.getLocation(), org.bukkit.Sound.BLOCK_NOTE_BLOCK_BASS, 1f, 0.6f);
    }

    /**
     * A protected player steps into an event zone (KOTH, Bang Hội Chiến, Cứ Điểm, Phòng Kho Báu): the first time he
     * is kept out with a warning (true = cancel the move), again ends the protection.
     */
    public boolean warnZone(Player p, String zone) {
        if (warnedZone.add(p.getUniqueId())) {
            plugin.send(p, "newbie-warn-zone", "zone", zone);
            p.playSound(p.getLocation(), org.bukkit.Sound.BLOCK_NOTE_BLOCK_BASS, 1f, 0.6f);
            return true;
        }
        end(p, "newbie-lost-zone", "zone", zone);
        return false;
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onMove(org.bukkit.event.player.PlayerMoveEvent event) {
        if (event.getFrom().getBlockX() == event.getTo().getBlockX() && event.getFrom().getBlockY() == event.getTo().getBlockY()
                && event.getFrom().getBlockZ() == event.getTo().getBlockZ()) return;
        enterZone(event.getPlayer(), event.getFrom(), event.getTo(), event);
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onTeleport(org.bukkit.event.player.PlayerTeleportEvent event) {
        enterZone(event.getPlayer(), event.getFrom(), event.getTo(), event);
    }

    private void enterZone(Player p, org.bukkit.Location from, org.bukkit.Location to, org.bukkit.event.Cancellable event) {
        if (to == null || !protectedNow(p)) return;
        String zone = com.dex.gencore.api.GenMenuApi.eventZone(to);
        if (zone == null || com.dex.gencore.api.GenMenuApi.eventZone(from) != null) return;
        if (warnZone(p, zone)) event.setCancelled(true);
    }

    /** Saves the time left of a leaving player. */
    public void quit(Player p) {
        Long l = left.remove(p.getUniqueId());
        if (l != null) {
            data().set("newbie." + p.getUniqueId(), Math.max(0, l));
        }
        confirm.remove(p.getUniqueId());
    }

    /** Every second: online time counts down. */
    public void tick() {
        for (var it = left.entrySet().iterator(); it.hasNext(); ) {
            var e = it.next();
            long now = e.getValue() - 1000;
            if (now > 0) {
                e.setValue(now);
                continue;
            }
            it.remove();
            data().set("newbie." + e.getKey(), 0);
            Player p = Bukkit.getPlayer(e.getKey());
            if (p != null) plugin.send(p, "newbie-ended");
        }
    }

    public void end(Player p, String message, Object... ph) {
        attackNoticeAt.remove(p.getUniqueId());
        warnedZone.remove(p.getUniqueId());
        warnedRaid.remove(p.getUniqueId());
        if (left.remove(p.getUniqueId()) == null) return;
        data().set("newbie." + p.getUniqueId(), 0);
        plugin.saveData();
        if (message != null) plugin.send(p, message, ph);
    }

    /** Admin: give protection for minutes (0 = remove). */
    public void set(Player p, long minutes) {
        if (minutes <= 0) {
            end(p, null);
            return;
        }
        left.put(p.getUniqueId(), minutes * 60_000L);
        data().set("newbie." + p.getUniqueId(), minutes * 60_000L);
        plugin.saveData();
    }

    /** /newbie off asks twice (10 seconds) before ending it for good. */
    public void off(Player p) {
        if (!protectedNow(p)) {
            plugin.send(p, "newbie-none");
            return;
        }
        Long asked = confirm.get(p.getUniqueId());
        long now = System.currentTimeMillis();
        if (asked == null || now - asked > 10_000) {
            confirm.put(p.getUniqueId(), now);
            plugin.send(p, "newbie-confirm");
            return;
        }
        confirm.remove(p.getUniqueId());
        end(p, "newbie-off");
    }

    /** Plugin disable: time left of online players saved. */
    public void saveAll() {
        for (var e : left.entrySet()) data().set("newbie." + e.getKey(), Math.max(0, e.getValue()));
    }
}
