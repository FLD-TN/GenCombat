package com.dex.gencombat;

import com.dex.gencore.api.GenMenuApi;
import com.dex.gencore.util.Attackers;
import org.bukkit.Bukkit;
import org.bukkit.GameMode;
import org.bukkit.Material;
import org.bukkit.entity.EnderCrystal;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityMountEvent;
import org.bukkit.event.entity.EntityToggleGlideEvent;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.inventory.InventoryOpenEvent;
import org.bukkit.event.inventory.InventoryType;
import org.bukkit.event.player.PlayerCommandPreprocessEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerItemConsumeEvent;
import org.bukkit.event.player.PlayerMoveEvent;
import org.bukkit.event.player.PlayerRiptideEvent;
import org.bukkit.event.player.PlayerTeleportEvent;
import org.bukkit.event.player.PlayerToggleFlightEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;

import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

/** Going into combat, and what a profile blocks while in combat. */
public final class CombatListener implements Listener {

    private final GenCombatPlugin plugin;
    /** player who placed / last hit an end crystal */
    private final Map<UUID, UUID> crystals = new HashMap<>();

    public CombatListener(GenCombatPlugin plugin) {
        this.plugin = plugin;
    }

    private CombatManager cm() {
        return plugin.combat();
    }

    private boolean bypass(Player p) {
        return p.hasPermission("gencombat.bypass");
    }

    private Profile profile(Player p) {
        return plugin.areas().at(p.getLocation()).profile();
    }

    // ------------------------------------------------------------------ tagging

    /** A player hit another one (damage event or pet ability): both go into combat (not allies / self). */
    public void pvpHit(Player attacker, Player victim) {
        if (attacker == null || victim == null || attacker.equals(victim)) return;
        UUID a = GenMenuApi.clanOf(attacker.getUniqueId());
        UUID v = GenMenuApi.clanOf(victim.getUniqueId());
        if (GenMenuApi.friendly(a, v)) return;
        cm().tag(attacker, victim);
        cm().tag(victim, attacker);
    }

    private Player behind(Entity damager) {
        Player p = Attackers.of(damager);
        if (p != null) return p;
        if (damager instanceof EnderCrystal c) {
            UUID u = crystals.get(c.getUniqueId());
            return u == null ? null : Bukkit.getPlayer(u);
        }
        return null;
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onDamage(EntityDamageByEntityEvent event) {
        // remember who hit an end crystal (its explosion tags them)
        if (event.getEntity() instanceof EnderCrystal c) {
            Player by = Attackers.of(event.getDamager());
            if (by != null) crystals.put(c.getUniqueId(), by.getUniqueId());
            return;
        }
        if (!(event.getEntity() instanceof Player victim)) return;
        Player attacker = behind(event.getDamager());
        if (attacker != null) {
            pvpHit(attacker, victim);
        } else if (plugin.getConfig().getBoolean("mob-tag", false) && !(event.getDamager() instanceof Player)) {
            cm().tag(victim, null);
        }
    }

    /** New player protection: they can't hit or be hit (runs before the other plugins see the hit). */
    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    public void onProtected(EntityDamageByEntityEvent event) {
        if (!(event.getEntity() instanceof Player victim)) return;
        Player attacker = behind(event.getDamager());
        if (attacker == null || attacker.equals(victim)) return;
        if (plugin.newbie().protectedNow(attacker)) {
            if (plugin.getConfig().getBoolean("newbie.lose-on-attack", true)) {
                plugin.newbie().end(attacker, "newbie-lost-attack");
            } else {
                event.setCancelled(true);
                return;
            }
        }
        if (plugin.newbie().protectedNow(victim)) {
            event.setCancelled(true);
            plugin.send(attacker, "newbie-target");
        }
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onDeath(PlayerDeathEvent event) {
        cm().untag(event.getEntity(), false);
    }

    // ------------------------------------------------------------------ restrictions

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onCommand(PlayerCommandPreprocessEvent event) {
        Player p = event.getPlayer();
        if (!cm().inCombat(p) || bypass(p)) return;
        String cmd = event.getMessage().substring(1).split(" ")[0].toLowerCase(Locale.ROOT);
        int colon = cmd.indexOf(':');
        if (colon >= 0) cmd = cmd.substring(colon + 1);
        if (cmd.isEmpty() || cmd.equals("combat") || cmd.equals("ct")) return;
        if (profile(p).blocksCommand(cmd)) {
            event.setCancelled(true);
            plugin.send(p, "blocked-command", "seconds", cm().secondsLeft(p));
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onTeleport(PlayerTeleportEvent event) {
        Player p = event.getPlayer();
        if (!cm().inCombat(p)) return;
        // never into a safe zone while in combat (ender pearl, chorus, commands)
        if (plugin.areas().at(event.getTo()).has(Areas.Flag.SAFE_ZONE)
                && !plugin.areas().at(event.getFrom()).has(Areas.Flag.SAFE_ZONE)
                && event.getCause() != PlayerTeleportEvent.TeleportCause.PLUGIN) {
            event.setCancelled(true);
            plugin.send(p, "safe-zone", "seconds", cm().secondsLeft(p));
            return;
        }
        if (bypass(p) && event.getCause() == PlayerTeleportEvent.TeleportCause.COMMAND) return;
        if (profile(p).teleportBlock().contains(event.getCause())) {
            event.setCancelled(true);
            plugin.send(p, "blocked-teleport", "seconds", cm().secondsLeft(p));
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onGlide(EntityToggleGlideEvent event) {
        if (!event.isGliding() || !(event.getEntity() instanceof Player p)) return;
        if (cm().inCombat(p) && profile(p).noElytra()) {
            event.setCancelled(true);
            plugin.actionbar(p, "no-elytra", "seconds", cm().secondsLeft(p));
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onFly(PlayerToggleFlightEvent event) {
        Player p = event.getPlayer();
        if (event.isFlying() && cm().inCombat(p) && profile(p).noFlight() && !bypass(p)
                && p.getGameMode() != GameMode.CREATIVE && p.getGameMode() != GameMode.SPECTATOR) {
            event.setCancelled(true);
            p.setAllowFlight(false);
            plugin.send(p, "no-flight");
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onRiptide(PlayerRiptideEvent event) {
        Player p = event.getPlayer();
        if (cm().inCombat(p) && profile(p).noRiptide()) {
            // the riptide launch cannot be cancelled: pull the player back on the next tick
            var from = p.getLocation().clone();
            Bukkit.getScheduler().runTask(plugin, () -> p.teleport(from));
            plugin.send(p, "blocked", "seconds", cm().secondsLeft(p));
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onMount(EntityMountEvent event) {
        if (event.getEntity() instanceof Player p && cm().inCombat(p) && profile(p).noMount()) {
            event.setCancelled(true);
            plugin.send(p, "blocked", "seconds", cm().secondsLeft(p));
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onPlace(BlockPlaceEvent event) {
        Player p = event.getPlayer();
        if (cm().inCombat(p) && profile(p).noBlockPlace()) {
            event.setCancelled(true);
            plugin.send(p, "blocked", "seconds", cm().secondsLeft(p));
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onBreak(BlockBreakEvent event) {
        Player p = event.getPlayer();
        if (cm().inCombat(p) && profile(p).noBlockBreak()) {
            event.setCancelled(true);
            plugin.send(p, "blocked", "seconds", cm().secondsLeft(p));
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onOpen(InventoryOpenEvent event) {
        if (!(event.getPlayer() instanceof Player p) || !cm().inCombat(p) || !profile(p).noContainers()) return;
        InventoryType t = event.getInventory().getType();
        if (t == InventoryType.PLAYER || t == InventoryType.CRAFTING || t == InventoryType.CREATIVE) return;
        // menus of plugins (no block behind them) stay usable; GenCore menus follow gencore-menus
        if (event.getInventory().getLocation() == null && t != InventoryType.ENDER_CHEST) return;
        event.setCancelled(true);
        plugin.send(p, "blocked", "seconds", cm().secondsLeft(p));
    }

    /** Blocked items and the combat-only cooldowns (ender pearl...). */
    @EventHandler(priority = EventPriority.HIGH)
    public void onUse(PlayerInteractEvent event) {
        if (event.getHand() != EquipmentSlot.HAND && event.getHand() != EquipmentSlot.OFF_HAND) return;
        Action a = event.getAction();
        if (a != Action.RIGHT_CLICK_AIR && a != Action.RIGHT_CLICK_BLOCK) return;
        ItemStack item = event.getItem();
        if (item == null) return;
        Player p = event.getPlayer();
        if (!cm().inCombat(p)) return;
        if (item.getType() == Material.END_CRYSTAL && event.getClickedBlock() != null) {
            // the crystal about to be placed: whoever places it is behind its explosion
            Bukkit.getScheduler().runTask(plugin, () -> {
                for (Entity e : p.getNearbyEntities(6, 6, 6)) {
                    if (e instanceof EnderCrystal c) crystals.putIfAbsent(c.getUniqueId(), p.getUniqueId());
                }
            });
        }
        cooldown(p, item.getType(), event);
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onConsume(PlayerItemConsumeEvent event) {
        Player p = event.getPlayer();
        if (cm().inCombat(p)) cooldown(p, event.getItem().getType(), event);
    }

    private void cooldown(Player p, Material m, org.bukkit.event.Cancellable event) {
        Profile pr = profile(p);
        if (pr.blockedItems().contains(m)) {
            event.setCancelled(true);
            plugin.send(p, "blocked", "seconds", cm().secondsLeft(p));
            return;
        }
        Integer seconds = pr.itemCooldowns().get(m);
        if (seconds == null || seconds <= 0) return;
        if (p.hasCooldown(m)) {
            event.setCancelled(true);
            plugin.actionbar(p, "item-cooldown", "seconds", (p.getCooldown(m) + 19) / 20);
            return;
        }
        // after the vanilla use (pearl sets its own 1 second cooldown first)
        Bukkit.getScheduler().runTask(plugin, () -> p.setCooldown(m, Math.max(p.getCooldown(m), seconds * 20)));
    }

    /** tag-on-enter (warzone): stepping in = combat. */
    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onMove(PlayerMoveEvent event) {
        if (event.getFrom().getBlockX() == event.getTo().getBlockX()
                && event.getFrom().getBlockZ() == event.getTo().getBlockZ()
                && event.getFrom().getBlockY() == event.getTo().getBlockY()) return;
        Player p = event.getPlayer();
        Areas.Area to = plugin.areas().at(event.getTo());
        if (to.has(Areas.Flag.TAG_ON_ENTER) && !plugin.newbie().protectedNow(p)) cm().tag(p, null);
    }

    public void forgetCrystal(UUID id) {
        crystals.remove(id);
    }
}
