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
 * first) &gt; GenCore spawn &gt; GenEvents zones &gt; world (config.yml worlds) &gt; default.
 */
public final class Areas {

    public enum Flag {
        NO_PVP, NO_TAG, SAFE_ZONE, TAG_ON_ENTER;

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

    private final GenCombatPlugin plugin;
    private final File file;
    private final Map<String, Region> regions = new LinkedHashMap<>();

    public Areas(GenCombatPlugin plugin) {
        this.plugin = plugin;
        this.file = new File(plugin.getDataFolder(), "regions.yml");
    }

    public void load() {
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
        ConfigurationSection hooks = plugin.getConfig().getConfigurationSection("hooks");
        if (hooks != null) {
            ConfigurationSection spawn = hooks.getConfigurationSection("gencore-spawn");
            if (spawn != null && com.dex.gencore.api.GenMenuApi.inSpawn(l)) {
                return new Area(orWorld(spawn.getString("profile", ""), l), flags(spawn.getStringList("flags")),
                        "GenCore spawn");
            }
            ConfigurationSection ge = hooks.getConfigurationSection("genevents");
            if (ge != null && plugin.events() != null) {
                for (String type : ge.getKeys(false)) {
                    String zone = plugin.events().zoneAt(l, type);
                    if (zone == null) continue;
                    ConfigurationSection z = ge.getConfigurationSection(type);
                    return new Area(orWorld(z == null ? "" : z.getString("profile", ""), l),
                            flags(z == null ? List.of() : z.getStringList("flags")), "GenEvents " + type + " " + zone);
                }
            }
        }
        return new Area(worldProfile(l), EnumSet.noneOf(Flag.class), "world");
    }
}
