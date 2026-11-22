package com.dex.gencombat;

import com.dex.gencore.util.Text;
import org.bukkit.Bukkit;
import org.bukkit.Color;
import org.bukkit.Location;
import org.bukkit.entity.ArmorStand;
import org.bukkit.entity.Display;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.entity.Projectile;
import org.bukkit.entity.TextDisplay;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityDamageByEntityEvent;

import java.util.Locale;
import java.util.concurrent.ThreadLocalRandom;

/**
 * Damage numbers (owner 22/11/2026): every hit a player lands shows the real damage dealt (after armor, enchants,
 * outpost and set bonuses: the final damage) as a small number rising over the target, so players can see what
 * their gear does. config.yml {@code damage-indicator}.
 */
public final class DamageIndicators implements Listener {

    private final GenCombatPlugin plugin;

    public DamageIndicators(GenCombatPlugin plugin) {
        this.plugin = plugin;
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onHit(EntityDamageByEntityEvent event) {
        var c = plugin.getConfig();
        if (!c.getBoolean("damage-indicator.enabled", true)) return;
        if (!(event.getEntity() instanceof LivingEntity victim) || victim instanceof ArmorStand) return;
        Player attacker = event.getDamager() instanceof Player p ? p
                : event.getDamager() instanceof Projectile pr && pr.getShooter() instanceof Player p2 ? p2 : null;
        if (attacker == null || attacker.equals(victim)) return;
        if (!(victim instanceof Player) && !c.getBoolean("damage-indicator.mobs", true)) return;
        double dmg = event.getFinalDamage();
        if (dmg <= 0) return;
        boolean crit = event.isCritical();
        String text = Text.fill(c.getString(crit ? "damage-indicator.format-critical" : "damage-indicator.format",
                crit ? "&6-%damage%" : "&c-%damage%"), "damage", number(dmg));

        ThreadLocalRandom r = ThreadLocalRandom.current();
        double spread = c.getDouble("damage-indicator.spread", 0.5);
        Location at = victim.getLocation().add(r.nextDouble(-spread, spread),
                victim.getHeight() + c.getDouble("damage-indicator.offset-y", 0.3), r.nextDouble(-spread, spread));
        boolean everyone = "ALL".equalsIgnoreCase(c.getString("damage-indicator.visible-to", "ATTACKER"));
        TextDisplay d = victim.getWorld().spawn(at, TextDisplay.class, e -> {
            e.setPersistent(false);
            e.setBillboard(Display.Billboard.CENTER);
            e.setBackgroundColor(Color.fromARGB(0, 0, 0, 0));
            e.setShadowed(true);
            e.setSeeThrough(true);
            e.text(Text.color(text));
            if (!everyone) e.setVisibleByDefault(false);
        });
        if (!everyone) attacker.showEntity(plugin, d);
        int life = Math.max(5, c.getInt("damage-indicator.ticks", 20));
        d.setTeleportDuration(Math.min(59, life));
        Bukkit.getScheduler().runTaskLater(plugin, () -> {
            if (d.isValid()) d.teleport(at.clone().add(0, c.getDouble("damage-indicator.rise", 0.8), 0));
        }, 1L);
        Bukkit.getScheduler().runTaskLater(plugin, d::remove, life);
    }

    /** 7,98 / 12,5 / 4 (comma decimals, at most 2). */
    static String number(double v) {
        String s = String.format(Locale.ROOT, "%.2f", v).replaceAll("0+$", "").replaceAll("\\.$", "");
        return s.replace('.', ',');
    }
}
