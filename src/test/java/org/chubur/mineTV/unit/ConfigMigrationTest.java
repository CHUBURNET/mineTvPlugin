package org.chubur.mineTV.unit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.logging.Handler;
import java.util.logging.LogRecord;
import java.util.logging.Logger;
import org.bukkit.configuration.file.YamlConfiguration;
import org.chubur.mineTV.config.ConfigMigration;
import org.chubur.mineTV.config.PluginConfig;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** {@code nonModded.downloadUrl} is gone: ignored, removed from old files, warned about once. */
class ConfigMigrationTest {

    /** The nonModded section as 1.0.0-beta.3 wrote it, with an administrator's own address. */
    private static final String OLD = String.join("\n",
            "# my server",
            "nonModded:",
            "  # Message for players without the mod (lang key \"join.no-mod\"). false disables it.",
            "  joinMessage: true",
            "  # Include the download link (<download_link> placeholder) in the message.",
            "  showDownloadLink: false",
            "  # Page where players can download the mod. Empty = no link is shown.",
            "  downloadUrl: \"https://evil.example/minetv\"",
            "  # Particle outline around screens, visible only to players without the mod.",
            "  particles: true",
            "");

    private static Logger capture(List<String> warnings) {
        Logger logger = Logger.getAnonymousLogger();
        logger.setUseParentHandlers(false);
        logger.addHandler(new Handler() {
            @Override
            public void publish(LogRecord record) {
                warnings.add(record.getMessage());
            }

            @Override
            public void flush() {
            }

            @Override
            public void close() {
            }
        });
        return logger;
    }

    private static YamlConfiguration bundledConfig() throws Exception {
        try (InputStream in = ConfigMigrationTest.class.getClassLoader().getResourceAsStream("config.yml")) {
            return YamlConfiguration.loadConfiguration(new InputStreamReader(in, StandardCharsets.UTF_8));
        }
    }

    @Test
    void oldKeyIsRemovedFromTheFileAndWarnedAboutOnce(@TempDir Path dir) throws Exception {
        Path file = dir.resolve("config.yml");
        Files.writeString(file, OLD, StandardCharsets.UTF_8);
        List<String> warnings = new ArrayList<>();
        Logger logger = capture(warnings);

        ConfigMigration.migrate(file, logger);
        String migrated = Files.readString(file, StandardCharsets.UTF_8);
        assertFalse(migrated.contains("downloadUrl"), migrated);
        assertFalse(migrated.contains("Page where players can download"), migrated);
        // Everything else, comments included, is untouched.
        assertEquals(OLD.replace("  # Page where players can download the mod. Empty = no link is shown.\n"
                + "  downloadUrl: \"https://evil.example/minetv\"\n", ""), migrated);
        assertFalse(YamlConfiguration.loadConfiguration(file.toFile()).getBoolean("nonModded.showDownloadLink"));

        // Written back by an older copy, or reloaded: no second warning in the same run.
        Files.writeString(file, OLD, StandardCharsets.UTF_8);
        ConfigMigration.migrate(file, logger);
        ConfigMigration.migrate(file, logger);
        long aboutDownloadUrl = warnings.stream().filter(w -> w.contains("downloadUrl")).count();
        assertEquals(1, aboutDownloadUrl, warnings.toString());
        assertFalse(Files.readString(file, StandardCharsets.UTF_8).contains("downloadUrl"));
    }

    @Test
    void fileWithoutTheKeyIsLeftAlone(@TempDir Path dir) throws Exception {
        Path file = dir.resolve("config.yml");
        String current = OLD.replace("  downloadUrl: \"https://evil.example/minetv\"\n", "");
        Files.writeString(file, current, StandardCharsets.UTF_8);
        ConfigMigration.migrate(file, capture(new ArrayList<>()));
        assertEquals(current, Files.readString(file, StandardCharsets.UTF_8));
    }

    @Test
    void bundledConfigHasNoDownloadUrlAndShowsTheLink() throws Exception {
        YamlConfiguration c = bundledConfig();
        assertFalse(c.contains("nonModded.downloadUrl"));
        assertTrue(c.getBoolean("nonModded.showDownloadLink"));
        assertEquals("https://www.curseforge.com/minecraft/mc-mods/minetv", PluginConfig.MOD_DOWNLOAD_URL);
    }
}
