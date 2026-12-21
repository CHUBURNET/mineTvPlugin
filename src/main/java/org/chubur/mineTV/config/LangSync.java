package org.chubur.mineTV.config;

import java.util.List;
import org.bukkit.configuration.file.YamlConfiguration;

/**
 * Keeps a server's copy of a bundled language file ({@code plugins/MineTV/lang/<tag>.yml}) up to date
 * without losing the administrator's edits:
 *
 * <ul>
 *   <li>a key the copy lacks is added with the bundled text;</li>
 *   <li>a line equal to the bundled text the copy was last synced from (the snapshot in
 *       {@code lang/.bundled/<tag>.yml}) was not edited by the administrator and gets the new text;</li>
 *   <li>a copy made before snapshots existed is compared with every text that released versions
 *       bundled ({@code lang-history/<tag>.yml}, generated from the git tags);</li>
 *   <li>any other line is the administrator's and stays as it is.</li>
 * </ul>
 */
public final class LangSync {

    /**
     * What a sync changed.
     *
     * @param added   keys added to the copy
     * @param updated untouched lines replaced by the new bundled text
     */
    public record Result(int added, int updated) {

        /** @return whether the copy changed */
        public boolean changed() {
            return added > 0 || updated > 0;
        }
    }

    private LangSync() {
    }

    /**
     * Updates {@code copy} in place.
     *
     * @param copy     the server's copy
     * @param bundled  the language file in this jar
     * @param snapshot the bundled file the copy was last synced from, or {@code null} if unknown
     * @param history  every text released versions bundled for this language (key → texts), or
     *                 {@code null}; used only without a snapshot
     * @return the counts
     */
    public static Result sync(YamlConfiguration copy, YamlConfiguration bundled, YamlConfiguration snapshot,
                              YamlConfiguration history) {
        int added = 0;
        int updated = 0;
        for (String key : bundled.getKeys(true)) {
            if (bundled.isConfigurationSection(key)) {
                continue;
            }
            String text = bundled.getString(key);
            if (text == null) {
                continue;
            }
            if (!copy.isSet(key) || copy.isConfigurationSection(key)) {
                if (!copy.isConfigurationSection(key)) {
                    copy.set(key, text);
                    added++;
                }
                continue;
            }
            String current = copy.getString(key);
            if (current == null || current.equals(text)) {
                continue;
            }
            if (untouched(key, current, snapshot, history)) {
                copy.set(key, text);
                updated++;
            }
        }
        return new Result(added, updated);
    }

    private static boolean untouched(String key, String current, YamlConfiguration snapshot,
                                     YamlConfiguration history) {
        if (snapshot != null) {
            return current.equals(snapshot.getString(key));
        }
        if (history == null) {
            return false;
        }
        List<String> past = history.getStringList(key);
        return past.contains(current);
    }
}
