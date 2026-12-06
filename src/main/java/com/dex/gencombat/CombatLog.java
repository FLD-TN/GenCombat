package com.dex.gencombat;

import com.dex.gencore.api.GenMenuApi;
import com.dex.gencore.util.Numbers;
import com.dex.gencore.util.Text;
import io.papermc.paper.datacomponent.item.ResolvableProfile;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Mannequin;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityDeathEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerKickEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.inventory.EntityEquipment;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.PlayerInventory;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;

/**
 * Leaving the game while in combat (quit, lost connection, kick unless the reason is ignored): the profile's
 * punishment ({@code on-logout}), now or when they come back; a stand-in (Mannequin) instead of dying when enabled;
 * harder punishments after several times ({@code combat-log.escalation}). Data in data.yml.
 */
public final class CombatLog implements Listener {

    private final GenCombatPlugin plugin;
    /** players kicked this tick with a reason that is not punished */
    private final Map<UUID, String> kicked = new HashMap<>();
    /** stand-in entity -> owner, owner -> [entity, inventory snapshot] */
    private final Map<UUID, UUID> npcOwner = new HashMap<>();
    private final Map<UUID, UUID> npcOf = new HashMap<>();
    private final Map<UUID, List<ItemStack>> npcItems = new HashMap<>();

    public CombatLog(GenCombatPlugin plugin) {
        this.plugin = plugin;
    }

    private YamlConfiguration data() {
        return plugin.data();
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onKick(PlayerKickEvent event) {
        String reason = net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer.plainText()
                .serialize(event.reason()).toLowerCase(Locale.ROOT);
        kicked.put(event.getPlayer().getUniqueId(), reason);
    }

    private boolean ignoredKick(UUID id) {
        String reason = kicked.remove(id);
        if (reason == null) return false;
        if (!plugin.getConfig().getBoolean("combat-log.punish-on-kick", true)) return true;
        for (String s : plugin.getConfig().getStringList("combat-log.kick-ignore")) {
            if (!s.isBlank() && reason.contains(s.toLowerCase(Locale.ROOT))) return true;
        }
        return false;
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onQuit(PlayerQuitEvent event) {
        Player p = event.getPlayer();
        boolean was = plugin.combat().inCombat(p);
        UUID enemy = plugin.combat().enemyOf(p);
        plugin.safeZones().forget(p.getUniqueId());
        plugin.combat().untag(p, false);
        plugin.combat().forget(p.getUniqueId());
        boolean ignored = ignoredKick(p.getUniqueId());
        // owner 06/12/2026: leaving a GenDuel match = the duel is lost there, things kept: no combat log
        if (Duels.inDuel(p)) return;
        if (!was || ignored || p.isDead() || Bukkit.isStopping()) return;
        try {
            if (GenMenuApi.resetting()) return;
        } catch (RuntimeException ignoredEx) {
            // GenCore gone
        }
        Profile.Logout l = plugin.areas().at(p.getLocation()).profile().logout();
        count(p.getUniqueId());
        if (l.at() == Profile.PunishAt.JOIN) {
            data().set("pending." + p.getUniqueId(), plugin.areas().at(p.getLocation()).profile().id());
            plugin.saveData();
            if (l.broadcast()) broadcast("combat-logged", p);
            return;
        }
        if (l.npc()) {
            standIn(p, l, enemy);
            return;
        }
        punish(p, l, enemy);
        if (l.broadcast()) broadcast("combat-logged", p);
    }

    private void broadcast(String key, Player p, Object... more) {
        Object[] ph = new Object[more.length + 2];
        ph[0] = "player";
        ph[1] = p.getName();
        System.arraycopy(more, 0, ph, 2, more.length);
        String m = plugin.message(key, ph);
        if (!m.isEmpty()) Bukkit.broadcast(Text.color(m));
    }

    /** The punishment of a profile on an online (quitting or joining) player. */
    private void punish(Player p, Profile.Logout l, UUID enemy) {
        Player killer = enemy == null ? null : Bukkit.getPlayer(enemy);
        if (l.moneyPercent() > 0) {
            try {
                var money = GenMenuApi.money();
                double lose = money.balance(p) * l.moneyPercent() / 100.0;
                if (lose > 0 && money.take(p, lose)) {
                    if (killer != null) money.give(killer, lose);
                    plugin.send(p, "money-lost", "amount", Numbers.money(lose));
                }
            } catch (RuntimeException ignored) {
            }
        }
        if (!l.kill() && l.dropPercent() > 0) dropSome(p, l.dropPercent());
        for (String c : l.commands()) {
            String cmd = c.replace("%player%", p.getName()).replace("%enemy%", killer == null ? "" : killer.getName());
            Bukkit.dispatchCommand(Bukkit.getConsoleSender(), cmd);
        }
        if (l.kill() && !p.isDead()) {
            // the last enemy gets the kill (kill stats, bounty)
            if (killer != null) p.setKiller(killer);
            p.setHealth(0);
        }
    }

    private void dropSome(Player p, double percent) {
        PlayerInventory inv = p.getInventory();
        ItemStack[] all = inv.getContents();
        Location at = p.getLocation();
        for (int i = 0; i < all.length; i++) {
            if (all[i] == null || all[i].getType().isAir()) continue;
            if (ThreadLocalRandom.current().nextDouble(100) >= percent) continue;
            at.getWorld().dropItemNaturally(at, all[i]);
            inv.setItem(i, null);
        }
    }

    // ------------------------------------------------------------------ escalation

    private void count(UUID id) {
        List<Long> times = new ArrayList<>(data().getLongList("logs." + id));
        long now = System.currentTimeMillis();
        times.add(now);
        times.removeIf(t -> now - t > 7L * 24 * 3600_000L);
        data().set("logs." + id, times);
        data().set("log-total." + id, data().getInt("log-total." + id, 0) + 1);
        plugin.saveData();
        String name = Bukkit.getOfflinePlayer(id).getName();
        for (Map<?, ?> step : plugin.getConfig().getMapList("combat-log.escalation")) {
            int count = toInt(step.get("count"), 0);
            double hours = toDouble(step.get("hours"), 24);
            long within = times.stream().filter(t -> now - t <= hours * 3600_000L).count();
            if (count <= 0 || within != count) continue;
            Object cmds = step.get("commands");
            if (cmds instanceof List<?> list) {
                for (Object c : list) {
                    String cmd = String.valueOf(c).replace("%player%", name == null ? id.toString() : name);
                    Bukkit.getScheduler().runTask(plugin, () -> Bukkit.dispatchCommand(Bukkit.getConsoleSender(), cmd));
                }
            }
        }
    }

    public int total(UUID id) {
        return data().getInt("log-total." + id, 0);
    }

    private static int toInt(Object o, int f) {
        try {
            return o == null ? f : Integer.parseInt(String.valueOf(o));
        } catch (NumberFormatException ex) {
            return f;
        }
    }

    private static double toDouble(Object o, double f) {
        try {
            return o == null ? f : Double.parseDouble(String.valueOf(o));
        } catch (NumberFormatException ex) {
            return f;
        }
    }

    // ------------------------------------------------------------------ joining back

    @EventHandler(priority = EventPriority.MONITOR)
    public void onJoin(PlayerJoinEvent event) {
        Player p = event.getPlayer();
        UUID id = p.getUniqueId();
        // stand-in still there: back in its place, still in combat
        UUID npc = npcOf.remove(id);
        if (npc != null) {
            npcOwner.remove(npc);
            npcItems.remove(id);
            var e = Bukkit.getEntity(npc);
            if (e != null) {
                Location at = e.getLocation();
                e.remove();
                Bukkit.getScheduler().runTask(plugin, () -> {
                    p.teleport(at);
                    plugin.combat().tag(p, null);
                });
            }
            return;
        }
        if (data().getBoolean("npc-killed." + id, false)) {
            data().set("npc-killed." + id, null);
            plugin.saveData();
            Bukkit.getScheduler().runTask(plugin, () -> {
                // the stand-in already dropped everything
                p.getInventory().clear();
                p.setHealth(0);
                plugin.send(p, "npc-killed");
            });
            return;
        }
        String pending = data().getString("pending." + id);
        if (pending != null) {
            data().set("pending." + id, null);
            plugin.saveData();
            Profile.Logout l = plugin.profile(pending).logout();
            Bukkit.getScheduler().runTaskLater(plugin, () -> {
                if (!p.isOnline()) return;
                punish(p, l, null);
                plugin.send(p, "punished-join");
            }, 20L);
        }
    }

    // ------------------------------------------------------------------ stand-in

    private void standIn(Player p, Profile.Logout l, UUID enemy) {
        Location at = p.getLocation();
        Mannequin m;
        try {
            m = at.getWorld().spawn(at, Mannequin.class, man -> {
                man.setProfile(ResolvableProfile.resolvableProfile(p.getPlayerProfile()));
                man.customName(p.name());
                man.setCustomNameVisible(true);
                man.setPersistent(false);
                man.setRemoveWhenFarAway(false);
                EntityEquipment eq = man.getEquipment();
                PlayerInventory inv = p.getInventory();
                eq.setHelmet(inv.getHelmet());
                eq.setChestplate(inv.getChestplate());
                eq.setLeggings(inv.getLeggings());
                eq.setBoots(inv.getBoots());
                eq.setItemInMainHand(inv.getItemInMainHand());
                eq.setItemInOffHand(inv.getItemInOffHand());
            });
        } catch (Throwable t) {
            plugin.getLogger().warning("Stand-in failed, punishing instead: " + t.getMessage());
            punish(p, l, enemy);
            return;
        }
        List<ItemStack> items = new ArrayList<>();
        for (ItemStack it : p.getInventory().getContents()) if (it != null && !it.getType().isAir()) items.add(it.clone());
        npcOwner.put(m.getUniqueId(), p.getUniqueId());
        npcOf.put(p.getUniqueId(), m.getUniqueId());
        npcItems.put(p.getUniqueId(), items);
        if (l.broadcast()) broadcast("combat-logged-npc", p, "seconds", l.npcSeconds());
        UUID owner = p.getUniqueId();
        Bukkit.getScheduler().runTaskLater(plugin, () -> {
            // nobody killed it in time: it leaves, the player keeps everything
            if (npcOwner.remove(m.getUniqueId()) != null) {
                npcOf.remove(owner);
                npcItems.remove(owner);
                m.remove();
            }
        }, l.npcSeconds() * 20L);
    }

    @EventHandler
    public void onNpcDeath(EntityDeathEvent event) {
        UUID owner = npcOwner.remove(event.getEntity().getUniqueId());
        if (owner == null) return;
        npcOf.remove(owner);
        event.getDrops().clear();
        event.setDroppedExp(0);
        List<ItemStack> items = npcItems.remove(owner);
        Location at = event.getEntity().getLocation();
        if (items != null) for (ItemStack it : items) at.getWorld().dropItemNaturally(at, it);
        data().set("npc-killed." + owner, true);
        plugin.saveData();
    }

    /** Plugin disable: stand-ins leave, their owners keep their items. */
    public void shutdown() {
        for (UUID e : npcOwner.keySet()) {
            var ent = Bukkit.getEntity(e);
            if (ent != null) ent.remove();
        }
        npcOwner.clear();
        npcOf.clear();
        npcItems.clear();
    }
}
