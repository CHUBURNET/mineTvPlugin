package org.chubur.mineTV.screen;

import org.bukkit.Bukkit;
import org.bukkit.NamespacedKey;
import org.bukkit.World;

/** Conversion between Bukkit worlds and protocol dimension keys ({@code minecraft:overworld}). */
public final class Worlds {

    private Worlds() {
    }

    /** @return the dimension key of a world */
    public static String key(World world) {
        return world.getKey().asString();
    }

    /** @return the world of a dimension key, or {@code null} if not loaded */
    public static World world(String key) {
        NamespacedKey nk = NamespacedKey.fromString(key);
        return nk == null ? null : Bukkit.getWorld(nk);
    }
}
