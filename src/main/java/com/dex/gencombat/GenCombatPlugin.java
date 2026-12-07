package com.dex.gencombat;

import com.dex.gencore.util.Text;
import org.bukkit.Bukkit;
import org.bukkit.command.PluginCommand;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.plugin.java.JavaPlugin;

import java.io.File;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * GenCombat: combat tag of GenPvP. Rules per world / region (profiles.yml), punishments for leaving in combat,
 * safe zones, new player protection. Takes over GenCore's own combat tag through {@code GenMenuApi.setCombatProvider}.
 */
public final class GenCombatPlugin extends JavaPlugin implements Listener {

    /** data/{@code name}: written by the plugin, not edited by hand; a file of the old flat layout is moved there. */
    public java.io.File dataFile(String name) {
        java.io.File data = new java.io.File(getDataFolder(), "data");
        java.io.File now = new java.io.File(data, name);
        if (!now.exists()) {
            for (String s : new String[]{"", "-wal", "-shm", "-journal"}) {
                java.io.File old = new java.io.File(getDataFolder(), name + s);
                if (!old.isFile()) continue;
                try {
                    java.nio.file.Files.createDirectories(data.toPath());
                    java.nio.file.Files.move(old.toPath(), new java.io.File(data, name + s).toPath());
                } catch (java.io.IOException ex) {
                    getLogger().warning("Cannot move " + name + s + " to data/: " + ex.getMessage());
                }
            }
            if (!data.exists() && !data.mkdirs()) getLogger().warning("Cannot create the data folder");
        }
        return now;
    }


    private Map<String, Profile> profiles = Map.of();
    private YamlConfiguration messages;
    private YamlConfiguration data;
    private File dataFile;
    private boolean dataDirty;
    private CombatManager combat;
    private Areas areas;
    private CombatListener listener;
    private SafeZones safeZones;
    private CombatLog combatLog;
    private Newbie newbie;
    private PvpToggle pvpToggle;
    private AfkSpawn afkSpawn;
    private EventsHook events;
    private Placeholders placeholders;

    /**
     * Owner 27/11/2026: no combat countdown on the actionbar any more (chat + bossbar). The old key display.actionbar
     * of a server config.yml becomes display.combat-actionbar: false, once.
     */
    private void actionbarOff() {
        var c = getConfig();
        // owner 29/11/2026: damage-indicator.visible-to (ALL) -> show-to ATTACKER
        if (c.contains("damage-indicator.visible-to", true)) {
            c.set("damage-indicator.visible-to", null);
            if (!c.contains("damage-indicator.show-to", true)) c.set("damage-indicator.show-to", "OTHERS");
            saveConfig();
        }
        // owner 29/11/2026 (later): ATTACKER of the same day meant "not the one hit" -> OTHERS
        if ("ATTACKER".equalsIgnoreCase(c.getString("damage-indicator.show-to", ""))) {
            c.set("damage-indicator.show-to", "OTHERS");
            saveConfig();
        }
        if (!c.contains("display.actionbar", true)) return;
        c.set("display.actionbar", null);
        if (!c.contains("display.combat-actionbar", true)) c.set("display.combat-actionbar", false);
        saveConfig();
        getLogger().info("config.yml: display.actionbar -> display.combat-actionbar: false");
    }

    @Override
    public void onEnable() {
        saveDefaultConfig();
        actionbarOff();
        boolean firstRun = !new File(getDataFolder(), "profiles.yml").exists();
        if (firstRun) saveResource("profiles.yml", false);
        if (!new File(getDataFolder(), "messages.yml").exists()) saveResource("messages.yml", false);
        if (firstRun) importGenCore();
        dataFile = dataFile("data.yml");
        data = YamlConfiguration.loadConfiguration(dataFile);
        if (getServer().getPluginManager().isPluginEnabled("GenEvents")) events = new EventsHook();

        combat = new CombatManager(this);
        areas = new Areas(this);
        listener = new CombatListener(this);
        safeZones = new SafeZones(this);
        combatLog = new CombatLog(this);
        newbie = new Newbie(this);
        pvpToggle = new PvpToggle(this);
        pvpToggle.setActive(true);
        afkSpawn = new AfkSpawn(this);
        reloadAll();

        var pm = getServer().getPluginManager();
        pm.registerEvents(listener, this);
        pm.registerEvents(safeZones, this);
        pm.registerEvents(combatLog, this);
        pm.registerEvents(newbie, this);
        pm.registerEvents(pvpToggle, this);
        pm.registerEvents(afkSpawn, this);
        pm.registerEvents(this, this);
        pm.registerEvents(new DamageIndicators(this), this);
        SpearLunge lunge = new SpearLunge(this);
        pm.registerEvents(lunge, this);
        combat.register();
        com.dex.gencore.api.GenMenuApi.addIncomeBoost(p -> pvpToggle.incomeMultiplier(p));

        Commands cmds = new Commands(this);
        for (String c : List.of("combat", "newbie", "pvp", "gencombat")) {
            PluginCommand pc = getCommand(c);
            if (pc != null) {
                pc.setExecutor(cmds);
                pc.setTabCompleter(cmds);
            }
        }
        if (pm.isPluginEnabled("PlaceholderAPI")) {
            placeholders = new Placeholders(this);
            placeholders.register();
        }
        // players online after /reload
        for (Player p : Bukkit.getOnlinePlayers()) {
            newbie.load(p);
            pvpToggle.load(p);
        }

        Bukkit.getScheduler().runTaskTimer(this, () -> {
            combat.tick();
            newbie.tick();
            afkSpawn.tick();
            if (placeholders != null) placeholders.refresh();
        }, 20L, 20L);
        Bukkit.getScheduler().runTaskTimer(this, combat::display, 2L, 2L);
        Bukkit.getScheduler().runTaskTimer(this, safeZones::tick, 10L, 10L);
        Bukkit.getScheduler().runTaskTimer(this, () -> {
            listener.cleanup();
            lunge.cleanup();
            pvpToggle.cleanup();
            newbie.saveAll();
            saveData();
        }, 1200L, 1200L);
    }

    @Override
    public void onDisable() {
        if (pvpToggle != null) pvpToggle.setActive(false);
        if (combat != null) combat.unregister();
        if (combatLog != null) combatLog.shutdown();
        if (newbie != null) newbie.saveAll();
        if (placeholders != null) placeholders.unregister();
        dataDirty = true;
        flushData();
    }

    /**
     * First start: the PvP / combat settings GenCore used to have (config.yml combat.*, item-cooldowns,
     * spawn.no-pvp; loadout.yml potions.cooldown-seconds) become the default profile.
     */
    private void importGenCore() {
        File gc = new File(getDataFolder().getParentFile(), "GenCore/config.yml");
        if (!gc.exists()) return;
        YamlConfiguration old = YamlConfiguration.loadConfiguration(gc);
        File pf = new File(getDataFolder(), "profiles.yml");
        YamlConfiguration p = YamlConfiguration.loadConfiguration(pf);
        String d = "profiles.default.";
        if (old.contains("combat.seconds")) p.set(d + "combat.tag-seconds", old.getInt("combat.seconds", 15));
        if (old.contains("combat.no-elytra")) p.set(d + "combat.no-elytra", old.getBoolean("combat.no-elytra", true));
        if (old.isList("combat.blocked-commands")) {
            List<String> merged = new ArrayList<>(p.getStringList(d + "combat.commands.list"));
            for (String c : old.getStringList("combat.blocked-commands")) if (!merged.contains(c)) merged.add(c);
            p.set(d + "combat.commands.list", merged);
        }
        var cds = old.getConfigurationSection("item-cooldowns");
        if (cds != null) {
            for (String k : cds.getKeys(false)) p.set(d + "always.item-cooldowns." + k.toUpperCase(java.util.Locale.ROOT), cds.getInt(k));
        }
        // GenCore 0.3: player/loadout.yml (older: loadout.yml in the folder root)
        File lo = new File(getDataFolder().getParentFile(), "GenCore/player/loadout.yml");
        if (!lo.exists()) lo = new File(getDataFolder().getParentFile(), "GenCore/loadout.yml");
        if (lo.exists()) {
            YamlConfiguration l = YamlConfiguration.loadConfiguration(lo);
            if (l.contains("potions.cooldown-seconds")) p.set(d + "always.potion-cooldown", l.getInt("potions.cooldown-seconds"));
        }
        if (old.contains("spawn.no-pvp") && !old.getBoolean("spawn.no-pvp", true)) {
            getConfig().set("hooks.gencore-spawn.flags", List.of("no-tag", "safe-zone"));
            saveConfig();
        }
        try {
            p.save(pf);
            getLogger().info("Took the PvP / combat settings of GenCore into profiles.yml (default)");
        } catch (IOException ex) {
            getLogger().warning("Cannot write profiles.yml: " + ex.getMessage());
        }
    }

    /**
     * Owner 06/12/2026: potion cooldown 120 -> 60 seconds. Once: a profiles.yml still holding the old 120 in the
     * default profile is changed to 60 (copy kept as profiles.yml.bak-potion-120); a value set by hand stays.
     */
    private void potionCooldown60() {
        if (data == null || data.getBoolean("migrated.potion-cooldown-60", false)) return;
        File pf = new File(getDataFolder(), "profiles.yml");
        if (pf.exists()) {
            YamlConfiguration p = YamlConfiguration.loadConfiguration(pf);
            String path = "profiles.default.always.potion-cooldown";
            if (p.getInt(path, -1) == 120) {
                try {
                    java.nio.file.Files.copy(pf.toPath(), new File(getDataFolder(), "profiles.yml.bak-potion-120").toPath(),
                            java.nio.file.StandardCopyOption.REPLACE_EXISTING);
                    p.set(path, 60);
                    p.save(pf);
                    getLogger().info("profiles.yml: potion-cooldown 120 -> 60 (default profile)");
                } catch (IOException ex) {
                    getLogger().warning("Cannot update profiles.yml potion-cooldown: " + ex.getMessage());
                    return;
                }
            }
        }
        data.set("migrated.potion-cooldown-60", true);
        saveData();
    }

    public void reloadAll() {
        reloadConfig();
        YamlConfiguration bundledCfg = bundled("config.yml");
        if (bundledCfg != null) getConfig().setDefaults(bundledCfg);
        potionCooldown60();
        profiles = Profile.load(YamlConfiguration.loadConfiguration(new File(getDataFolder(), "profiles.yml")),
                bundled("profiles.yml"), getLogger());
        messages = YamlConfiguration.loadConfiguration(new File(getDataFolder(), "messages.yml"));
        YamlConfiguration bundledMsg = bundled("messages.yml");
        if (bundledMsg != null) messages.setDefaults(bundledMsg);
        oldDefaults();
        areas.load();
    }

    /** Old jar defaults still in the server files read as the new defaults (the files are not rewritten). */
    private static final java.util.Map<String, java.util.List<Object>> OLD_MESSAGES = java.util.Map.of(
            "tagged", java.util.List.of("&#FF6B6B(!) Bạn đang combat &f%seconds% giây&#FF6B6B. Thoát game lúc này = chết, rơi đồ"),
            "actionbar", java.util.List.of("&#FF6B6BCombat &f%seconds% giây &8- &7%enemy%"),
            "actionbar-no-enemy", java.util.List.of("&#FF6B6BCombat &f%seconds% giây"),
            "bossbar", java.util.List.of("&cCombat &f%seconds%s"),
            "elytra-cooldown", java.util.List.of("&#FF6B6BElytra đang hồi &7(còn %seconds% giây)"),
            "newbie-start", java.util.List.of("&#7CFC9A✔ Bạn được bảo vệ người mới &f%minutes% phút&#7CFC9A: không ai đánh được bạn. Đánh người khác hoặc vào vùng sự kiện sẽ mất bảo vệ. &7(/newbie off để tắt sớm)"));
    private static final java.util.Map<String, java.util.List<Object>> OLD_CONFIG = java.util.Map.of(
            "display.bossbar", java.util.List.of(false));

    /** Left empty in the server file = the jar's entries (owner 23/11/2026: world Outpost2, region outpost_spawn). */
    private static final java.util.List<String> EMPTY_TO_DEFAULT = java.util.List.of("worlds", "hooks.worldguard.safe-regions");

    private void oldDefaults() {
        for (String k : EMPTY_TO_DEFAULT) {
            Object v = getConfig().get(k);
            boolean empty = v instanceof org.bukkit.configuration.ConfigurationSection sec ? sec.getKeys(false).isEmpty()
                    : v instanceof java.util.List<?> l && l.isEmpty();
            if (getConfig().isSet(k) && empty) getConfig().set(k, null);
        }
        // old-text/messages.yml of the jar ("key~2" = one more old text of key): untouched server lines read the new text
        try (var in = getResource("old-text/messages.yml")) {
            if (in != null) {
                YamlConfiguration old = YamlConfiguration.loadConfiguration(
                        new java.io.InputStreamReader(in, java.nio.charset.StandardCharsets.UTF_8));
                for (String k : old.getKeys(true)) {
                    if (old.isConfigurationSection(k)) continue;
                    String path = k.replaceFirst("~\\d+$", "");
                    if (messages.isSet(path) && String.valueOf(old.get(k)).equals(String.valueOf(messages.get(path)))) {
                        messages.set(path, null);
                    }
                }
            }
        } catch (java.io.IOException ex) {
            getLogger().warning("Cannot read old-text/messages.yml: " + ex.getMessage());
        }
        for (var e : OLD_MESSAGES.entrySet()) {
            if (messages.isSet(e.getKey()) && e.getValue().contains(messages.get(e.getKey()))) messages.set(e.getKey(), null);
        }
        for (var e : OLD_CONFIG.entrySet()) {
            if (getConfig().isSet(e.getKey()) && e.getValue().contains(getConfig().get(e.getKey()))) {
                getConfig().set(e.getKey(), getConfig().getDefaults() == null ? null : getConfig().getDefaults().get(e.getKey()));
            }
        }
    }

    private YamlConfiguration bundled(String name) {
        var in = getResource(name);
        if (in == null) return null;
        try (InputStreamReader r = new InputStreamReader(in, StandardCharsets.UTF_8)) {
            return YamlConfiguration.loadConfiguration(r);
        } catch (IOException ex) {
            return null;
        }
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent event) {
        newbie.quit(event.getPlayer());
        dataDirty = true;
    }

    // ------------------------------------------------------------------ access

    public Profile profile(String id) {
        Profile p = profiles.get(id);
        return p != null ? p : profiles.get("default");
    }

    public List<String> profileIds() {
        return new ArrayList<>(profiles.keySet());
    }

    public CombatManager combat() {
        return combat;
    }

    public Areas areas() {
        return areas;
    }

    public CombatListener listener() {
        return listener;
    }

    public SafeZones safeZones() {
        return safeZones;
    }

    public CombatLog combatLog() {
        return combatLog;
    }

    public Newbie newbie() {
        return newbie;
    }

    public PvpToggle pvpToggle() {
        return pvpToggle;
    }

    EventsHook events() {
        return events;
    }

    public YamlConfiguration data() {
        return data;
    }

    /** A save is already waiting (several changes in one second = one write). */
    private boolean saveQueued;
    private final java.util.concurrent.ExecutorService io = java.util.concurrent.Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "GenCombat-IO");
        t.setDaemon(true);
        return t;
    });

    /**
     * Owner 01/12/2026 (lag): data.yml grows with every player (protection, IPs, logs); writing the whole file on the
     * main thread at every join / combat log was costly. Now: changes within one second are written once, the text
     * is built on the main thread and the file written on its own thread. Shutdown still writes at once.
     */
    public void saveData() {
        dataDirty = true;
        if (saveQueued) return;
        saveQueued = true;
        Bukkit.getScheduler().runTaskLater(this, () -> {
            saveQueued = false;
            flushAsync();
        }, 20L);
    }

    private void flushAsync() {
        if (!dataDirty || data == null) return;
        dataDirty = false;
        String text = data.saveToString();
        File file = dataFile;
        try {
            io.execute(() -> write(file, text));
        } catch (java.util.concurrent.RejectedExecutionException ex) {
            write(file, text);
        }
    }

    private void write(File file, String text) {
        try {
            File tmp = new File(file.getParentFile(), file.getName() + ".tmp");
            java.nio.file.Files.writeString(tmp.toPath(), text, java.nio.charset.StandardCharsets.UTF_8);
            try {
                java.nio.file.Files.move(tmp.toPath(), file.toPath(), java.nio.file.StandardCopyOption.REPLACE_EXISTING,
                        java.nio.file.StandardCopyOption.ATOMIC_MOVE);
            } catch (java.nio.file.AtomicMoveNotSupportedException ex) {
                java.nio.file.Files.move(tmp.toPath(), file.toPath(), java.nio.file.StandardCopyOption.REPLACE_EXISTING);
            }
        } catch (IOException ex) {
            getLogger().warning("Cannot save data.yml: " + ex.getMessage());
        }
    }

    /** Shutdown: waits for a write in progress, then writes now on this thread. */
    private void flushData() {
        io.shutdown();
        try {
            io.awaitTermination(10, java.util.concurrent.TimeUnit.SECONDS);
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
        }
        if (!dataDirty || data == null) return;
        dataDirty = false;
        write(dataFile, data.saveToString());
    }

    // ------------------------------------------------------------------ messages

    public String message(String key, Object... ph) {
        String m = messages.getString(key);
        return m == null ? "" : Text.fill(m, ph);
    }

    public void send(Player p, String key, Object... ph) {
        String m = message(key, ph);
        if (!m.isEmpty()) p.sendMessage(Text.color((java.util.Set.of("&8&l(&#E09A00&lG&#E6AA1C&le&#ECB938&ln&#F3C954&lP&#F9D870&lv&#FFE88C&lP&8&l)&8 ", "&8(&#E09A00&lG&#E6AA1C&le&#ECB938&ln&#F3C954&lP&#F9D870&lv&#FFE88C&lP&8)&8 ", "&8(&#E09A00&lG&#E6AA1C&le&#ECB938&ln&#F3C954&lP&#F9D870&lv&#FFE88C&lP&8)  ", "&8(&#E09A00G&#E6AA1Ce&#ECB938n&#F3C954P&#F9D870v&#FFE88CP&8) ", "&8(&#E09A00G&#E6AA1CE&#ECB938N&#F3C954P&#F9D870V&#FFE88CP&8) ").contains(messages.getString("prefix", "")) ? "&8(&#E09A00&lG&#E6AA1C&le&#ECB938&ln&#F3C954&lP&#F9D870&lv&#FFE88C&lP&8) " : messages.getString("prefix", "")) + m));
    }

    /** player|key -> last time a cooldown line was sent (holding right click fires every tick) */
    private final java.util.Map<String, Long> cooldownSent = new java.util.concurrent.ConcurrentHashMap<>();

    /**
     * Owner 06/12/2026: cooldown notices go to chat, not the action bar; at most one line per key per second so a
     * held click does not flood the chat.
     */
    public void sendCooldown(Player p, String key, Object... ph) {
        long now = System.currentTimeMillis();
        String k = p.getUniqueId() + "|" + key;
        Long last = cooldownSent.get(k);
        if (last != null && now - last < 1000L) return;
        cooldownSent.put(k, now);
        if (cooldownSent.size() > 2048) cooldownSent.values().removeIf(t -> now - t > 5000L);
        send(p, key, ph);
    }

    public void actionbar(Player p, String key, Object... ph) {
        String m = message(key, ph);
        if (!m.isEmpty()) p.sendActionBar(Text.color(m));
    }
}
