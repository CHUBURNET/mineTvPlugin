package org.chubur.mineTV.metrics;

import java.io.File;
import java.io.IOException;
import java.util.UUID;
import java.util.logging.Level;
import org.bstats.MetricsBase;
import org.bstats.charts.SimplePie;
import org.bstats.charts.SingleLineChart;
import org.bstats.json.JsonObjectBuilder;
import org.bukkit.configuration.file.YamlConfiguration;
import org.chubur.mineTV.MineTV;

/**
 * Opt-in bStats metrics built on {@code bstats-base} so that data collection is handed to the
 * global region scheduler instead of {@code BukkitScheduler} (which Folia does not support).
 * Respects the server-wide {@code plugins/bStats/config.yml} opt-out.
 */
public final class Metrics {

    private final MetricsBase base;

    private Metrics(MetricsBase base) {
        this.base = base;
    }

    /**
     * Starts metrics if enabled in the config and globally.
     *
     * @param plugin plugin
     * @return metrics or {@code null} when disabled
     */
    public static Metrics start(MineTV plugin) {
        if (!plugin.core().config().metricsEnabled()) {
            return null;
        }
        int serviceId = plugin.core().config().metricsServiceId();
        if (serviceId <= 0) {
            plugin.getLogger().warning("metrics.enabled is true but metrics.serviceId is not set; bStats disabled");
            return null;
        }
        File folder = new File(plugin.getDataFolder().getParentFile(), "bStats");
        File file = new File(folder, "config.yml");
        YamlConfiguration config = YamlConfiguration.loadConfiguration(file);
        if (!config.isSet("serverUuid")) {
            config.addDefault("enabled", true);
            config.addDefault("serverUuid", UUID.randomUUID().toString());
            config.addDefault("logFailedRequests", false);
            config.addDefault("logSentData", false);
            config.addDefault("logResponseStatusText", false);
            config.options().copyDefaults(true);
            try {
                config.save(file);
            } catch (IOException e) {
                plugin.getLogger().log(Level.FINE, "Cannot write bStats config", e);
            }
        }
        boolean enabled = config.getBoolean("enabled", true);
        MetricsBase base = new MetricsBase("bukkit", config.getString("serverUuid"), serviceId, enabled,
                builder -> appendPlatformData(plugin, builder),
                builder -> builder.appendField("pluginVersion", plugin.getPluginMeta().getVersion()),
                task -> plugin.scheduler().global(task),
                plugin::isEnabled,
                (message, error) -> plugin.getLogger().log(Level.WARNING, message, error),
                message -> plugin.getLogger().log(Level.INFO, message),
                config.getBoolean("logFailedRequests", false),
                config.getBoolean("logSentData", false),
                config.getBoolean("logResponseStatusText", false),
                false);
        base.addCustomChart(new SingleLineChart("screens", () -> plugin.core().registry().size()));
        base.addCustomChart(new SimplePie("database", () -> plugin.core().config().database().isMysql()
                ? "mysql" : "sqlite"));
        return new Metrics(base);
    }

    private static void appendPlatformData(MineTV plugin, JsonObjectBuilder builder) {
        builder.appendField("playerAmount", plugin.getServer().getOnlinePlayers().size());
        builder.appendField("onlineMode", plugin.getServer().getOnlineMode() ? 1 : 0);
        builder.appendField("bukkitVersion", plugin.getServer().getVersion());
        builder.appendField("bukkitName", plugin.getServer().getName());
        builder.appendField("javaVersion", System.getProperty("java.version"));
        builder.appendField("osName", System.getProperty("os.name"));
        builder.appendField("osArch", System.getProperty("os.arch"));
        builder.appendField("osVersion", System.getProperty("os.version"));
        builder.appendField("coreCount", Runtime.getRuntime().availableProcessors());
    }

    /** Stops submitting. */
    public void shutdown() {
        base.shutdown();
    }
}
