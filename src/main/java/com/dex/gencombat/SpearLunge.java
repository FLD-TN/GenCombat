package com.dex.gencombat;

import io.papermc.paper.registry.RegistryAccess;
import io.papermc.paper.registry.RegistryKey;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.NamespacedKey;
import org.bukkit.enchantments.Enchantment;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.player.PlayerAnimationEvent;
import org.bukkit.event.player.PlayerAnimationType;
import org.bukkit.event.player.PlayerDropItemEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.util.Vector;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/**
 * Cooldown of the spear's Lunge dash (owner 03/12/2026: 5 seconds; the jab itself always works, only the dash is
 * taken away while it cools down). profiles.yml {@code always.lunge-cooldown} / {@code combat.lunge-cooldown}.
 * <p>
 * Vanilla 1.21.11 lunge is client-predicted on spear jab, so cancelling server-side velocity alone does not stop the
 * client from lunging forward. Instead, we track the jab tick directly: the first jab starts the cooldown, and any
 * jab while cooling down notifies the player in chat and, 1 tick later, snaps them back to their jab position and
 * clears horizontal velocity so they cannot dash forward.
 */
public final class SpearLunge implements Listener {

    private final GenCombatPlugin plugin;
    /** player -> server tick of their last processed jab (deduplicates swing + interact + hit on the same tick) */
    private final Map<UUID, Integer> lastJabTick = new HashMap<>();
    /** player -> server tick of their last item drop (ARM_SWING also fires on drop) */
    private final Map<UUID, Integer> lastDropTick = new HashMap<>();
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

    private void handleJab(Player p) {
        UUID id = p.getUniqueId();
        int now = Bukkit.getCurrentTick();
        Integer drop = lastDropTick.get(id);
        if (drop != null && drop == now) return;
        Integer prev = lastJabTick.get(id);
        if (prev != null && prev == now) return;
        if (level(p) <= 0 || p.isInsideVehicle() || p.isGliding() || p.isInWater()) return;

        Profile pr = plugin.areas().at(p.getLocation()).profile();
        int seconds = Math.max(pr.always().lungeCooldown(), plugin.combat().inCombat(p) ? pr.combatLungeCooldown() : 0);
        if (seconds <= 0) return;

        lastJabTick.put(id, now);
        long t = System.currentTimeMillis();
        Long r = ready.get(id);
        if (r != null && r > t) {
            plugin.sendCooldown(p, "lunge-cooldown", "seconds", (r - t + 999) / 1000);
            Location origin = p.getLocation().clone();
            Bukkit.getScheduler().runTaskLater(plugin, () -> {
                if (!p.isOnline() || p.isDead()) return;
                Location back = origin.clone();
                Location cur = p.getLocation();
                back.setYaw(cur.getYaw());
                back.setPitch(cur.getPitch());
                p.teleport(back);
                Vector v = p.getVelocity();
                p.setVelocity(new Vector(0, Math.min(0, v.getY()), 0));
            }, 1L);
            return;
        }
        ready.put(id, t + seconds * 1000L);
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onDrop(PlayerDropItemEvent event) {
        lastDropTick.put(event.getPlayer().getUniqueId(), Bukkit.getCurrentTick());
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onSwing(PlayerAnimationEvent event) {
        if (event.getAnimationType() == PlayerAnimationType.ARM_SWING) handleJab(event.getPlayer());
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onLeftClick(PlayerInteractEvent event) {
        if (event.getAction() == Action.LEFT_CLICK_AIR || event.getAction() == Action.LEFT_CLICK_BLOCK) handleJab(event.getPlayer());
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onHit(EntityDamageByEntityEvent event) {
        if (event.getDamager() instanceof Player p) handleJab(p);
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent event) {
        UUID id = event.getPlayer().getUniqueId();
        lastJabTick.remove(id);
        lastDropTick.remove(id);
        // ready stays: quitting does not skip the cooldown (cleared in cleanup once over)
    }

    /** Every minute: finished cooldowns. */
    public void cleanup() {
        long t = System.currentTimeMillis();
        ready.values().removeIf(r -> r <= t);
    }
}
