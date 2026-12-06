package com.dex.gencombat;

import com.dex.gencore.util.Text;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabExecutor;
import org.bukkit.entity.Player;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

/** /combat, /newbie [off], /gencombat ... */
public final class Commands implements TabExecutor {

    private final GenCombatPlugin plugin;
    private final Map<UUID, Location[]> selection = new HashMap<>();

    public Commands(GenCombatPlugin plugin) {
        this.plugin = plugin;
    }

    private static void say(CommandSender s, String m) {
        s.sendMessage(Text.color(m));
    }

    private static int num(String s, int f) {
        try {
            return Integer.parseInt(s);
        } catch (NumberFormatException ex) {
            return f;
        }
    }

    @Override
    public boolean onCommand(CommandSender s, Command command, String label, String[] a) {
        switch (command.getName().toLowerCase(Locale.ROOT)) {
            case "combat" -> {
                if (!(s instanceof Player p)) return true;
                if (plugin.combat().inCombat(p)) plugin.send(p, "status", "seconds", plugin.combat().secondsLeft(p));
                else plugin.send(p, "status-free");
            }
            case "newbie" -> {
                if (!(s instanceof Player p)) return true;
                if (a.length > 0 && a[0].equalsIgnoreCase("off")) plugin.newbie().off(p);
                else if (plugin.newbie().protectedNow(p)) plugin.send(p, "newbie-left", "time", Newbie.time(plugin.newbie().msLeft(p)));
                else plugin.send(p, "newbie-none");
            }
            case "pvp" -> {
                if (!(s instanceof Player p)) return true;
                plugin.pvpToggle().command(p, a);
            }
            default -> admin(s, a);
        }
        return true;
    }

    private void admin(CommandSender s, String[] a) {
        if (!s.hasPermission("gencombat.admin")) {
            say(s, "&#FF6B6B✘ Bạn không có quyền");
            return;
        }
        String sub = a.length == 0 ? "help" : a[0].toLowerCase(Locale.ROOT);
        switch (sub) {
            case "reload" -> {
                plugin.reloadAll();
                say(s, "&#7CFC9A✔ Đã tải lại config.yml, profiles.yml, regions.yml, messages.yml");
            }
            case "tag", "untag", "info" -> {
                Player t = a.length > 1 ? Bukkit.getPlayerExact(a[1]) : null;
                if (t == null) {
                    say(s, "&#FF6B6B✘ /gencombat " + sub + " <người online>" + (sub.equals("tag") ? " [giây]" : ""));
                    return;
                }
                if (sub.equals("tag")) {
                    int sec = a.length > 2 ? num(a[2], 15) : plugin.areas().at(t.getLocation()).profile().tagSeconds();
                    plugin.combat().tag(t, null, Math.max(1, sec));
                    say(s, "&#7CFC9A✔ " + t.getName() + " vào combat " + sec + " giây");
                } else if (sub.equals("untag")) {
                    plugin.combat().untag(t, true);
                    say(s, "&#7CFC9A✔ " + t.getName() + " đã hết combat");
                } else {
                    Areas.Area area = plugin.areas().at(t.getLocation());
                    say(s, "&#FFD166" + t.getName() + "&7: combat &f" + plugin.combat().secondsLeft(t) + "s&7, kẻ địch &f"
                            + plugin.combat().enemyName(t) + "&7, bảo vệ người mới &f"
                            + Newbie.time(plugin.newbie().msLeft(t)) + "&7, số lần thoát &f"
                            + plugin.combatLog().total(t.getUniqueId()));
                    say(s, "&7Đang đứng: &f" + area.source() + "&7, hồ sơ &f" + area.profile().id() + "&7, cờ &f" + area.flags());
                }
            }
            case "newbie" -> {
                Player t = a.length > 1 ? Bukkit.getPlayerExact(a[1]) : null;
                if (t == null || a.length < 3) {
                    say(s, "&#FF6B6B✘ /gencombat newbie <người online> <phút|0>");
                    return;
                }
                plugin.newbie().set(t, num(a[2], 0));
                say(s, "&#7CFC9A✔ Bảo vệ người mới của " + t.getName() + ": " + num(a[2], 0) + " phút");
            }
            case "region" -> region(s, a);
            default -> {
                say(s, "&#FFD166/gencombat tag|untag|info <người> &7- combat của 1 người");
                say(s, "&#FFD166/gencombat newbie <người> <phút|0> &7- bảo vệ người mới");
                say(s, "&#FFD166/gencombat region pos1|pos2|create <id>|delete <id>|list");
                say(s, "&#FFD166/gencombat region profile <id> <hồ sơ> | flag <id> <no-pvp|no-tag|safe-zone|tag-on-enter> <true|false> | priority <id> <số>");
                say(s, "&#FFD166/gencombat reload");
            }
        }
    }

    private void region(CommandSender s, String[] a) {
        String op = a.length > 1 ? a[1].toLowerCase(Locale.ROOT) : "list";
        Areas areas = plugin.areas();
        switch (op) {
            case "pos1", "pos2" -> {
                if (!(s instanceof Player p)) return;
                Location[] sel = selection.computeIfAbsent(p.getUniqueId(), k -> new Location[2]);
                sel[op.equals("pos1") ? 0 : 1] = p.getLocation().getBlock().getLocation();
                say(s, "&#7CFC9A✔ Đã đặt " + op + " tại " + p.getLocation().getBlockX() + " " + p.getLocation().getBlockY()
                        + " " + p.getLocation().getBlockZ());
            }
            case "create" -> {
                if (!(s instanceof Player p) || a.length < 3) {
                    say(s, "&#FF6B6B✘ /gencombat region create <id> (đặt pos1, pos2 trước)");
                    return;
                }
                Location[] sel = selection.get(p.getUniqueId());
                if (sel == null || sel[0] == null || sel[1] == null || sel[0].getWorld() != sel[1].getWorld()) {
                    say(s, "&#FF6B6B✘ Chưa đặt pos1 / pos2 (cùng world)");
                    return;
                }
                Areas.Region r = areas.create(a[2].toLowerCase(Locale.ROOT), sel[0], sel[1]);
                say(s, "&#7CFC9A✔ Đã tạo vùng " + r.describe());
            }
            case "delete" -> {
                if (a.length < 3) return;
                say(s, areas.delete(a[2]) ? "&#7CFC9A✔ Đã xoá vùng " + a[2] : "&#FF6B6B✘ Không có vùng " + a[2]);
            }
            case "profile", "flag", "priority" -> {
                Areas.Region r = a.length > 2 ? areas.region(a[2]) : null;
                if (r == null || a.length < 4) {
                    say(s, "&#FF6B6B✘ /gencombat region " + op + " <id> <giá trị>");
                    return;
                }
                switch (op) {
                    case "profile" -> r.profile = a[3].equals("-") ? "" : a[3];
                    case "priority" -> r.priority = num(a[3], 0);
                    default -> {
                        Areas.Flag f = Areas.Flag.of(a[3]);
                        if (f == null) {
                            say(s, "&#FF6B6B✘ Cờ: no-pvp, no-tag, safe-zone, tag-on-enter");
                            return;
                        }
                        boolean on = a.length < 5 || Boolean.parseBoolean(a[4]);
                        if (on) r.flags.add(f);
                        else r.flags.remove(f);
                    }
                }
                areas.save();
                say(s, "&#7CFC9A✔ " + r.describe());
            }
            default -> {
                if (areas.regions().isEmpty()) say(s, "&7Chưa có vùng nào");
                for (Areas.Region r : areas.regions()) say(s, "&f- " + r.describe());
                List<String> wg = areas.worldGuardRegions();
                if (!wg.isEmpty()) {
                    say(s, "&7Region WorldGuard (config.yml)" + (areas.worldGuardEnabled() ? "" : " &#FF6B6B- chưa cài WorldGuard") + "&7:");
                    for (String w : wg) say(s, "&f- " + w);
                }
            }
        }
    }

    @Override
    public List<String> onTabComplete(CommandSender s, Command command, String alias, String[] a) {
        List<String> out = new ArrayList<>();
        String name = command.getName().toLowerCase(Locale.ROOT);
        if (name.equals("newbie")) {
            if (a.length == 1) out.add("off");
        } else if (name.equals("pvp")) {
            if (a.length == 1) out.addAll(List.of("on", "off"));
        } else if (name.equals("gencombat") && s.hasPermission("gencombat.admin")) {
            if (a.length == 1) out.addAll(List.of("tag", "untag", "info", "newbie", "region", "reload"));
            else if (a.length == 2 && a[0].equalsIgnoreCase("region")) {
                out.addAll(List.of("pos1", "pos2", "create", "delete", "list", "profile", "flag", "priority"));
            } else if (a.length == 2) {
                Bukkit.getOnlinePlayers().forEach(p -> out.add(p.getName()));
            } else if (a.length == 3 && a[0].equalsIgnoreCase("region")) {
                plugin.areas().regions().forEach(r -> out.add(r.id()));
            } else if (a.length == 4 && a[0].equalsIgnoreCase("region") && a[1].equalsIgnoreCase("flag")) {
                out.addAll(List.of("no-pvp", "no-tag", "safe-zone", "tag-on-enter"));
            } else if (a.length == 4 && a[0].equalsIgnoreCase("region") && a[1].equalsIgnoreCase("profile")) {
                out.addAll(plugin.profileIds());
            }
        }
        String last = a.length == 0 ? "" : a[a.length - 1].toLowerCase(Locale.ROOT);
        out.removeIf(x -> !x.toLowerCase(Locale.ROOT).startsWith(last));
        return out;
    }
}
