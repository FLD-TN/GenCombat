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

    /**
     * Why two players may not fight here and now (message key), null = they may: a no-pvp area where either stands
     * (spawn), a profile with {@code always.pvp: false}, the season's peace in the base world (GenCore).
     */
    public String rulesBlock(Player attacker, Player victim) {
        Areas.Area va = plugin.areas().at(victim.getLocation());
        Areas.Area aa = plugin.areas().at(attacker.getLocation());
        if (va.has(Areas.Flag.NO_PVP) || aa.has(Areas.Flag.NO_PVP)) return "pvp-zone";
        if (!va.profile().always().pvp() || !aa.profile().always().pvp()) return "pvp-zone";
        // owner 01/12/2026: both inside a running KOTH (flag ignore-peace): the peace phase does not stop the fight
        boolean ignorePeace = va.has(Areas.Flag.IGNORE_PEACE) && aa.has(Areas.Flag.IGNORE_PEACE);
        if (plugin.getConfig().getBoolean("season-pvp", true) && !ignorePeace
                && !GenMenuApi.seasonAllowsPvp(victim.getWorld().getName())) return "pvp-peace";
        return null;
    }

    /** PvP rules and new player protection (runs before the other plugins see the hit). */
    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    public void onPvpRules(EntityDamageByEntityEvent event) {
        if (!(event.getEntity() instanceof Player victim)) return;
        Player attacker = behind(event.getDamager());
        if (attacker == null || attacker.equals(victim)) return;
        // owner 06/12/2026: a GenDuel match - both agreed to fight
        if (Duels.pair(attacker, victim)) return;
        String why = rulesBlock(attacker, victim);
        if (why != null) {
            event.setCancelled(true);
            plugin.actionbar(attacker, why, "time", GenMenuApi.nextPhaseIn());
            return;
        }
        if (plugin.newbie().protectedNow(attacker)) {
            // owner 01/12/2026: never lost by hitting (misclicks): the hit is blocked, /newbie off to fight
            event.setCancelled(true);
            plugin.newbie().blockedAttack(attacker);
            return;
        }
        if (plugin.newbie().protectedNow(victim)) {
            event.setCancelled(true);
            plugin.send(attacker, "newbie-target", "time", Newbie.time(plugin.newbie().msLeft(victim)));
            return;
        }
        if (plugin.pvpToggle().isOff(attacker)) {
            event.setCancelled(true);
            plugin.pvpToggle().notifyThrottled(attacker, "pvp-attack-blocked");
            return;
        }
        if (plugin.pvpToggle().isOff(victim)) {
            event.setCancelled(true);
            plugin.pvpToggle().notifyThrottled(attacker, "pvp-target-off");
        }
    }

    /**
     * Harmful splash potions (poison, slowness, weakness...) put no damage event on the victim: a player who may not be
     * hit (spawn, /pvp off, new player protection, peace) gets none of their effects either.
     */
    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    public void onSplash(org.bukkit.event.entity.PotionSplashEvent event) {
        if (!harmful(event.getPotion().getEffects())) return;
        Player thrower = behind(event.getPotion());
        if (thrower == null) return;
        for (org.bukkit.entity.LivingEntity e : event.getAffectedEntities()) {
            if (e instanceof Player victim && !victim.equals(thrower) && !cm().pvpAllowed(thrower, victim)) {
                event.setIntensity(victim, 0);
            }
        }
    }

    /** Same for lingering potion clouds. */
    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    public void onCloud(org.bukkit.event.entity.AreaEffectCloudApplyEvent event) {
        org.bukkit.entity.AreaEffectCloud cloud = event.getEntity();
        java.util.List<org.bukkit.potion.PotionEffect> effects = new java.util.ArrayList<>(cloud.getCustomEffects());
        if (cloud.getBasePotionType() != null) effects.addAll(cloud.getBasePotionType().getPotionEffects());
        if (!harmful(effects)) return;
        if (!(cloud.getSource() instanceof Player thrower)) return;
        event.getAffectedEntities().removeIf(e -> e instanceof Player victim && !victim.equals(thrower)
                && !cm().pvpAllowed(thrower, victim));
    }

    private static boolean harmful(java.util.Collection<org.bukkit.potion.PotionEffect> effects) {
        for (org.bukkit.potion.PotionEffect e : effects) {
            if (e.getType().getCategory() == org.bukkit.potion.PotionEffectTypeCategory.HARMFUL) return true;
        }
        return false;
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onDeath(PlayerDeathEvent event) {
        cm().untag(event.getEntity(), false);
    }

    /** Back alive: never still in combat from before the death. */
    @EventHandler(priority = EventPriority.MONITOR)
    public void onRespawn(org.bukkit.event.player.PlayerRespawnEvent event) {
        cm().untag(event.getPlayer(), false);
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
        if (profile(p).blockAllCommands() || profile(p).blocksCommand(cmd)) {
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

    /** player -> when they last stopped gliding (elytra cooldown) */
    private final Map<UUID, Long> glideEnd = new HashMap<>();

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onGlide(EntityToggleGlideEvent event) {
        if (!(event.getEntity() instanceof Player p)) return;
        if (!event.isGliding()) {
            glideEnd.put(p.getUniqueId(), System.currentTimeMillis());
            return;
        }
        Profile pr = profile(p);
        boolean in = cm().inCombat(p);
        if (in && pr.noElytra()) {
            event.setCancelled(true);
            plugin.actionbar(p, "no-elytra", "seconds", cm().secondsLeft(p));
            return;
        }
        int cd = Math.max(pr.always().elytraCooldown(), in ? pr.combatElytraCooldown() : 0);
        Long end = glideEnd.get(p.getUniqueId());
        if (cd > 0 && end != null) {
            long left = end + cd * 1000L - System.currentTimeMillis();
            if (left > 0) {
                event.setCancelled(true);
                plugin.sendCooldown(p, "elytra-cooldown", "seconds", (left + 999) / 1000);
            }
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
        if (!(event.getPlayer() instanceof Player p) || !cm().inCombat(p) || bypass(p)) return;
        InventoryType t = event.getInventory().getType();
        if (t == InventoryType.PLAYER || t == InventoryType.CRAFTING || t == InventoryType.CREATIVE) return;
        // owner 01/12/2026: no menu at all in combat (main menu, shops, item menus, chests...)
        if (profile(p).noMenus()) {
            event.setCancelled(true);
            plugin.send(p, "blocked-menu", "seconds", cm().secondsLeft(p));
            return;
        }
        if (!profile(p).noContainers()) return;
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
        Material type = item.getType();
        // eaten / drunk items are handled when consumed (a cooldown now would stop the eating)
        if (type.isEdible() || type == Material.POTION || type == Material.MILK_BUCKET) {
            if (blocked(p, type)) event.setCancelled(true);
            return;
        }
        if (type == Material.SPLASH_POTION || type == Material.LINGERING_POTION) {
            potion(p, event);
            return;
        }
        if (cm().inCombat(p) && type == Material.END_CRYSTAL && event.getClickedBlock() != null) {
            // the crystal about to be placed: whoever places it is behind its explosion
            Bukkit.getScheduler().runTask(plugin, () -> {
                for (Entity e : p.getNearbyEntities(6, 6, 6)) {
                    if (e instanceof EnderCrystal c) crystals.putIfAbsent(c.getUniqueId(), p.getUniqueId());
                }
            });
        }
        cooldown(p, type, event);
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onConsume(PlayerItemConsumeEvent event) {
        Player p = event.getPlayer();
        Material m = event.getItem().getType();
        if (m == Material.POTION) potion(p, event);
        else cooldown(p, m, event);
    }

    /** Blocked by always.blocked-items, or combat blocked-items while in combat (message sent). */
    private boolean blocked(Player p, Material m) {
        Profile pr = profile(p);
        boolean in = cm().inCombat(p);
        if (pr.always().blockedItems().contains(m) || in && pr.blockedItems().contains(m)) {
            plugin.send(p, "blocked", "seconds", cm().secondsLeft(p));
            return true;
        }
        return false;
    }

    /** Seconds of an item's cooldown here: always, and the combat one while in combat (the longer wins). */
    private int seconds(Player p, Material m) {
        Profile pr = profile(p);
        int s = pr.always().itemCooldowns().getOrDefault(m, 0);
        if (cm().inCombat(p)) s = Math.max(s, pr.itemCooldowns().getOrDefault(m, 0));
        return s;
    }

    private static final Material[] POTIONS = {Material.POTION, Material.SPLASH_POTION, Material.LINGERING_POTION};

    /** Every kind of potion shares one cooldown (always.potion-cooldown, combat potion-cooldown). */
    private void potion(Player p, org.bukkit.event.Cancellable event) {
        if (blocked(p, Material.POTION)) {
            event.setCancelled(true);
            return;
        }
        Profile pr = profile(p);
        int s = Math.max(pr.always().potionCooldown(), cm().inCombat(p) ? pr.combatPotionCooldown() : 0);
        if (s <= 0) return;
        for (Material m : POTIONS) {
            if (p.hasCooldown(m)) {
                event.setCancelled(true);
                plugin.sendCooldown(p, "item-cooldown", "seconds", (p.getCooldown(m) + 19) / 20);
                return;
            }
        }
        int ticks = s * 20;
        Bukkit.getScheduler().runTask(plugin, () -> {
            for (Material m : POTIONS) p.setCooldown(m, Math.max(p.getCooldown(m), ticks));
        });
    }

    private void cooldown(Player p, Material m, org.bukkit.event.Cancellable event) {
        if (blocked(p, m)) {
            event.setCancelled(true);
            return;
        }
        int seconds = seconds(p, m);
        if (seconds <= 0) return;
        if (p.hasCooldown(m)) {
            event.setCancelled(true);
            plugin.sendCooldown(p, "item-cooldown", "seconds", (p.getCooldown(m) + 19) / 20);
            return;
        }
        // after the vanilla use (pearl sets its own 1 second cooldown first)
        int ticks = seconds * 20;
        Bukkit.getScheduler().runTask(plugin, () -> p.setCooldown(m, Math.max(p.getCooldown(m), ticks)));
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

    /** Every minute: crystals that exploded, glide times of players who left. */
    public void cleanup() {
        crystals.keySet().removeIf(id -> Bukkit.getEntity(id) == null);
        glideEnd.keySet().removeIf(id -> Bukkit.getPlayer(id) == null);
    }
}
