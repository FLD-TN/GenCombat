package com.dex.gencombat;

import org.bukkit.Bukkit;
import org.bukkit.Location;

import java.util.Locale;

/** GenEvents zones (only loaded when GenEvents is enabled). */
final class EventsHook {

    /** Id of the GenEvents zone of that type at the place, null when none. */
    String zoneAt(Location l, String type) {
        try {
            var p = (com.dex.genevents.GenEventsPlugin) Bukkit.getPluginManager().getPlugin("GenEvents");
            if (p == null || !p.isEnabled()) return null;
            var t = com.dex.genevents.zone.Zones.Type.valueOf(type.toUpperCase(Locale.ROOT));
            var z = p.zones().at(l, t);
            return z == null ? null : z.id();
        } catch (IllegalArgumentException | LinkageError | ClassCastException ex) {
            return null;
        }
    }

    /** An event is running on this zone (KOTH, Bang Hội Chiến...). */
    boolean running(String zoneId) {
        try {
            var p = (com.dex.genevents.GenEventsPlugin) Bukkit.getPluginManager().getPlugin("GenEvents");
            return p != null && p.isEnabled() && p.events().running().containsKey(zoneId);
        } catch (LinkageError | ClassCastException ex) {
            return false;
        }
    }
}
