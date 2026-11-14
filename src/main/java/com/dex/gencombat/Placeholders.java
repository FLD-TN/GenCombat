package com.dex.gencombat;

import me.clip.placeholderapi.expansion.PlaceholderExpansion;
import org.bukkit.Bukkit;
import org.bukkit.OfflinePlayer;
import org.bukkit.entity.Player;

import java.util.UUID;

/**
 * %gencombat_in_combat% (true/false), %gencombat_time% (seconds), %gencombat_enemy%, %gencombat_enemy_health%
 * (hearts), %gencombat_logs% (times left in combat), %gencombat_newbie% (time left), %gencombat_newbie_on%.
 * Values are kept in a main-thread snapshot so TAB's async threads never read the live maps.
 */
final class Placeholders extends PlaceholderExpansion {

    private final GenCombatPlugin plugin;
    private final java.util.Map<UUID, String[]> snapshot = new java.util.concurrent.ConcurrentHashMap<>();

    Placeholders(GenCombatPlugin plugin) {
        this.plugin = plugin;
    }

    /** Every second on the main thread. */
    void refresh() {
        snapshot.keySet().removeIf(id -> Bukkit.getPlayer(id) == null);
        for (Player p : Bukkit.getOnlinePlayers()) {
            boolean in = plugin.combat().inCombat(p);
            UUID e = plugin.combat().enemyOf(p);
            Player ep = e == null ? null : Bukkit.getPlayer(e);
            snapshot.put(p.getUniqueId(), new String[]{
                    String.valueOf(in),
                    String.valueOf(plugin.combat().secondsLeft(p)),
                    plugin.combat().enemyName(p),
                    ep == null ? "" : String.format("%.1f", ep.getHealth() / 2.0),
                    String.valueOf(plugin.combatLog().total(p.getUniqueId())),
                    plugin.newbie().protectedNow(p) ? Newbie.time(plugin.newbie().msLeft(p)) : "",
                    String.valueOf(plugin.newbie().protectedNow(p))});
        }
    }

    @Override
    public String getIdentifier() {
        return "gencombat";
    }

    @Override
    public String getAuthor() {
        return "Dex";
    }

    @Override
    public String getVersion() {
        return plugin.getPluginMeta().getVersion();
    }

    @Override
    public boolean persist() {
        return true;
    }

    @Override
    public String onRequest(OfflinePlayer player, String params) {
        if (player == null) return "";
        String[] v = snapshot.get(player.getUniqueId());
        if (v == null) v = new String[]{"false", "0", "", "", "0", "", "false"};
        return switch (params.toLowerCase(java.util.Locale.ROOT)) {
            case "in_combat" -> v[0];
            case "time" -> v[1];
            case "enemy" -> v[2];
            case "enemy_health" -> v[3];
            case "logs" -> v[4];
            case "newbie" -> v[5];
            case "newbie_on" -> v[6];
            default -> null;
        };
    }
}
