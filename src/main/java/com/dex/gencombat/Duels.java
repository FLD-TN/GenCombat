package com.dex.gencombat;

import org.bukkit.entity.Player;
import org.bukkit.metadata.MetadataValue;

/**
 * GenDuel marks the two players of a match with metadata {@code genpvp-duel} = match id. They agreed to fight: no
 * PvP rule (spawn, peace, /pvp off, new player protection) stops it, and leaving the game mid-duel is no combat log
 * (GenDuel gives the loss and their things back).
 */
public final class Duels {

    public static final String META = "genpvp-duel";

    private Duels() {
    }

    public static boolean inDuel(Player p) {
        return p != null && p.hasMetadata(META);
    }

    /** Both players in the same duel. */
    public static boolean pair(Player a, Player b) {
        String ma = id(a);
        return ma != null && ma.equals(id(b));
    }

    private static String id(Player p) {
        if (p == null) return null;
        for (MetadataValue v : p.getMetadata(META)) {
            String s = v.asString();
            if (s != null && !s.isEmpty()) return s;
        }
        return null;
    }
}
