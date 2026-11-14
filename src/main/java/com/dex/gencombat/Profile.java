package com.dex.gencombat;

import org.bukkit.Material;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.event.player.PlayerTeleportEvent;

import java.util.ArrayList;
import java.util.EnumMap;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.logging.Logger;

/** A rule set of profiles.yml (after {@code extends} is resolved). */
public record Profile(String id, int tagSeconds, boolean whitelist, Set<String> commands,
                      Set<PlayerTeleportEvent.TeleportCause> teleportBlock, boolean noElytra, boolean noFlight,
                      boolean noRiptide, boolean noMount, boolean removeInvisibility,
                      Map<Material, Integer> itemCooldowns, Set<Material> blockedItems, boolean noBlockPlace,
                      boolean noBlockBreak, boolean noContainers, boolean gencoreMenus, Logout logout) {

    public enum PunishAt { QUIT, JOIN }

    public record Logout(boolean kill, double moneyPercent, double dropPercent, List<String> commands,
                         boolean broadcast, PunishAt at, boolean npc, int npcSeconds) {
    }

    /** Is this command (no slash, no plugin prefix) blocked by the profile? */
    public boolean blocksCommand(String cmd) {
        boolean listed = commands.contains(cmd);
        return whitelist != listed;
    }

    /** Every profile of the file, each one merged over its {@code extends} chain. */
    static Map<String, Profile> load(YamlConfiguration y, Logger log) {
        Map<String, Profile> out = new HashMap<>();
        ConfigurationSection root = y.getConfigurationSection("profiles");
        if (root == null) {
            out.put("default", parse("default", new YamlConfiguration()));
            return out;
        }
        for (String id : root.getKeys(false)) {
            YamlConfiguration merged = new YamlConfiguration();
            List<ConfigurationSection> chain = new ArrayList<>();
            Set<String> seen = new HashSet<>();
            String cur = id;
            while (cur != null && seen.add(cur)) {
                ConfigurationSection s = root.getConfigurationSection(cur);
                if (s == null) {
                    log.warning("[profiles.yml] " + id + " extends unknown profile " + cur);
                    break;
                }
                chain.add(0, s);
                cur = s.getString("extends");
            }
            // parents first, children override
            for (ConfigurationSection s : chain) {
                for (String k : s.getKeys(true)) {
                    if (s.isConfigurationSection(k)) continue;
                    merged.set(k, s.get(k));
                }
            }
            out.put(id, parse(id, merged));
        }
        out.putIfAbsent("default", parse("default", new YamlConfiguration()));
        return out;
    }

    private static Profile parse(String id, ConfigurationSection s) {
        Set<String> cmds = new HashSet<>();
        for (String c : s.getStringList("commands.list")) cmds.add(c.toLowerCase(Locale.ROOT).replace("/", "").trim());
        Set<PlayerTeleportEvent.TeleportCause> tp = EnumSet.noneOf(PlayerTeleportEvent.TeleportCause.class);
        List<String> tpList = s.isList("teleport-block") ? s.getStringList("teleport-block") : List.of("COMMAND");
        for (String c : tpList) {
            try {
                tp.add(PlayerTeleportEvent.TeleportCause.valueOf(c.toUpperCase(Locale.ROOT)));
            } catch (IllegalArgumentException ignored) {
            }
        }
        Map<Material, Integer> cds = new EnumMap<>(Material.class);
        ConfigurationSection c = s.getConfigurationSection("item-cooldowns");
        if (c != null) {
            for (String k : c.getKeys(false)) {
                Material m = Material.matchMaterial(k);
                if (m != null) cds.put(m, Math.max(0, c.getInt(k)));
            }
        } else if (!s.contains("item-cooldowns")) {
            cds.put(Material.ENDER_PEARL, 15);
        }
        Set<Material> blocked = EnumSet.noneOf(Material.class);
        for (String k : s.getStringList("blocked-items")) {
            Material m = Material.matchMaterial(k);
            if (m != null) blocked.add(m);
        }
        PunishAt at;
        try {
            at = PunishAt.valueOf(s.getString("on-logout.punish-at", "QUIT").toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException ex) {
            at = PunishAt.QUIT;
        }
        Logout logout = new Logout(s.getBoolean("on-logout.kill", true), s.getDouble("on-logout.money-percent", 0),
                s.getDouble("on-logout.drop-percent", 0), s.getStringList("on-logout.commands"),
                s.getBoolean("on-logout.broadcast", true), at, s.getBoolean("on-logout.npc.enabled", false),
                Math.max(1, s.getInt("on-logout.npc.seconds", 15)));
        return new Profile(id, Math.max(1, s.getInt("tag-seconds", 15)),
                "WHITELIST".equalsIgnoreCase(s.getString("commands.mode", "BLACKLIST")), cmds, tp,
                s.getBoolean("no-elytra", true), s.getBoolean("no-flight", true), s.getBoolean("no-riptide", false),
                s.getBoolean("no-mount", false), s.getBoolean("remove-invisibility", false), cds, blocked,
                s.getBoolean("no-block-place", false), s.getBoolean("no-block-break", false),
                s.getBoolean("no-containers", false), s.getBoolean("gencore-menus", true), logout);
    }
}
