package org.chubur.mineTV.tracking;

import org.bukkit.Color;
import org.bukkit.Location;
import org.bukkit.Particle;
import org.bukkit.entity.Player;
import org.chubur.mineTV.config.PluginConfig;
import org.chubur.mineTV.screen.Cuboid;
import org.chubur.mineTV.screen.Screen;
import org.chubur.mineTV.screen.ScreenRegistry;
import org.chubur.mineTV.screen.Worlds;

/**
 * Draws a dust outline of the picture side of nearby screens for one player without the mod,
 * using the player-targeted {@code spawnParticle} so nobody else receives the packets.
 */
public final class ParticleOutline {

    /** Upper bound of particles per player per outline run. */
    static final int MAX_PARTICLES = 4096;
    private static final double OFFSET = 0.06;

    private ParticleOutline() {
    }

    /**
     * Draws the outlines (call on the player's own thread).
     *
     * @param player   player
     * @param registry screens
     * @param config   config
     */
    public static void draw(Player player, ScreenRegistry registry, PluginConfig config) {
        PluginConfig.NonModded nm = config.nonModded();
        Location loc = player.getLocation();
        String world = Worlds.key(loc.getWorld());
        double range = nm.particleRange();
        Particle.DustOptions dust = new Particle.DustOptions(Color.fromRGB(nm.particleColor()), nm.particleSize());
        int[] budget = {MAX_PARTICLES};
        for (Screen screen : registry.all()) {
            if (!screen.world().equals(world)
                    || screen.bounds().distanceSquared(loc.getX(), loc.getY(), loc.getZ()) > range * range) {
                continue;
            }
            drawScreen(player, screen, nm.particleSpacing(), dust, budget);
            if (budget[0] <= 0) {
                return;
            }
        }
    }

    private static void drawScreen(Player player, Screen screen, double spacing, Particle.DustOptions dust,
                                   int[] budget) {
        Cuboid b = screen.bounds();
        double x0 = b.minX();
        double x1 = b.maxX() + 1;
        double y0 = b.minY();
        double y1 = b.maxY() + 1;
        double z0 = b.minZ();
        double z1 = b.maxZ() + 1;
        switch (screen.facing()) {
            case UP -> rect(player, 'y', y1 + OFFSET, x0, x1, z0, z1, spacing, dust, budget);
            case DOWN -> rect(player, 'y', y0 - OFFSET, x0, x1, z0, z1, spacing, dust, budget);
            case SOUTH -> rect(player, 'z', z1 + OFFSET, x0, x1, y0, y1, spacing, dust, budget);
            case NORTH -> rect(player, 'z', z0 - OFFSET, x0, x1, y0, y1, spacing, dust, budget);
            case EAST -> rect(player, 'x', x1 + OFFSET, z0, z1, y0, y1, spacing, dust, budget);
            case WEST -> rect(player, 'x', x0 - OFFSET, z0, z1, y0, y1, spacing, dust, budget);
        }
    }

    /** Draws the border of a rectangle lying in the plane {@code axis = plane}, spanned by (u, v). */
    private static void rect(Player p, char axis, double plane, double u0, double u1, double v0, double v1,
                             double spacing, Particle.DustOptions dust, int[] budget) {
        line(p, axis, plane, u0, v0, u1, v0, spacing, dust, budget);
        line(p, axis, plane, u0, v1, u1, v1, spacing, dust, budget);
        line(p, axis, plane, u0, v0, u0, v1, spacing, dust, budget);
        line(p, axis, plane, u1, v0, u1, v1, spacing, dust, budget);
    }

    private static void line(Player p, char axis, double plane, double ua, double va, double ub, double vb,
                             double spacing, Particle.DustOptions dust, int[] budget) {
        double length = Math.hypot(ub - ua, vb - va);
        int steps = Math.max(1, (int) Math.round(length / spacing));
        for (int i = 0; i <= steps && budget[0] > 0; i++) {
            double t = (double) i / steps;
            double u = ua + (ub - ua) * t;
            double v = va + (vb - va) * t;
            double x;
            double y;
            double z;
            switch (axis) {
                case 'x' -> {
                    x = plane;
                    z = u;
                    y = v;
                }
                case 'y' -> {
                    y = plane;
                    x = u;
                    z = v;
                }
                default -> {
                    z = plane;
                    x = u;
                    y = v;
                }
            }
            p.spawnParticle(Particle.DUST, x, y, z, 1, 0, 0, 0, 0, dust);
            budget[0]--;
        }
    }
}
