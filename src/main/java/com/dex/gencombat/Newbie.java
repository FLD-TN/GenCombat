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
 * can hit them and they can hit nobody. Hitting someone (lose-on-attack) or /newbie off ends it. Time left in data.yml.
 */
public final class Newbie implements Listener {

    private final GenCombatPlugin plugin;
    /** online players with protection -> ms left */
    private final Map<UUID, Long> left = new HashMap<>();
    private final Map<UUID, Long> confirm = new HashMap<>();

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
        Long l = left.get(p.getUniqueId());
        return l != null && l > 0;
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
        String key = "newbie." + p.getUniqueId();
        if (!data().contains(key)) {
            // first time on the server (players who played before GenCombat get none)
            long ms = p.hasPlayedBefore() ? 0 : Math.max(0, plugin.getConfig().getLong("newbie.minutes", 30)) * 60_000L;
            data().set(key, ms);
            plugin.saveData();
            if (enabled() && ms > 0) {
                Bukkit.getScheduler().runTaskLater(plugin, () -> plugin.send(p, "newbie-start", "minutes",
                        plugin.getConfig().getLong("newbie.minutes", 30)), 40L);
            }
        }
        long ms = data().getLong(key, 0);
        if (ms > 0) left.put(p.getUniqueId(), ms);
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

    public void end(Player p, String message) {
        if (left.remove(p.getUniqueId()) == null) return;
        data().set("newbie." + p.getUniqueId(), 0);
        plugin.saveData();
        if (message != null) plugin.send(p, message);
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
