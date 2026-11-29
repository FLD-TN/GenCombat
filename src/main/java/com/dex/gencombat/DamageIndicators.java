package com.dex.gencombat;

import com.dex.gencore.util.Text;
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
import org.bukkit.scheduler.BukkitRunnable;
import org.bukkit.util.Vector;

import java.util.Locale;
import java.util.concurrent.ThreadLocalRandom;

/**
 * Damage numbers (owner 22/11/2026), drawn the way MythicLib 1.7 game-indicators draw them (the owner's reference):
 * "{icon} &f{value}" with &c🗡 (crit &c&l🗡), spawned at a random point around the target (bounding box radius,
 * 75% of its height), then thrown away from the attacker (±45°) with an upward speed and gravity, moved every
 * tick-period ticks (smoothed by the TextDisplay teleport duration) and removed after lifespan steps.
 * The value is the final damage (after armor, enchants, outpost and set bonuses). config.yml {@code damage-indicator}.
 */
public final class DamageIndicators implements Listener {

    /** MythicLib's time step per update. */
    private static final double DT = 0.15;

    private final GenCombatPlugin plugin;
    /** The number each attacker sees now (one-at-a-time). */
    private final java.util.Map<java.util.UUID, TextDisplay> last = new java.util.HashMap<>();

    public DamageIndicators(GenCombatPlugin plugin) {
        this.plugin = plugin;
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onHit(EntityDamageByEntityEvent event) {
        var c = plugin.getConfig();
        String p = "damage-indicator.";
        if (!c.getBoolean(p + "enabled", true)) return;
        if (!(event.getEntity() instanceof LivingEntity victim) || victim instanceof ArmorStand) return;
        Player attacker = event.getDamager() instanceof Player pl ? pl
                : event.getDamager() instanceof Projectile pr && pr.getShooter() instanceof Player p2 ? p2 : null;
        if (attacker == null || attacker.equals(victim)) return;
        if (!(victim instanceof Player) && !c.getBoolean(p + "mobs", true)) return;
        double dmg = event.getFinalDamage();
        if (dmg <= 0) return;
        boolean crit = event.isCritical();
        String icon = crit ? c.getString(p + "icon-critical", "&c&l🗡") : c.getString(p + "icon", "&c🗡");
        String text = c.getString(p + "text", "{icon} &f{value}").replace("{icon}", icon).replace("{value}", number(dmg));

        ThreadLocalRandom r = ThreadLocalRandom.current();
        // spawn point: random angle around the target
        double a = r.nextDouble() * 2 * Math.PI;
        var box = victim.getBoundingBox();
        double radius = (box.getWidthX() + box.getWidthZ()) / 2
                + c.getDouble(p + "r-offset", 0.5) * c.getDouble(p + "entity-width-percent", 0.75);
        double y = c.getDouble(p + "y-offset", 0.1) + victim.getHeight() * c.getDouble(p + "entity-height-percent", 0.75);
        // MythicLib's text line sits 0.25 under the hologram point
        Location at = victim.getLocation().add(Math.cos(a) * radius, y - 0.25, Math.sin(a) * radius);

        // owner 29/11/2026: everyone sees the numbers except the one being hit (OTHERS); ATTACKER-ONLY = only the
        // attacker, ALL = everyone
        String mode = c.getString(p + "show-to", "OTHERS").toUpperCase(Locale.ROOT);
        boolean everyone = !mode.equals("ATTACKER-ONLY");
        int period = Math.max(1, c.getInt(p + "tick-period", 3));
        TextDisplay d = victim.getWorld().spawn(at, TextDisplay.class, e -> {
            e.setPersistent(false);
            e.setBillboard(Display.Billboard.CENTER);
            e.text(Text.color(text));
            e.setTeleportDuration(Math.min(59, period));
            if (!everyone) e.setVisibleByDefault(false);
        });
        if (!everyone) attacker.showEntity(plugin, d);
        else if (!mode.equals("ALL") && victim instanceof Player hit) hit.hideEntity(plugin, d);
        // one number at a time per attacker: the new hit takes the old number away
        if (c.getBoolean(p + "one-at-a-time", true)) {
            TextDisplay old = last.put(attacker.getUniqueId(), d);
            if (old != null && old.isValid()) old.remove();
        }

        int lifespan = Math.max(1, c.getInt(p + "lifespan", 20));
        if (!c.getBoolean(p + "move", true)) {
            plugin.getServer().getScheduler().runTaskLater(plugin, d::remove, lifespan);
            return;
        }
        Vector dir = direction(victim, attacker, r).multiply(2 * c.getDouble(p + "radial-velocity", 1));
        double acc = -10 * c.getDouble(p + "gravity", 1);
        double v0 = 6 * c.getDouble(p + "initial-upward-velocity", 1);
        new BukkitRunnable() {
            final Location loc = at.clone();
            double v = v0;
            int i;

            @Override
            public void run() {
                if (i++ >= lifespan || !d.isValid()) {
                    d.remove();
                    cancel();
                    return;
                }
                v += acc * DT;
                loc.add(dir.getX() * DT, v * DT, dir.getZ() * DT);
                d.teleport(loc);
            }
        }.runTaskTimer(plugin, period, period);
    }

    /** Away from the attacker, turned by up to 45° either way (random when they stand on the same spot). */
    private static Vector direction(LivingEntity victim, Player attacker, ThreadLocalRandom r) {
        Vector v = victim.getLocation().toVector().subtract(attacker.getLocation().toVector()).setY(0);
        double a = v.lengthSquared() > 0
                ? Math.atan2(v.getZ(), v.getX()) + Math.PI / 2 * (r.nextDouble() - 0.5)
                : r.nextDouble() * 2 * Math.PI;
        return new Vector(Math.cos(a), 0, Math.sin(a));
    }

    /** MythicLib decimal-format 0.#, written with a comma: 7,9 / 12 / 4,5. */
    static String number(double v) {
        String s = String.format(Locale.ROOT, "%.1f", v);
        if (s.endsWith(".0")) s = s.substring(0, s.length() - 2);
        return s.replace('.', ',');
    }
}
