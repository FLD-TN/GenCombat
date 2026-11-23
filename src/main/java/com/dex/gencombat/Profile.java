package com.dex.gencombat;

import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Registry;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.event.player.PlayerTeleportEvent;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;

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

/**
 * A rule set of profiles.yml (after {@code extends} is resolved): {@code always} (everywhere the profile applies,
 * in combat or not) and {@code combat} (added while in combat). Keys written straight in a profile (older files)
 * count as {@code combat}.
 */
public record Profile(String id, Always always, int tagSeconds, boolean whitelist, Set<String> commands,
                      Set<PlayerTeleportEvent.TeleportCause> teleportBlock, boolean noElytra, int combatElytraCooldown,
                      boolean noFlight, boolean noRiptide, boolean noMount, boolean removeInvisibility,
                      Map<Material, Integer> itemCooldowns, int combatPotionCooldown, Set<Material> blockedItems,
                      boolean noBlockPlace, boolean noBlockBreak, boolean noContainers, boolean gencoreMenus,
                      Logout logout) {

    public enum PunishAt { QUIT, JOIN }

    /** Rules that always apply where this profile is used. */
    public record Always(boolean pvp, Map<Material, Integer> itemCooldowns, int potionCooldown, int elytraCooldown,
                         Set<Material> blockedItems, List<PotionEffect> effects) {
    }

    public record Logout(boolean kill, double moneyPercent, double dropPercent, List<String> commands,
                         boolean broadcast, PunishAt at, boolean npc, int npcSeconds) {
    }

    /** Is this command (no slash, no plugin prefix) blocked by the profile? */
    public boolean blocksCommand(String cmd) {
        boolean listed = commands.contains(cmd);
        return whitelist != listed;
    }

    /**
     * Every profile of the server file, each one merged over the jar's {@code default} profile and its own
     * {@code extends} chain (so keys a jar update adds to the default profile apply without editing the file).
     */
    static Map<String, Profile> load(YamlConfiguration y, YamlConfiguration bundled, Logger log) {
        Map<String, Profile> out = new HashMap<>();
        ConfigurationSection root = y.getConfigurationSection("profiles");
        ConfigurationSection base = bundled == null ? null : bundled.getConfigurationSection("profiles.default");
        if (root == null) {
            out.put("default", parse("default", flatten(base == null ? List.of() : List.of(base))));
            return out;
        }
        for (String id : root.getKeys(false)) {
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
            if (base != null) chain.add(0, base);
            out.put(id, parse(id, flatten(chain)));
        }
        if (!out.containsKey("default")) out.put("default", parse("default", flatten(base == null ? List.of() : List.of(base))));
        return out;
    }

    /** Parents first, children override; old flat combat keys moved under combat. */
    private static YamlConfiguration flatten(List<ConfigurationSection> chain) {
        YamlConfiguration merged = new YamlConfiguration();
        for (ConfigurationSection s : chain) {
            for (String k : s.getKeys(true)) {
                if (s.isConfigurationSection(k) || k.equals("extends")) continue;
                String key = k.startsWith("always.") || k.startsWith("combat.") ? k : "combat." + k;
                // a list / map entry replaces the parent's whole list (item-cooldowns keep per item)
                merged.set(key, s.get(k));
            }
        }
        return merged;
    }

    private static Map<Material, Integer> cooldowns(ConfigurationSection s, String path) {
        Map<Material, Integer> out = new EnumMap<>(Material.class);
        ConfigurationSection c = s.getConfigurationSection(path);
        if (c == null) return out;
        for (String k : c.getKeys(false)) {
            Material m = Material.matchMaterial(k);
            if (m != null) out.put(m, Math.max(0, c.getInt(k)));
        }
        return out;
    }

    private static Set<Material> items(ConfigurationSection s, String path) {
        Set<Material> out = EnumSet.noneOf(Material.class);
        for (String k : s.getStringList(path)) {
            Material m = Material.matchMaterial(k);
            if (m != null) out.add(m);
        }
        return out;
    }

    /** "NIGHT_VISION" or "SPEED:2" (level 1 = amplifier 0): endless, no particles, icon shown. */
    static List<PotionEffect> effects(List<String> list) {
        List<PotionEffect> out = new ArrayList<>();
        for (String raw : list) {
            String[] parts = raw.trim().split(":");
            String name = parts[0].trim().toLowerCase(Locale.ROOT).replace(' ', '_');
            if (name.startsWith("minecraft_")) name = name.substring("minecraft_".length());
            int level = 1;
            if (parts.length > 1) {
                try {
                    level = Math.max(1, Integer.parseInt(parts[parts.length - 1].trim()));
                } catch (NumberFormatException ignored) {
                }
            }
            try {
                PotionEffectType type = Registry.EFFECT.get(NamespacedKey.minecraft(name));
                if (type != null) out.add(new PotionEffect(type, PotionEffect.INFINITE_DURATION, level - 1, true, false, true));
            } catch (RuntimeException | LinkageError ignored) {
                // unknown name / no server (tests)
            }
        }
        return out;
    }

    private static Profile parse(String id, ConfigurationSection s) {
        Always always = new Always(s.getBoolean("always.pvp", true), cooldowns(s, "always.item-cooldowns"),
                Math.max(0, s.getInt("always.potion-cooldown", 0)), Math.max(0, s.getInt("always.elytra-cooldown", 0)),
                items(s, "always.blocked-items"), effects(s.getStringList("always.effects")));
        String c = "combat.";
        Set<String> cmds = new HashSet<>();
        for (String x : s.getStringList(c + "commands.list")) cmds.add(x.toLowerCase(Locale.ROOT).replace("/", "").trim());
        Set<PlayerTeleportEvent.TeleportCause> tp = EnumSet.noneOf(PlayerTeleportEvent.TeleportCause.class);
        List<String> tpList = s.isList(c + "teleport-block") ? s.getStringList(c + "teleport-block") : List.of("COMMAND");
        for (String x : tpList) {
            try {
                tp.add(PlayerTeleportEvent.TeleportCause.valueOf(x.toUpperCase(Locale.ROOT)));
            } catch (IllegalArgumentException ignored) {
            }
        }
        PunishAt at;
        try {
            at = PunishAt.valueOf(s.getString(c + "on-logout.punish-at", "QUIT").toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException ex) {
            at = PunishAt.QUIT;
        }
        Logout logout = new Logout(s.getBoolean(c + "on-logout.kill", true), s.getDouble(c + "on-logout.money-percent", 0),
                s.getDouble(c + "on-logout.drop-percent", 0), s.getStringList(c + "on-logout.commands"),
                s.getBoolean(c + "on-logout.broadcast", true), at, s.getBoolean(c + "on-logout.npc.enabled", false),
                Math.max(1, s.getInt(c + "on-logout.npc.seconds", 15)));
        return new Profile(id, always, Math.max(1, s.getInt(c + "tag-seconds", 15)),
                "WHITELIST".equalsIgnoreCase(s.getString(c + "commands.mode", "BLACKLIST")), cmds, tp,
                s.getBoolean(c + "no-elytra", true), Math.max(0, s.getInt(c + "elytra-cooldown", 0)),
                s.getBoolean(c + "no-flight", true), s.getBoolean(c + "no-riptide", false),
                s.getBoolean(c + "no-mount", false), s.getBoolean(c + "remove-invisibility", false),
                cooldowns(s, c + "item-cooldowns"), Math.max(0, s.getInt(c + "potion-cooldown", 0)),
                items(s, c + "blocked-items"), s.getBoolean(c + "no-block-place", false),
                s.getBoolean(c + "no-block-break", false), s.getBoolean(c + "no-containers", false),
                s.getBoolean(c + "gencore-menus", true), logout);
    }
}
