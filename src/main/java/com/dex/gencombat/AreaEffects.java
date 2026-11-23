package com.dex.gencombat;

import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;

import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * profiles.yml {@code always.effects} (owner 23/11/2026, e.g. night vision in a WorldGuard region): players standing
 * where the profile applies keep the effects (no end, no particles); leaving takes back only the effects given here,
 * a potion the player drank himself stays.
 */
final class AreaEffects implements Listener {

    private final GenCombatPlugin plugin;
    /** player -> effects this class gave and still keeps on him */
    private final Map<UUID, Map<PotionEffectType, Integer>> given = new HashMap<>();

    AreaEffects(GenCombatPlugin plugin) {
        this.plugin = plugin;
    }

    void tick() {
        for (Player p : Bukkit.getOnlinePlayers()) {
            List<PotionEffect> want = plugin.areas().at(p.getLocation()).profile().always().effects();
            Map<PotionEffectType, Integer> mine = given.computeIfAbsent(p.getUniqueId(), k -> new HashMap<>());
            Set<PotionEffectType> keep = new HashSet<>();
            for (PotionEffect e : want) {
                keep.add(e.getType());
                PotionEffect cur = p.getPotionEffect(e.getType());
                // a stronger or longer potion of his own wins
                if (cur != null && !cur.isInfinite() && cur.getAmplifier() >= e.getAmplifier()) continue;
                if (cur != null && cur.isInfinite() && cur.getAmplifier() == e.getAmplifier()) {
                    mine.putIfAbsent(e.getType(), e.getAmplifier());
                    continue;
                }
                p.addPotionEffect(e);
                mine.put(e.getType(), e.getAmplifier());
            }
            mine.entrySet().removeIf(en -> {
                if (keep.contains(en.getKey())) return false;
                take(p, en.getKey(), en.getValue());
                return true;
            });
            if (mine.isEmpty()) given.remove(p.getUniqueId());
        }
    }

    private static void take(Player p, PotionEffectType type, int amplifier) {
        PotionEffect cur = p.getPotionEffect(type);
        if (cur != null && cur.isInfinite() && cur.getAmplifier() == amplifier) p.removePotionEffect(type);
    }

    /** Effects of the area do not follow the player out of the server. */
    @EventHandler
    public void onQuit(PlayerQuitEvent event) {
        Map<PotionEffectType, Integer> mine = given.remove(event.getPlayer().getUniqueId());
        if (mine != null) mine.forEach((t, a) -> take(event.getPlayer(), t, a));
    }

    void shutdown() {
        for (Player p : Bukkit.getOnlinePlayers()) {
            Map<PotionEffectType, Integer> mine = given.remove(p.getUniqueId());
            if (mine != null) mine.forEach((t, a) -> take(p, t, a));
        }
    }
}
