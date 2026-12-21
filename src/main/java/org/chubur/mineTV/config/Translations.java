package org.chubur.mineTV.config;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.logging.Logger;
import org.bukkit.command.CommandSender;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;

/**
 * Every loaded language, and the choice of language per recipient: each player gets the language
 * of their client ({@link Player#locale()}); a locale without a file of its own falls back to
 * another country of the same language, then to {@code language} from the config, then to
 * {@code en_US}. The console uses the config language.
 *
 * <p>Inside one language, a key missing from the server's file falls back to the bundled file of
 * that language, then to the bundled {@code en_US}.
 */
public final class Translations {

    /** English: the default language, and the source of every other translation. */
    public static final String ENGLISH = "en_US";

    /**
     * Bundled languages. For a language spoken in several countries the bundled one listed here is
     * the one used for the other countries (pt_PT gets pt_BR, zh_TW gets zh_CN, es_MX gets es_ES).
     */
    public static final List<String> BUNDLED = List.of("en_US", "ru_RU", "uk_UA", "de_DE", "fr_FR", "es_ES",
            "pt_BR", "pl_PL", "zh_CN", "ja_JP");

    private final Map<String, Messages> byTag;
    private final Map<String, Messages> byLanguage;
    private final Messages fallback;
    private final String fallbackTag;

    private Translations(Map<String, Messages> byTag, String fallbackTag) {
        this.byTag = Collections.unmodifiableMap(byTag);
        Map<String, Messages> languages = new LinkedHashMap<>();
        // Bundled languages first, so they win for "the same language, another country".
        for (String tag : BUNDLED) {
            Messages m = byTag.get(normalize(tag));
            if (m != null) {
                languages.putIfAbsent(language(tag), m);
            }
        }
        byTag.forEach((tag, m) -> languages.putIfAbsent(language(tag), m));
        this.byLanguage = Collections.unmodifiableMap(languages);
        this.fallbackTag = fallbackTag;
        this.fallback = byTag.get(normalize(fallbackTag));
    }

    /**
     * Builds the catalogue from language files.
     *
     * @param files           language tag (e.g. {@code de_DE}) → file contents, as on the server
     * @param bundled         bundled file of a language tag, or {@code null} if there is none
     * @param defaultLanguage {@code language} from the config
     * @param logger          logger for warnings, may be {@code null}
     * @return the catalogue
     */
    public static Translations of(Map<String, YamlConfiguration> files,
                                  Function<String, YamlConfiguration> bundled, String defaultLanguage,
                                  Logger logger) {
        YamlConfiguration english = bundled.apply(ENGLISH);
        Map<String, Messages> byTag = new LinkedHashMap<>();
        for (Map.Entry<String, YamlConfiguration> e : files.entrySet()) {
            String tag = e.getKey();
            YamlConfiguration yaml = e.getValue();
            String link = yaml.getString(Messages.DOWNLOAD_LINK);
            if (link != null && link.contains(Messages.BROKEN_DOWNLOAD_CLICK)) {
                // Copied by an older version: the link would not open. Fall back to the bundled text.
                if (logger != null) {
                    logger.warning("lang/" + tag + ".yml: " + Messages.DOWNLOAD_LINK + " uses "
                            + "<click:open_url:'<url>'>, which cannot open the link; using the bundled text. "
                            + "Use <download_click>...</download_click>.");
                }
                yaml.set(Messages.DOWNLOAD_LINK, null);
            }
            YamlConfiguration same = bundled.apply(tag);
            if (same != null && english != null && !tag.equalsIgnoreCase(ENGLISH)) {
                same.setDefaults(english);
            }
            YamlConfiguration defaults = same != null ? same : english;
            if (defaults != null) {
                yaml.setDefaults(defaults);
            }
            byTag.put(normalize(tag), Messages.of(yaml));
        }
        if (!byTag.containsKey(normalize(ENGLISH)) && english != null) {
            byTag.put(normalize(ENGLISH), Messages.of(english));
        }
        String fallback = defaultLanguage;
        if (fallback == null || !byTag.containsKey(normalize(fallback))) {
            if (logger != null) {
                logger.warning("Language file lang/" + defaultLanguage + ".yml not found, using " + ENGLISH);
            }
            fallback = ENGLISH;
        }
        return new Translations(byTag, fallback);
    }

    /**
     * Loads every {@code lang/*.yml} of the data folder, copying the bundled ones there first
     * (existing files are never overwritten).
     *
     * @param plugin          plugin
     * @param defaultLanguage {@code language} from the config
     * @param logger          logger
     * @return the catalogue
     */
    public static Translations load(Plugin plugin, String defaultLanguage, Logger logger) {
        File dir = new File(plugin.getDataFolder(), "lang");
        syncCopies(dir.toPath(), plugin::getResource, logger);
        Map<String, YamlConfiguration> files = new LinkedHashMap<>();
        File[] found = dir.listFiles((d, name) -> name.endsWith(".yml"));
        if (found != null) {
            Arrays.sort(found);
            for (File f : found) {
                String tag = f.getName().substring(0, f.getName().length() - ".yml".length());
                files.put(tag, YamlConfiguration.loadConfiguration(f));
            }
        }
        return of(files, tag -> bundled(plugin::getResource, tag), defaultLanguage, logger);
    }

    /**
     * Brings the server's copies of the bundled languages up to date ({@link LangSync}): a missing copy
     * is written from the jar, an existing one gets the keys it lacks and the new texts of the lines
     * the administrator did not edit. Afterwards each bundled file is kept as the snapshot
     * {@code .bundled/<tag>.yml} that the next version compares against. One log line reports the
     * counts when anything changed.
     *
     * @param dir       the {@code lang} folder
     * @param resources resource lookup ({@code Plugin::getResource} or a class loader)
     * @param logger    logger
     * @return the total counts
     */
    public static LangSync.Result syncCopies(Path dir, Function<String, InputStream> resources, Logger logger) {
        int added = 0;
        int updated = 0;
        List<String> changedFiles = new ArrayList<>();
        Path snapshots = dir.resolve(".bundled");
        for (String tag : BUNDLED) {
            byte[] bundledBytes = read(resources, "lang/" + tag + ".yml");
            if (bundledBytes == null) {
                continue;
            }
            Path copyFile = dir.resolve(tag + ".yml");
            Path snapshotFile = snapshots.resolve(tag + ".yml");
            try {
                Files.createDirectories(snapshots);
                if (!Files.exists(copyFile)) {
                    Files.write(copyFile, bundledBytes);
                } else {
                    YamlConfiguration copy = YamlConfiguration.loadConfiguration(copyFile.toFile());
                    YamlConfiguration snapshot = Files.exists(snapshotFile)
                            ? YamlConfiguration.loadConfiguration(snapshotFile.toFile()) : null;
                    byte[] history = snapshot == null ? read(resources, "lang-history/" + tag + ".yml") : null;
                    LangSync.Result r = LangSync.sync(copy, parse(bundledBytes), snapshot,
                            history == null ? null : parse(history));
                    if (r.changed()) {
                        Files.writeString(copyFile, copy.saveToString(), StandardCharsets.UTF_8);
                        added += r.added();
                        updated += r.updated();
                        changedFiles.add(tag + ".yml");
                    }
                }
                Files.write(snapshotFile, bundledBytes);
            } catch (IOException e) {
                if (logger != null) {
                    logger.warning("lang/" + tag + ".yml could not be updated: " + e.getMessage());
                }
            }
        }
        if (logger != null && !changedFiles.isEmpty()) {
            logger.info("Language files updated: " + added + " key(s) added, " + updated + " text(s) updated in "
                    + String.join(", ", changedFiles) + "; lines you edited were kept.");
        }
        return new LangSync.Result(added, updated);
    }

    private static byte[] read(Function<String, InputStream> resources, String name) {
        try (InputStream in = resources.apply(name)) {
            return in == null ? null : in.readAllBytes();
        } catch (IOException e) {
            return null;
        }
    }

    private static YamlConfiguration parse(byte[] bytes) {
        return YamlConfiguration.loadConfiguration(new InputStreamReader(
                new java.io.ByteArrayInputStream(bytes), StandardCharsets.UTF_8));
    }

    /**
     * Reads a bundled language file.
     *
     * @param resources resource lookup ({@code Plugin::getResource} or a class loader)
     * @param tag       language tag
     * @return the file, or {@code null} when that language is not bundled
     */
    public static YamlConfiguration bundled(Function<String, InputStream> resources, String tag) {
        String name = BUNDLED.stream().filter(b -> b.equalsIgnoreCase(tag)).findFirst().orElse(null);
        if (name == null) {
            return null;
        }
        try (InputStream in = resources.apply("lang/" + name + ".yml")) {
            if (in == null) {
                return null;
            }
            return YamlConfiguration.loadConfiguration(new InputStreamReader(in, StandardCharsets.UTF_8));
        } catch (IOException e) {
            return null;
        }
    }

    /**
     * @param locale a client locale, e.g. {@code de_DE}; {@code null} = the default language
     * @return the messages for it: exact match, the same language in another country, the config
     *         language, English
     */
    public Messages of(Locale locale) {
        if (locale == null) {
            return fallback;
        }
        Messages exact = byTag.get(normalize(locale.getLanguage() + "_" + locale.getCountry()));
        if (exact != null) {
            return exact;
        }
        Messages sameLanguage = byLanguage.get(locale.getLanguage().toLowerCase(Locale.ROOT));
        return sameLanguage != null ? sameLanguage : fallback;
    }

    /**
     * @param sender recipient
     * @return the messages in the language of a player's client; the config language for the console
     */
    public Messages of(CommandSender sender) {
        return sender instanceof Player player ? of(player.locale()) : fallback;
    }

    /** @return the messages in the config language (console, logs) */
    public Messages defaults() {
        return fallback;
    }

    /** @return the language used when a locale has no file (the config language, or {@code en_US}) */
    public String defaultLanguage() {
        return fallbackTag;
    }

    /** @return the loaded language tags, lowercase */
    public Set<String> languages() {
        return byTag.keySet();
    }

    private static String normalize(String tag) {
        return tag.replace('-', '_').toLowerCase(Locale.ROOT);
    }

    private static String language(String tag) {
        String n = normalize(tag);
        int i = n.indexOf('_');
        return i < 0 ? n : n.substring(0, i);
    }
}
