package com.dex.gencombat;

import org.bukkit.Material;
import org.bukkit.configuration.file.YamlConfiguration;
import org.junit.jupiter.api.Test;

import java.util.Map;
import java.util.logging.Logger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ProfileTest {

    private static YamlConfiguration yaml(String s) throws Exception {
        YamlConfiguration y = new YamlConfiguration();
        y.loadFromString(s);
        return y;
    }

    private static final String BUNDLED = """
            profiles:
              default:
                always:
                  pvp: true
                  item-cooldowns:
                    FIREWORK_ROCKET: 30
                  potion-cooldown: 120
                combat:
                  tag-seconds: 15
                  no-elytra: true
                  item-cooldowns:
                    ENDER_PEARL: 15
            """;

    @Test
    void jarDefaultsFillWhatTheServerFileLacks() throws Exception {
        var server = yaml("profiles:\n  default:\n    combat:\n      tag-seconds: 20\n");
        Map<String, Profile> p = Profile.load(server, yaml(BUNDLED), Logger.getAnonymousLogger());
        Profile d = p.get("default");
        assertEquals(20, d.tagSeconds());
        assertEquals(30, d.always().itemCooldowns().get(Material.FIREWORK_ROCKET));
        assertEquals(120, d.always().potionCooldown());
        assertEquals(15, d.itemCooldowns().get(Material.ENDER_PEARL));
    }

    @Test
    void oldFlatKeysCountAsCombat() throws Exception {
        var server = yaml("profiles:\n  default:\n    tag-seconds: 25\n    no-elytra: false\n");
        Profile d = Profile.load(server, yaml(BUNDLED), Logger.getAnonymousLogger()).get("default");
        assertEquals(25, d.tagSeconds());
        assertFalse(d.noElytra());
    }

    @Test
    void extendsOverridesOnlyWhatItWrites() throws Exception {
        var server = yaml("""
                profiles:
                  default:
                    always:
                      elytra-cooldown: 5
                  outpost:
                    extends: default
                    always:
                      pvp: false
                      item-cooldowns:
                        FIREWORK_ROCKET: 60
                """);
        Profile o = Profile.load(server, yaml(BUNDLED), Logger.getAnonymousLogger()).get("outpost");
        assertFalse(o.always().pvp());
        assertEquals(60, o.always().itemCooldowns().get(Material.FIREWORK_ROCKET));
        assertEquals(5, o.always().elytraCooldown());
        assertEquals(15, o.tagSeconds());
        assertTrue(o.noElytra());
    }

    @Test
    void lungeCooldownFromTheJarWhenTheServerFileHasNone() throws Exception {
        String bundled = BUNDLED.replace("      potion-cooldown: 120\n", "      potion-cooldown: 120\n      lunge-cooldown: 5\n");
        var server = yaml("profiles:\n  default:\n    always:\n      pvp: true\n  outpost:\n    extends: default\n");
        Map<String, Profile> p = Profile.load(server, yaml(bundled), Logger.getAnonymousLogger());
        assertEquals(5, p.get("default").always().lungeCooldown());
        assertEquals(5, p.get("outpost").always().lungeCooldown());
        assertEquals(0, p.get("default").combatLungeCooldown());
    }

    @Test
    void whitelistMode() throws Exception {
        var server = yaml("profiles:\n  default:\n    combat:\n      commands:\n        mode: WHITELIST\n        list: [msg]\n");
        Profile d = Profile.load(server, yaml(BUNDLED), Logger.getAnonymousLogger()).get("default");
        assertFalse(d.blocksCommand("msg"));
        assertTrue(d.blocksCommand("spawn"));
    }
}
