package org.chubur.mineTV.unit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.bukkit.configuration.file.YamlConfiguration;
import org.chubur.mineTV.config.Messages;
import org.chubur.mineTV.config.Translations;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

/** Bundled language files: parity with English, and the choice of language per client locale. */
class TranslationsTest {

    /** Every tag start, e.g. {@code <white}, {@code </white}, {@code <hover:show_text:'}, {@code <x}. */
    private static final Pattern TAG = Pattern.compile("<[^<>]*");

    static Stream<String> translations() {
        return Translations.BUNDLED.stream().filter(t -> !t.equals(Translations.ENGLISH));
    }

    static Stream<String> languages() {
        return Translations.BUNDLED.stream();
    }

    private static YamlConfiguration bundled(String tag) {
        return Translations.bundled(name -> TranslationsTest.class.getClassLoader().getResourceAsStream(name), tag);
    }

    private static Set<String> leafKeys(YamlConfiguration yaml) {
        Set<String> keys = new TreeSet<>();
        for (String key : yaml.getKeys(true)) {
            if (!yaml.isConfigurationSection(key)) {
                keys.add(key);
            }
        }
        return keys;
    }

    private static List<String> tags(String value) {
        List<String> out = new ArrayList<>();
        Matcher m = TAG.matcher(value);
        while (m.find()) {
            out.add(m.group());
        }
        out.sort(null);
        return out;
    }

    private static Translations all(String defaultLanguage) {
        Map<String, YamlConfiguration> files = new LinkedHashMap<>();
        for (String tag : Translations.BUNDLED) {
            files.put(tag, bundled(tag));
        }
        return Translations.of(files, TranslationsTest::bundled, defaultLanguage, null);
    }

    @ParameterizedTest
    @MethodSource("translations")
    void sameKeysAsEnglish(String language) {
        YamlConfiguration yaml = bundled(language);
        assertNotNull(yaml, language);
        assertEquals(leafKeys(bundled(Translations.ENGLISH)), leafKeys(yaml), language);
    }

    /** Placeholders and MiniMessage markup survive translation: the same tags, the same number of times. */
    @ParameterizedTest
    @MethodSource("translations")
    void samePlaceholdersAndTagsAsEnglish(String language) {
        YamlConfiguration english = bundled(Translations.ENGLISH);
        YamlConfiguration yaml = bundled(language);
        List<String> mismatches = new ArrayList<>();
        for (String key : leafKeys(english)) {
            String value = yaml.getString(key);
            if (value == null) {
                continue; // reported by sameKeysAsEnglish
            }
            List<String> expected = tags(english.getString(key));
            List<String> actual = tags(value);
            if (!expected.equals(actual)) {
                mismatches.add(key + ": expected " + expected + " but was " + actual);
            }
        }
        assertTrue(mismatches.isEmpty(), language + "\n" + String.join("\n", mismatches));
    }

    @ParameterizedTest
    @MethodSource("languages")
    void everyMessageRendersToVisibleText(String language) {
        YamlConfiguration yaml = bundled(language);
        Messages messages = Messages.of(yaml);
        for (String key : leafKeys(yaml)) {
            String plain = PlainTextComponentSerializer.plainText().serialize(messages.get(key));
            assertFalse(plain.isBlank(), language + ": " + key);
            assertFalse(plain.contains("<prefix>"), language + ": " + key + " left <prefix> unresolved");
        }
    }

    @Test
    void exactLocaleWins() {
        Translations t = all("en_US");
        for (String tag : Translations.BUNDLED) {
            String[] parts = tag.split("_");
            Messages m = t.of(Locale.of(parts[0], parts[1]));
            assertEquals(bundled(tag).getString("cmd.prev"), m.raw("cmd.prev"), tag);
        }
    }

    @Test
    void sameLanguageInAnotherCountry() {
        Translations t = all("en_US");
        assertSame(t.of(Locale.of("pt", "BR")), t.of(Locale.of("pt", "PT")));
        assertSame(t.of(Locale.of("zh", "CN")), t.of(Locale.of("zh", "TW")));
        assertSame(t.of(Locale.of("es", "ES")), t.of(Locale.of("es", "MX")));
        assertSame(t.of(Locale.of("de", "DE")), t.of(Locale.of("de", "AT")));
        assertSame(t.of(Locale.of("en", "US")), t.of(Locale.of("en", "GB")));
        assertSame(t.of(Locale.of("fr", "FR")), t.of(Locale.of("fr")));
    }

    @Test
    void unknownLanguageFallsBackToConfigLanguage() {
        Translations t = all("ru_RU");
        assertSame(t.of(Locale.of("ru", "RU")), t.of(Locale.of("ko", "KR")));
        assertSame(t.of(Locale.of("ru", "RU")), t.defaults());
        assertSame(t.defaults(), t.of((Locale) null));
        assertEquals("ru_RU", t.defaultLanguage());
    }

    @Test
    void englishIsTheDefaultAndTheLastResort() {
        Translations missing = all("xx_XX");
        assertEquals(Translations.ENGLISH, missing.defaultLanguage());
        assertSame(missing.of(Locale.of("en", "US")), missing.of(Locale.of("ko", "KR")));

        // Only an old copy of one language on disk: English is still loaded.
        Translations onlyRussian = Translations.of(Map.of("ru_RU", bundled("ru_RU")), TranslationsTest::bundled,
                "en_US", null);
        assertEquals(bundled("en_US").getString("cmd.prev"), onlyRussian.of(Locale.of("ko")).raw("cmd.prev"));
    }

    @Test
    void missingKeyFallsBackToTheSameLanguageThenEnglish() {
        YamlConfiguration old = new YamlConfiguration();
        old.set("cmd.paused", "<prefix> custom");
        Translations t = Translations.of(Map.of("de_DE", old), TranslationsTest::bundled, "de_DE", null);
        Messages de = t.of(Locale.of("de", "DE"));
        assertEquals("<prefix> custom", de.raw("cmd.paused"));
        assertEquals(bundled("de_DE").getString("cmd.prev"), de.raw("cmd.prev"));

        YamlConfiguration custom = new YamlConfiguration();
        Translations k = Translations.of(Map.of("ko_KR", custom), TranslationsTest::bundled, "ko_KR", null);
        assertEquals(bundled("en_US").getString("cmd.prev"), k.of(Locale.of("ko", "KR")).raw("cmd.prev"));
    }

    @Test
    void configDefaultsToEnglish() throws Exception {
        try (var in = TranslationsTest.class.getClassLoader().getResourceAsStream("config.yml")) {
            assertNotNull(in);
            YamlConfiguration config = YamlConfiguration.loadConfiguration(
                    new java.io.InputStreamReader(in, java.nio.charset.StandardCharsets.UTF_8));
            assertEquals("en_US", config.getString("language"));
        }
    }
}
