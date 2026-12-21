package org.chubur.mineTV.unit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.bukkit.configuration.file.YamlConfiguration;
import org.chubur.mineTV.config.Messages;
import org.chubur.mineTV.config.Translations;
import org.chubur.mineTV.protocol.type.SourceType;
import org.chubur.mineTV.source.SourceDetector;
import org.chubur.mineTV.source.YouTubeLinks;
import org.chubur.mineTV.source.YouTubeLinks.Kind;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

/**
 * YouTube links that stand for several videos, in {@code /mtv url} and {@code /mtv queue add}. The
 * cases live in {@code youtube-links.tsv}, shared byte for byte with the mod's built-in server.
 */
class YouTubeLinksTest {

    static List<Arguments> cases() throws Exception {
        List<Arguments> out = new ArrayList<>();
        try (InputStream in = YouTubeLinksTest.class.getClassLoader().getResourceAsStream("youtube-links.tsv")) {
            assertNotNull(in, "youtube-links.tsv");
            BufferedReader reader = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8));
            String line;
            while ((line = reader.readLine()) != null) {
                if (line.isBlank() || line.startsWith("#")) {
                    continue;
                }
                String[] cols = line.split("\t", -1);
                Kind kind = Kind.valueOf(cols[0]);
                String cleaned = kind == Kind.OTHER ? cols[2] : null;
                out.add(Arguments.of(kind, cols[1], cleaned));
            }
        }
        return out;
    }

    @ParameterizedTest(name = "{0} {1}")
    @MethodSource("cases")
    void sharedCases(Kind expected, String url, String cleaned) {
        assertEquals(expected, YouTubeLinks.classify(url), url);
        if (expected == Kind.OTHER) {
            assertEquals(cleaned, YouTubeLinks.withoutPlaylist(url), url);
        }
    }

    @Test
    void everyKindIsCovered() throws Exception {
        Set<Kind> seen = EnumSet.noneOf(Kind.class);
        for (Arguments a : cases()) {
            seen.add((Kind) a.get()[0]);
        }
        assertEquals(EnumSet.allOf(Kind.class), seen);
    }

    @Test
    void cleanedVideoIsStillAYouTubeVideo() {
        assertEquals(SourceType.YOUTUBE,
                SourceDetector.detect(YouTubeLinks.withoutPlaylist("https://www.youtube.com/watch?v=X1&list=PL1")));
    }

    static List<String> languages() {
        return Translations.BUNDLED;
    }

    @ParameterizedTest
    @MethodSource("languages")
    void refusalMessagesExistInEveryLanguage(String language) throws Exception {
        YamlConfiguration yaml;
        try (InputStream in = getClass().getResourceAsStream("/lang/" + language + ".yml")) {
            assertNotNull(in);
            yaml = YamlConfiguration.loadConfiguration(new InputStreamReader(in, StandardCharsets.UTF_8));
        }
        PlainTextComponentSerializer plain = PlainTextComponentSerializer.plainText();
        String playlist = plain.serialize(Messages.of(yaml).get("cmd.playlist-via-mod"));
        // The key combination is named, in the language's own key names (Shift, Maj, Mayús...).
        assertTrue(playlist.contains("+"), playlist);
        String multiple = plain.serialize(Messages.of(yaml).get("cmd.multiple-videos"));
        assertFalse(multiple.isBlank() || multiple.contains("cmd.multiple-videos"), multiple);
        if (language.equals("ru_RU")) {
            assertTrue(playlist.endsWith("Плейлисты импортируются через меню мода (Shift+ПКМ по экрану)."), playlist);
        }
    }
}
