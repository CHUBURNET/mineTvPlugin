package org.chubur.mineTV.config;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.logging.Logger;
import java.util.regex.Pattern;

/**
 * Removes settings that older versions wrote to {@code config.yml} and that are no longer used.
 * The file is edited line by line, so the administrator's comments and formatting stay as they are.
 */
public final class ConfigMigration {

    /** The comment the bundled config put above {@code nonModded.downloadUrl}. */
    static final String DOWNLOAD_URL_COMMENT = "# Page where players can download the mod. Empty = no link is shown.";

    /** {@code downloadUrl:} indented under a section (only {@code nonModded} ever had it). */
    private static final Pattern DOWNLOAD_URL = Pattern.compile("^\\s+downloadUrl\\s*:.*$");

    private static boolean warned;

    private ConfigMigration() {
    }

    /**
     * Drops {@code nonModded.downloadUrl} from the file, warning once per server run.
     *
     * @param file   {@code config.yml}
     * @param logger logger
     */
    public static void migrate(Path file, Logger logger) {
        if (!Files.isRegularFile(file)) {
            return;
        }
        try {
            String text = Files.readString(file, StandardCharsets.UTF_8);
            String migrated = removeDownloadUrl(text);
            if (migrated.equals(text)) {
                return;
            }
            warnOnce(logger, "config.yml: nonModded.downloadUrl is no longer used (the mod download link is "
                    + "fixed: " + PluginConfig.MOD_DOWNLOAD_URL + "); removed it from the file. "
                    + "nonModded.showDownloadLink still hides the link.");
            Files.writeString(file, migrated, StandardCharsets.UTF_8);
        } catch (IOException e) {
            warnOnce(logger, "config.yml: nonModded.downloadUrl is no longer used and is ignored; "
                    + "could not remove it from the file: " + e.getMessage());
        }
    }

    /**
     * @param text contents of {@code config.yml}
     * @return the same text without the {@code downloadUrl} line and the bundled comment above it
     */
    static String removeDownloadUrl(String text) {
        String newline = text.contains("\r\n") ? "\r\n" : "\n";
        String[] lines = text.split("\r?\n", -1);
        List<String> out = new ArrayList<>(lines.length);
        for (String line : lines) {
            if (DOWNLOAD_URL.matcher(line).matches()) {
                if (!out.isEmpty() && out.getLast().strip().equals(DOWNLOAD_URL_COMMENT)) {
                    out.removeLast();
                }
                continue;
            }
            out.add(line);
        }
        return out.size() == lines.length ? text : String.join(newline, out);
    }

    private static synchronized void warnOnce(Logger logger, String message) {
        if (!warned) {
            warned = true;
            logger.warning(message);
        }
    }
}
