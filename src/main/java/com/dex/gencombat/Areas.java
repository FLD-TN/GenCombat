package com.dex.gencombat;

import org.bukkit.Location;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Collection;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Where a player stands: which profile and which flags apply. Order: own regions (regions.yml, highest priority
 * first) &gt; WorldGuard regions named in config.yml (highest WorldGuard priority first) &gt; GenCore spawn &gt;
 * GenEvents zones &gt; world (config.yml worlds) &gt; default.
 */
public final class Areas {

    public enum Flag {
        NO_PVP, NO_TAG, SAFE_ZONE, TAG_ON_ENTER,
        /** Owner 01/12/2026: PvP even in the peace phase (GenEvents zones: only while the event runs there). */
        IGNORE_PEACE;

        static Flag of(String s) {
            try {
                return valueOf(s.toUpperCase(Locale.ROOT).replace('-', '_'));
            } catch (IllegalArgumentException ex) {
                return null;
            }
        }
    }

    /** The resolved place: profile + flags. */
    public record Area(Profile profile, Set<Flag> flags, String source) {
        public boolean has(Flag f) {
            return flags.contains(f);
        }
    }

    /** A cuboid of regions.yml. */
    public static final class Region {
        final String id;
        String world;
        int minX, minY, minZ, maxX, maxY, maxZ;
        int priority;
        String profile = "";
        final Set<Flag> flags = EnumSet.noneOf(Flag.class);

        Region(String id) {
            this.id = id;
        }

        boolean contains(Location l) {
            if (l.getWorld() == null || !l.getWorld().getName().equals(world)) return false;
            int x = l.getBlockX(), y = l.getBlockY(), z = l.getBlockZ();
            return x >= minX && x <= maxX && y >= minY && y <= maxY && z >= minZ && z <= maxZ;
        }

        public String id() {
            return id;
        }

        public String describe() {
            return id + " (" + world + " " + minX + "," + minY + "," + minZ + " -> " + maxX + "," + maxY + "," + maxZ
                    + ", priority " + priority + ", profile " + (profile.isEmpty() ? "-" : profile) + ", flags " + flags + ")";
        }
    }

    /** A WorldGuard region named in config.yml hooks.worldguard ({@code world} null = any world). */
    record WgRule(String world, String id, Set<Flag> flags, String profile) {
        String label() {
            return world == null ? id : world + ":" + id;
        }
    }

    private final GenCombatPlugin plugin;
    private final File file;
    private final Map<String, Region> regions = new LinkedHashMap<>();
    private final List<WgRule> wgRules = new ArrayList<>();
    private boolean worldGuard;

    public Areas(GenCombatPlugin plugin) {
        this.plugin = plugin;
        this.file = new File(plugin.getDataFolder(), "regions.yml");
    }

    public void load() {
        loadWorldGuard();
        regions.clear();
        YamlConfiguration y = YamlConfiguration.loadConfiguration(file);
        ConfigurationSection root = y.getConfigurationSection("regions");
        if (root == null) return;
        for (String id : root.getKeys(false)) {
            ConfigurationSection s = root.getConfigurationSection(id);
            if (s == null) continue;
            Region r = new Region(id);
            r.world = s.getString("world", "world");
            r.minX = s.getInt("min.x");
            r.minY = s.getInt("min.y");
            r.minZ = s.getInt("min.z");
            r.maxX = s.getInt("max.x");
            r.maxY = s.getInt("max.y");
            r.maxZ = s.getInt("max.z");
            r.priority = s.getInt("priority", 0);
            r.profile = s.getString("profile", "");
            for (String f : s.getStringList("flags")) {
                Flag fl = Flag.of(f);
                if (fl != null) r.flags.add(fl);
            }
            regions.put(id, r);
        }
    }

    public void save() {
        YamlConfiguration y = new YamlConfiguration();
        y.options().setHeader(List.of("GenCombat - regions.yml: vùng riêng (/gencombat region ...).",
                "flags: no-pvp, no-tag, safe-zone, tag-on-enter. profile: hồ sơ của profiles.yml ('' = theo world).",
                "priority: vùng chồng nhau thì số lớn hơn được dùng."));
        for (Region r : regions.values()) {
            String p = "regions." + r.id + ".";
            y.set(p + "world", r.world);
            y.set(p + "min.x", r.minX);
            y.set(p + "min.y", r.minY);
            y.set(p + "min.z", r.minZ);
            y.set(p + "max.x", r.maxX);
            y.set(p + "max.y", r.maxY);
            y.set(p + "max.z", r.maxZ);
            y.set(p + "priority", r.priority);
            y.set(p + "profile", r.profile);
            List<String> fl = new ArrayList<>();
            for (Flag f : r.flags) fl.add(f.name().toLowerCase(Locale.ROOT).replace('_', '-'));
            y.set(p + "flags", fl);
        }
        try {
            y.save(file);
        } catch (IOException ex) {
            plugin.getLogger().warning("Cannot save regions.yml: " + ex.getMessage());
        }
    }

    /**
     * config.yml hooks.worldguard: safe-regions (names, 'world:name' for one world) get safe-flags; regions.&lt;name&gt;
     * own flags / profile. A name in both: the regions.&lt;name&gt; entry wins.
     */
    private void loadWorldGuard() {
        wgRules.clear();
        var cfg = plugin.getConfig();
        String base = "hooks.worldguard.";
        Map<String, WgRule> byLabel = new LinkedHashMap<>();
        Set<Flag> safeFlags = flags(cfg.getStringList(base + "safe-flags"));
        String safeProfile = cfg.getString(base + "safe-profile", "");
        for (String name : cfg.getStringList(base + "safe-regions")) {
            WgRule r = rule(name, safeFlags, safeProfile);
            if (r != null) byLabel.put(r.label(), r);
        }
        ConfigurationSection own = cfg.getConfigurationSection(base + "regions");
        if (own != null) {
            for (String name : own.getKeys(false)) {
                ConfigurationSection s = own.getConfigurationSection(name);
                if (s == null) continue;
                WgRule r = rule(name, flags(s.getStringList("flags")), s.getString("profile", ""));
                if (r != null) byLabel.put(r.label(), r);
            }
        }
        wgRules.addAll(byLabel.values());
        worldGuard = plugin.getServer().getPluginManager().isPluginEnabled("WorldGuard");
        if (wgRules.isEmpty()) return;
        if (!worldGuard) {
            plugin.getLogger().warning("hooks.worldguard has " + wgRules.size() + " region(s) but WorldGuard is not installed - ignored");
            return;
        }
        for (WgRule r : wgRules) {
            if (!WorldGuardHook.exists(plugin.getServer().getWorlds(), r.world(), r.id())) {
                plugin.getLogger().warning("WorldGuard region '" + r.label() + "' (hooks.worldguard) does not exist yet");
            }
        }
    }

    private static WgRule rule(String name, Set<Flag> flags, String profile) {
        if (name == null || name.isBlank()) return null;
        String n = name.trim();
        int colon = n.indexOf(':');
        String world = colon > 0 ? n.substring(0, colon) : null;
        String id = (colon >= 0 ? n.substring(colon + 1) : n).toLowerCase(Locale.ROOT);
        if (id.isEmpty() || id.equals("__global__")) return null;
        return new WgRule(world, id, flags, profile == null ? "" : profile);
    }

    /** WorldGuard regions of config.yml, as written there ('world:name' or 'name'). */
    public List<String> worldGuardRegions() {
        List<String> out = new ArrayList<>();
        for (WgRule r : wgRules) out.add(r.label() + " " + r.flags());
        return out;
    }

    public boolean worldGuardEnabled() {
        return worldGuard;
    }

    private Area worldGuardAt(Location l) {
        if (!worldGuard || wgRules.isEmpty() || l.getWorld() == null) return null;
        WgRule best = null;
        int bestPriority = WorldGuardHook.NONE;
        String w = l.getWorld().getName();
        for (WgRule r : wgRules) {
            if (r.world() != null && !r.world().equalsIgnoreCase(w)) continue;
            int p = WorldGuardHook.priorityAt(l, r.id());
            if (p == WorldGuardHook.NONE) continue;
            if (best == null || p > bestPriority) {
                best = r;
                bestPriority = p;
            }
        }
        return best == null ? null : new Area(orWorld(best.profile(), l), best.flags(), "WorldGuard " + best.id());
    }

    public Collection<Region> regions() {
        return regions.values();
    }

    public Region region(String id) {
        return regions.get(id);
    }

    public Region create(String id, Location a, Location b) {
        Region r = new Region(id);
        r.world = a.getWorld().getName();
        r.minX = Math.min(a.getBlockX(), b.getBlockX());
        r.minY = Math.min(a.getBlockY(), b.getBlockY());
        r.minZ = Math.min(a.getBlockZ(), b.getBlockZ());
        r.maxX = Math.max(a.getBlockX(), b.getBlockX());
        r.maxY = Math.max(a.getBlockY(), b.getBlockY());
        r.maxZ = Math.max(a.getBlockZ(), b.getBlockZ());
        regions.put(id, r);
        save();
        return r;
    }

    public boolean delete(String id) {
        boolean ok = regions.remove(id) != null;
        if (ok) save();
        return ok;
    }

    // ------------------------------------------------------------------ resolving

    private Set<Flag> flags(List<String> list) {
        Set<Flag> out = EnumSet.noneOf(Flag.class);
        for (String s : list) {
            Flag f = Flag.of(s);
            if (f != null) out.add(f);
        }
        return out;
    }

    private Profile worldProfile(Location l) {
        String w = l.getWorld() == null ? "" : l.getWorld().getName();
        return plugin.profile(plugin.getConfig().getString("worlds." + w, "default"));
    }

    private Profile orWorld(String profile, Location l) {
        return profile == null || profile.isBlank() ? worldProfile(l) : plugin.profile(profile);
    }

    public Area at(Location l) {
        Region best = null;
        for (Region r : regions.values()) {
            if (r.contains(l) && (best == null || r.priority > best.priority)) best = r;
        }
        if (best != null) return new Area(orWorld(best.profile, l), best.flags, "region " + best.id);
        Area wg = worldGuardAt(l);
        if (wg != null) return wg;
        ConfigurationSection hooks = plugin.getConfig().getConfigurationSection("hooks");
        if (hooks != null) {
            ConfigurationSection spawn = hooks.getConfigurationSection("gencore-spawn");
            if (spawn != null && com.dex.gencore.api.GenMenuApi.inSpawn(l)) {
                return new Area(orWorld(spawn.getString("profile", ""), l), flags(spawn.getStringList("flags")),
                        "GenCore spawn");
            }
            ConfigurationSection ge = hooks.getConfigurationSection("genevents");
            if (ge != null && plugin.events() != null) {
                // types of the server file + the jar's (KOTH ignore-peace added 01/12/2026 reaches old configs;
                // flags: [] on the server turns it off)
                java.util.Set<String> types = new java.util.LinkedHashSet<>(ge.getKeys(false));
                var defaults = plugin.getConfig().getDefaults();
                ConfigurationSection dge = defaults == null ? null : defaults.getConfigurationSection("hooks.genevents");
                if (dge != null) types.addAll(dge.getKeys(false));
                for (String type : types) {
                    String zone = plugin.events().zoneAt(l, type);
                    if (zone == null) continue;
                    ConfigurationSection z = ge.getConfigurationSection(type);
                    Set<Flag> fl = flags(z == null ? List.of() : z.getStringList("flags"));
                    if (fl.contains(Flag.IGNORE_PEACE) && !plugin.events().running(zone)) {
                        fl = fl.isEmpty() ? fl : EnumSet.copyOf(fl);
                        fl.remove(Flag.IGNORE_PEACE);
                    }
                    return new Area(orWorld(z == null ? "" : z.getString("profile", ""), l), fl,
                            "GenEvents " + type + " " + zone);
                }
            }
        }
        return new Area(worldProfile(l), EnumSet.noneOf(Flag.class), "world");
    }
}
