package com.dex.gencombat;

import io.papermc.paper.registry.RegistryAccess;
import io.papermc.paper.registry.RegistryKey;
import org.bukkit.Bukkit;
import org.bukkit.NamespacedKey;
import org.bukkit.enchantments.Enchantment;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.player.PlayerAnimationEvent;
import org.bukkit.event.player.PlayerAnimationType;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerVelocityEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.util.Vector;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/**
 * Cooldown of the spear's Lunge dash (owner 03/12/2026: 5 seconds; the jab itself always works, only the dash is
 * taken away while it cools down). profiles.yml {@code always.lunge-cooldown} / {@code combat.lunge-cooldown}.
 * <p>
 * Vanilla 1.21.11 lunge = enchantment effect post_piercing_attack / apply_impulse: it adds the push to the player's
 * motion and marks it to be sent like knockback, so the server sends it in a {@link PlayerVelocityEvent} the same
 * tick as the jab. That event, right after a jab with a Lunge spear and pointing where the player looks, is the dash:
 * cancelled while cooling down (the client never gets the push), otherwise it starts the cooldown.
 */
public final class SpearLunge implements Listener {

    /** Lunge level 1 push (lunge.json magnitude base / per level). */
    private static final double PUSH_PER_LEVEL = 0.458;

    private final GenCombatPlugin plugin;
    /** player -> server tick of their last left click / hit */
    private final Map<UUID, Integer> jab = new HashMap<>();
    /** player -> server tick they were last hurt (that knockback is not a lunge) */
    private final Map<UUID, Integer> hurt = new HashMap<>();
    /** player -> when the next lunge may dash (ms) */
    private final Map<UUID, Long> ready = new HashMap<>();
    private Enchantment lunge;
    private boolean looked;

    public SpearLunge(GenCombatPlugin plugin) {
        this.plugin = plugin;
    }

    private int level(Player p) {
        if (!looked) {
            looked = true;
            lunge = RegistryAccess.registryAccess().getRegistry(RegistryKey.ENCHANTMENT).get(NamespacedKey.minecraft("lunge"));
            if (lunge == null) plugin.getLogger().info("No Lunge enchantment on this server version: lunge-cooldown is off");
        }
        if (lunge == null) return 0;
        ItemStack hand = p.getInventory().getItemInMainHand();
        return hand.isEmpty() ? 0 : hand.getEnchantmentLevel(lunge);
    }

    private void markJab(Player p) {
        if (level(p) > 0) jab.put(p.getUniqueId(), Bukkit.getCurrentTick());
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onSwing(PlayerAnimationEvent event) {
        if (event.getAnimationType() == PlayerAnimationType.ARM_SWING) markJab(event.getPlayer());
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onLeftClick(PlayerInteractEvent event) {
        if (event.getAction() == Action.LEFT_CLICK_AIR || event.getAction() == Action.LEFT_CLICK_BLOCK) markJab(event.getPlayer());
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onHit(EntityDamageByEntityEvent event) {
        if (event.getDamager() instanceof Player p) markJab(p);
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onHurt(EntityDamageEvent event) {
        if (event.getEntity() instanceof Player p) hurt.put(p.getUniqueId(), Bukkit.getCurrentTick());
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onVelocity(PlayerVelocityEvent event) {
        Player p = event.getPlayer();
        UUID id = p.getUniqueId();
        int now = Bukkit.getCurrentTick();
        Integer j = jab.get(id);
        if (j == null || now - j > 1) return;
        Integer h = hurt.get(id);
        if (h != null && now - h <= 1) return;
        int level = level(p);
        if (level <= 0 || p.isInsideVehicle() || p.isGliding() || p.isInWater()) return;
        // the push goes where the player looks, flat (coordinate_scale 1 0 1)
        Vector look = p.getLocation().getDirection().setY(0);
        double flat = look.length();
        if (flat < 0.05) return;
        look.multiply(1 / flat);
        Vector v = event.getVelocity();
        double along = v.getX() * look.getX() + v.getZ() * look.getZ();
        if (along < PUSH_PER_LEVEL * level * flat * 0.5) return;

        Profile pr = plugin.areas().at(p.getLocation()).profile();
        int seconds = Math.max(pr.always().lungeCooldown(), plugin.combat().inCombat(p) ? pr.combatLungeCooldown() : 0);
        if (seconds <= 0) return;
        long t = System.currentTimeMillis();
        Long r = ready.get(id);
        if (r != null && r > t) {
            event.setCancelled(true);
            plugin.actionbar(p, "lunge-cooldown", "seconds", (r - t + 999) / 1000);
            return;
        }
        jab.remove(id);
        ready.put(id, t + seconds * 1000L);
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent event) {
        UUID id = event.getPlayer().getUniqueId();
        jab.remove(id);
        hurt.remove(id);
        // ready stays: quitting does not skip the cooldown (cleared in cleanup once over)
    }

    /** Every minute: finished cooldowns. */
    public void cleanup() {
        long t = System.currentTimeMillis();
        ready.values().removeIf(r -> r <= t);
    }
}
