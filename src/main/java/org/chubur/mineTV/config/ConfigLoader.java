package org.chubur.mineTV.config;

import java.util.EnumSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.logging.Logger;
import org.bukkit.Material;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.FileConfiguration;

/** Reads {@code config.yml} into an immutable {@link PluginConfig}, clamping invalid values with warnings. */
public final class ConfigLoader {

    private ConfigLoader() {
    }

    /**
     * @param c      loaded configuration (with defaults from the jar)
     * @param logger logger for warnings
     * @return config snapshot
     */
    public static PluginConfig load(FileConfiguration c, Logger logger) {
        Set<Material> materials = EnumSet.noneOf(Material.class);
        List<String> names = c.getStringList("screen.materials");
        for (String name : names) {
            Material m = Material.matchMaterial(name);
            if (m == null || !m.isBlock()) {
                logger.warning("config.yml: screen.materials: '" + name + "' is not a block, ignored");
            } else {
                materials.add(m);
            }
        }
        if (materials.isEmpty()) {
            logger.warning("config.yml: screen.materials is empty, using BLACK_CONCRETE");
            materials.add(Material.BLACK_CONCRETE);
        }
        Material wand = Material.matchMaterial(c.getString("wand.material", "DIAMOND_AXE"));
        if (wand == null || !wand.isItem() || wand.isAir()) {
            logger.warning("config.yml: wand.material is not an item, using DIAMOND_AXE");
            wand = Material.DIAMOND_AXE;
        }
        LocalAutoplayFallback fallback;
        try {
            fallback = LocalAutoplayFallback.valueOf(c.getString("network.localAutoplayFallback",
                    "ALL_VIEWERS_ENDED").toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            logger.warning("config.yml: unknown network.localAutoplayFallback, using ALL_VIEWERS_ENDED");
            fallback = LocalAutoplayFallback.ALL_VIEWERS_ENDED;
        }
        float maxRadius = (float) clamp(c.getDouble("screen.maxRadius", 64), 1, 512, "screen.maxRadius", logger);
        float defaultRadius = (float) clamp(c.getDouble("screen.defaultRadius", 24), 1, maxRadius,
                "screen.defaultRadius", logger);

        String downloadUrl = c.getString("nonModded.downloadUrl", "").trim();
        if (!downloadUrl.isEmpty()) {
            try {
                java.net.URI uri = new java.net.URI(downloadUrl);
                if (!"http".equalsIgnoreCase(uri.getScheme()) && !"https".equalsIgnoreCase(uri.getScheme())) {
                    throw new java.net.URISyntaxException(downloadUrl, "not http(s)");
                }
            } catch (java.net.URISyntaxException e) {
                logger.warning("config.yml: nonModded.downloadUrl is not a valid http(s) URL; "
                        + "the download link will not be clickable");
            }
        }
        PluginConfig.NonModded nonModded = new PluginConfig.NonModded(
                c.getBoolean("nonModded.joinMessage", true),
                c.getBoolean("nonModded.showDownloadLink", true),
                downloadUrl,
                c.getBoolean("nonModded.particles", true),
                (int) clamp(c.getInt("nonModded.particleRange", 32), 1, 256, "nonModded.particleRange", logger),
                (int) clamp(c.getInt("nonModded.particleIntervalTicks", 20), 5, 1200,
                        "nonModded.particleIntervalTicks", logger),
                clamp(c.getDouble("nonModded.particleSpacing", 0.5), 0.1, 16, "nonModded.particleSpacing", logger),
                parseColor(c.getString("nonModded.particleColor", "#00E5FF"), logger),
                (float) clamp(c.getDouble("nonModded.particleSize", 1.0), 0.01, 4.0, "nonModded.particleSize",
                        logger));

        ConfigurationSection db = c.getConfigurationSection("database");
        PluginConfig.Database database = new PluginConfig.Database(
                db == null ? "sqlite" : db.getString("type", "sqlite"),
                db == null ? "data.db" : db.getString("sqliteFile", "data.db"),
                db == null ? "localhost" : db.getString("host", "localhost"),
                db == null ? 3306 : db.getInt("port", 3306),
                db == null ? "minetv" : db.getString("name", "minetv"),
                db == null ? "minetv" : db.getString("user", "minetv"),
                db == null ? "" : db.getString("password", ""),
                db == null ? 4 : Math.max(1, db.getInt("poolSize", 4)),
                db == null ? "minetv_" : sanitizePrefix(db.getString("tablePrefix", "minetv_")),
                db == null ? "" : db.getString("properties", ""));

        return new PluginConfig(
                c.getString("language", "en_US"),
                c.getBoolean("debug", false),
                Set.copyOf(materials),
                wand,
                c.getBoolean("wand.requireTag", false),
                (int) clamp(c.getInt("screen.maxWidth", 50), 1, 512, "screen.maxWidth", logger),
                (int) clamp(c.getInt("screen.maxHeight", 50), 1, 512, "screen.maxHeight", logger),
                (int) clamp(c.getInt("screen.defaultScreenLimit", 3), 0, 100_000, "screen.defaultScreenLimit",
                        logger),
                maxRadius,
                defaultRadius,
                (int) clamp(c.getInt("screen.playlistImportLimit", 200), 1, 10_000, "screen.playlistImportLimit",
                        logger),
                (int) clamp(c.getInt("network.trackingRange", 128), 8, 1024, "network.trackingRange", logger),
                (int) clamp(c.getInt("network.modDetectionTimeoutSeconds", 5), 1, 120,
                        "network.modDetectionTimeoutSeconds", logger),
                fallback,
                Math.max(0, c.getInt("network.rateLimits.control", 10)),
                Math.max(0, c.getInt("network.rateLimits.queueEdit", 10)),
                Math.max(0, c.getInt("network.rateLimits.other", 20)),
                nonModded,
                database,
                c.getBoolean("metrics.enabled", false),
                c.getInt("metrics.serviceId", 0));
    }

    private static double clamp(double value, double min, double max, String key, Logger logger) {
        if (value < min || value > max || Double.isNaN(value)) {
            double fixed = Double.isNaN(value) ? min : Math.max(min, Math.min(max, value));
            logger.warning("config.yml: " + key + " = " + value + " is out of range [" + min + ", " + max
                    + "], using " + fixed);
            return fixed;
        }
        return value;
    }

    private static int parseColor(String text, Logger logger) {
        String hex = text.startsWith("#") ? text.substring(1) : text;
        try {
            return Integer.parseInt(hex, 16) & 0xFFFFFF;
        } catch (NumberFormatException e) {
            logger.warning("config.yml: nonModded.particleColor '" + text + "' is not #RRGGBB, using #00E5FF");
            return 0x00E5FF;
        }
    }

    private static String sanitizePrefix(String prefix) {
        return prefix.replaceAll("[^A-Za-z0-9_]", "");
    }
}
