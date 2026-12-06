package com.dex.gencombat;

import com.dex.gencore.api.CombatProvider;
import com.dex.gencore.api.GenMenuApi;
import com.dex.gencore.util.Text;
import net.kyori.adventure.bossbar.BossBar;
import org.bukkit.Bukkit;
import org.bukkit.GameMode;
import org.bukkit.Registry;
import org.bukkit.NamespacedKey;
import org.bukkit.Sound;
import org.bukkit.entity.Player;
import org.bukkit.potion.PotionEffectType;

import java.util.HashMap;
import java.util.Iterator;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

/**
 * Who is in combat, until when, against whom. Answers GenCore's "in combat?" questions ({@link CombatProvider}).
 */
public final class CombatManager implements CombatProvider {

    private final GenCombatPlugin plugin;
    private final Map<UUID, Long> until = new HashMap<>();
    /** last enemy of a tagged player */
    private final Map<UUID, UUID> enemy = new HashMap<>();
    private final Map<UUID, BossBar> bars = new HashMap<>();

    public CombatManager(GenCombatPlugin plugin) {
        this.plugin = plugin;
    }

    // ------------------------------------------------------------------ CombatProvider

    @Override
    public boolean inCombat(Player p) {
        Long u = until.get(p.getUniqueId());
        return u != null && u > System.currentTimeMillis();
    }

    @Override
    public long secondsLeft(Player p) {
        Long u = until.get(p.getUniqueId());
        long left = u == null ? 0 : u - System.currentTimeMillis();
        return left <= 0 ? 0 : (left + 999) / 1000;
    }

    @Override
    public boolean blocksMenus(Player p) {
        return inCombat(p) && plugin.areas().at(p.getLocation()).profile().gencoreMenus();
    }

    @Override
    public void hit(Player attacker, Player victim) {
        plugin.listener().pvpHit(attacker, victim);
    }

    @Override
    public long newbieLeft(java.util.UUID player) {
        return plugin.newbie().msLeft(player);
    }

    @Override
    public boolean newbieRaid(Player p) {
        if (plugin.pvpToggle().isOff(p)) {
            plugin.pvpToggle().notifyThrottled(p, "pvp-raid-blocked");
            return true;
        }
        return plugin.newbie().warnRaid(p);
    }

    @Override
    public boolean pvpAllowed(Player attacker, Player victim) {
        if (Duels.pair(attacker, victim)) return true;
        return plugin.listener().rulesBlock(attacker, victim) == null
                && !plugin.newbie().protectedNow(attacker) && !plugin.newbie().protectedNow(victim)
                && !plugin.pvpToggle().isOff(attacker) && !plugin.pvpToggle().isOff(victim);
    }

    @Override
    public boolean pvpOff(Player p) {
        return plugin.pvpToggle().isOff(p);
    }

    // ------------------------------------------------------------------ tagging

    public UUID enemyOf(Player p) {
        return inCombat(p) ? enemy.get(p.getUniqueId()) : null;
    }

    public String enemyName(Player p) {
        UUID e = enemyOf(p);
        if (e == null) return "";
        String n = Bukkit.getOfflinePlayer(e).getName();
        return n == null ? "" : n;
    }

    /** Tags for the profile's time of where the player stands; {@code by} may be null (tag-on-enter, admin). */
    public void tag(Player p, Player by) {
        tag(p, by, plugin.areas().at(p.getLocation()).profile().tagSeconds());
    }

    public void tag(Player p, Player by, int seconds) {
        if (p.getGameMode() == GameMode.CREATIVE || p.getGameMode() == GameMode.SPECTATOR) return;
        // owner 29/11/2026: dead = out of combat (hits landing in the same tick, pets, damage over time)
        if (p.isDead() || p.getHealth() <= 0) return;
        Areas.Area area = plugin.areas().at(p.getLocation());
        if (area.has(Areas.Flag.NO_TAG) && by != null) return;
        boolean was = inCombat(p);
        long end = System.currentTimeMillis() + seconds * 1000L;
        Long cur = until.get(p.getUniqueId());
        if (cur == null || cur < end) until.put(p.getUniqueId(), end);
        if (by != null) enemy.put(p.getUniqueId(), by.getUniqueId());
        if (!was) {
            plugin.send(p, "tagged", "seconds", seconds, "enemy", by == null ? "" : by.getName());
            sound(p, "display.sound-tag");
            Profile pr = area.profile();
            if (pr.noElytra() && p.isGliding()) p.setGliding(false);
            if (pr.noFlight() && p.isFlying() && !p.hasPermission("gencombat.bypass")) {
                p.setFlying(false);
                p.setAllowFlight(false);
                plugin.send(p, "no-flight");
            }
            if (pr.removeInvisibility()) p.removePotionEffect(PotionEffectType.INVISIBILITY);
            // owner 01/12/2026: a menu / chest already open when the fight starts closes (no shop, sell, vault mid-fight)
            if (pr.noMenus() && !p.hasPermission("gencombat.bypass")) {
                var t = p.getOpenInventory().getTopInventory().getType();
                if (t != org.bukkit.event.inventory.InventoryType.CRAFTING && t != org.bukkit.event.inventory.InventoryType.CREATIVE
                        && t != org.bukkit.event.inventory.InventoryType.PLAYER) {
                    org.bukkit.Bukkit.getScheduler().runTask(plugin, () -> {
                        if (p.isOnline() && inCombat(p)) p.closeInventory();
                    });
                }
            }
            if (plugin.getConfig().getBoolean("display.glowing", false)) p.setGlowing(true);
        }
    }

    public void untag(Player p, boolean message) {
        boolean was = until.remove(p.getUniqueId()) != null;
        enemy.remove(p.getUniqueId());
        hideBar(p);
        if (plugin.getConfig().getBoolean("display.glowing", false)) p.setGlowing(false);
        plugin.safeZones().clear(p);
        if (was && message) {
            plugin.send(p, "untagged");
            sound(p, "display.sound-untag");
        }
    }

    private void sound(Player p, String path) {
        String s = plugin.getConfig().getString(path, "");
        if (s == null || s.isBlank()) return;
        NamespacedKey key = NamespacedKey.fromString(s.toLowerCase(Locale.ROOT));
        Sound sound = key == null ? null : Registry.SOUNDS.get(key);
        if (sound != null) p.playSound(p.getLocation(), sound, 1f, 1f);
    }

    /** Every 2 ticks: the countdown on the actionbar / bossbar (tenths of a second near the end). */
    public void display() {
        long now = System.currentTimeMillis();
        boolean action = plugin.getConfig().getBoolean("display.combat-actionbar", false);
        boolean boss = plugin.getConfig().getBoolean("display.bossbar", true);
        if (!action && !boss) return;
        for (Map.Entry<UUID, Long> e : until.entrySet()) {
            long ms = e.getValue() - now;
            if (ms <= 0) continue;
            Player p = Bukkit.getPlayer(e.getKey());
            if (p == null) continue;
            String time = time(ms);
            long left = (ms + 999) / 1000;
            String en = enemyName(p);
            if (action) {
                String m = plugin.message(en.isEmpty() ? "actionbar-no-enemy" : "actionbar",
                        "time", time, "seconds", left, "enemy", en);
                if (!m.isEmpty()) p.sendActionBar(Text.color(m));
            }
            if (boss) {
                int total = plugin.areas().at(p.getLocation()).profile().tagSeconds();
                showBar(p, plugin.message("bossbar", "time", time, "seconds", left, "enemy", en),
                        Math.max(0f, Math.min(1f, ms / (1000f * Math.max(1, total)))));
            }
        }
    }

    /** "6s", "5s" then "4.5s", "4.2s" ... "0.1s" below display.decimal-below seconds. */
    private String time(long ms) {
        double below = plugin.getConfig().getDouble("display.decimal-below", 5);
        if (ms >= below * 1000) return ((ms + 999) / 1000) + "s";
        long tenths = Math.max(1, (ms + 99) / 100);
        return (tenths / 10) + "." + (tenths % 10) + "s";
    }

    /** Every second: end of combat. */
    public void tick() {
        long now = System.currentTimeMillis();
        for (Iterator<Map.Entry<UUID, Long>> it = until.entrySet().iterator(); it.hasNext(); ) {
            Map.Entry<UUID, Long> e = it.next();
            Player p = Bukkit.getPlayer(e.getKey());
            if (p == null) {
                it.remove();
                enemy.remove(e.getKey());
                continue;
            }
            if (e.getValue() <= now) {
                it.remove();
                untag(p, true);
                continue;
            }
        }
    }

    private void showBar(Player p, String text, float progress) {
        BossBar bar = bars.get(p.getUniqueId());
        BossBar.Color color;
        try {
            color = BossBar.Color.valueOf(plugin.getConfig().getString("display.bossbar-color", "RED").toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException ex) {
            color = BossBar.Color.RED;
        }
        if (bar == null) {
            bar = BossBar.bossBar(Text.color(text), progress, color, BossBar.Overlay.PROGRESS);
            bars.put(p.getUniqueId(), bar);
            p.showBossBar(bar);
        } else {
            bar.name(Text.color(text));
            bar.progress(progress);
        }
    }

    private void hideBar(Player p) {
        BossBar bar = bars.remove(p.getUniqueId());
        if (bar != null) p.hideBossBar(bar);
    }

    public void forget(UUID id) {
        until.remove(id);
        enemy.remove(id);
        bars.remove(id);
    }

    public Map<UUID, Long> tagged() {
        return until;
    }

    /** GenCore provider registration. */
    public void register() {
        GenMenuApi.setCombatProvider(this);
    }

    public void unregister() {
        try {
            GenMenuApi.setCombatProvider(null);
        } catch (RuntimeException ignored) {
        }
    }
}
