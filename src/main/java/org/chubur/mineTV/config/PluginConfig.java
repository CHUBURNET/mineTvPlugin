package org.chubur.mineTV.config;

import java.util.Set;
import org.bukkit.Material;

/**
 * Immutable snapshot of {@code config.yml}. A new instance replaces the old one on {@code /mtv reload};
 * readers always go through {@code MineTVCore#config()} and never cache an instance for long.
 *
 * @param language                   language file name without extension, e.g. {@code en_US}; the fallback when a player's client language has no file
 * @param debug                      verbose logging
 * @param screenMaterials            materials a screen may consist of
 * @param wandMaterial               wand item material
 * @param wandRequireTag             only the tagged wand from {@code /mtv wand} works
 * @param maxWidth                   max screen width in blocks
 * @param maxHeight                  max screen height in blocks
 * @param defaultScreenLimit         fallback screen limit per player
 * @param maxRadius                  max audio radius
 * @param defaultRadius              audio radius of new screens
 * @param playlistImportLimit        max queue size per screen
 * @param trackingRange              tracking range in blocks
 * @param modDetectionTimeoutSeconds seconds to wait for {@code Hello}
 * @param localAutoplayFallback      LOCAL autoplay fallback
 * @param controlPerSecond           rate limit of {@code Control} packets per player
 * @param queueEditPerSecond         rate limit of {@code QueueEdit} packets per player
 * @param otherPerSecond             rate limit of {@code OpenMenuRequest} / {@code Report} packets per player
 * @param nonModded                  settings for players without the mod
 * @param database                   database settings (applied on restart only)
 * @param metricsEnabled             bStats enabled
 * @param metricsServiceId           bStats service id
 */
public record PluginConfig(
        String language,
        boolean debug,
        Set<Material> screenMaterials,
        Material wandMaterial,
        boolean wandRequireTag,
        int maxWidth,
        int maxHeight,
        int defaultScreenLimit,
        float maxRadius,
        float defaultRadius,
        int playlistImportLimit,
        int trackingRange,
        int modDetectionTimeoutSeconds,
        LocalAutoplayFallback localAutoplayFallback,
        int controlPerSecond,
        int queueEditPerSecond,
        int otherPerSecond,
        NonModded nonModded,
        Database database,
        boolean metricsEnabled,
        int metricsServiceId) {

    /**
     * The mod page that players without the mod (or with an incompatible one) are sent to. Fixed on
     * purpose: {@code nonModded.showDownloadLink} can hide the link but not point it elsewhere.
     */
    public static final String MOD_DOWNLOAD_URL = "https://www.curseforge.com/minecraft/mc-mods/minetv";

    /**
     * Settings for players without the mod.
     *
     * @param joinMessageEnabled    send the join message
     * @param showDownloadLink      include the download link
     * @param particlesEnabled      draw particle outlines
     * @param particleRange         max distance to a screen in blocks
     * @param particleIntervalTicks ticks between outlines
     * @param particleSpacing       distance between particles in blocks
     * @param particleColor         RGB colour
     * @param particleSize          dust size
     */
    public record NonModded(boolean joinMessageEnabled, boolean showDownloadLink,
                            boolean particlesEnabled, int particleRange, int particleIntervalTicks,
                            double particleSpacing, int particleColor, float particleSize) {
    }

    /**
     * Database settings.
     *
     * @param type        {@code sqlite} or {@code mysql}
     * @param sqliteFile  SQLite file name inside the plugin folder
     * @param host        MySQL/MariaDB host
     * @param port        port
     * @param name        database name
     * @param user        user
     * @param password    password
     * @param poolSize    max connections
     * @param tablePrefix table name prefix
     * @param properties  extra JDBC URL parameters
     */
    public record Database(String type, String sqliteFile, String host, int port, String name, String user,
                           String password, int poolSize, String tablePrefix, String properties) {

        /** @return whether MySQL/MariaDB is selected */
        public boolean isMysql() {
            return type.equalsIgnoreCase("mysql") || type.equalsIgnoreCase("mariadb");
        }
    }

    /**
     * Defaults that do not touch Bukkit registries; used by unit tests.
     *
     * @return a config with the documented default values and no materials
     */
    public static PluginConfig testDefaults() {
        return new PluginConfig("en_US", false, Set.of(), null, false, 50, 50, 3, 64f, 24f, 200, 128, 5,
                LocalAutoplayFallback.ALL_VIEWERS_ENDED, 10, 10, 20,
                new NonModded(true, true, true, 32, 20, 0.5, 0x00FFFF, 1f),
                new Database("sqlite", "data.db", "localhost", 3306, "minetv", "root", "", 4, "minetv_", ""),
                false, 0);
    }

    /** @return a copy with another LOCAL autoplay fallback */
    public PluginConfig withLocalAutoplayFallback(LocalAutoplayFallback fallback) {
        return new PluginConfig(language, debug, screenMaterials, wandMaterial, wandRequireTag, maxWidth, maxHeight,
                defaultScreenLimit, maxRadius, defaultRadius, playlistImportLimit, trackingRange,
                modDetectionTimeoutSeconds, fallback, controlPerSecond, queueEditPerSecond, otherPerSecond,
                nonModded, database, metricsEnabled, metricsServiceId);
    }

    /** @return a copy with another queue limit */
    public PluginConfig withPlaylistImportLimit(int limit) {
        return new PluginConfig(language, debug, screenMaterials, wandMaterial, wandRequireTag, maxWidth, maxHeight,
                defaultScreenLimit, maxRadius, defaultRadius, limit, trackingRange,
                modDetectionTimeoutSeconds, localAutoplayFallback, controlPerSecond, queueEditPerSecond,
                otherPerSecond, nonModded, database, metricsEnabled, metricsServiceId);
    }

    /** @return a copy with other rate limits (0 disables limiting) */
    public PluginConfig withRateLimits(int control, int queueEdit, int other) {
        return new PluginConfig(language, debug, screenMaterials, wandMaterial, wandRequireTag, maxWidth, maxHeight,
                defaultScreenLimit, maxRadius, defaultRadius, playlistImportLimit, trackingRange,
                modDetectionTimeoutSeconds, localAutoplayFallback, control, queueEdit, other, nonModded, database,
                metricsEnabled, metricsServiceId);
    }
}
