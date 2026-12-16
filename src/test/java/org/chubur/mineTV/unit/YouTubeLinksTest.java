package org.chubur.mineTV.unit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.bukkit.configuration.file.YamlConfiguration;
import org.chubur.mineTV.config.Messages;
import org.chubur.mineTV.protocol.type.SourceType;
import org.chubur.mineTV.source.SourceDetector;
import org.chubur.mineTV.source.YouTubeLinks;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** Playlist links in {@code /mtv url} and {@code /mtv queue add}. */
class YouTubeLinksTest {

    @ParameterizedTest
    @ValueSource(strings = {
        "https://www.youtube.com/playlist?list=PL123",
        "https://youtube.com/playlist?list=PL123&si=abc",
        "https://m.youtube.com/playlist?list=PL123",
        "https://music.youtube.com/playlist?list=OLAK5",
        "https://www.youtube.com/watch?list=PL123",
        "https://www.youtube.com/watch?list=PL123&index=3",
        "https://www.youtube.com/watch?v=&list=PL123",
        "https://youtu.be/?list=PL123",
        "  https://www.youtube.com/playlist?list=PL123  ",
    })
    void playlistWithoutVideoIsRefused(String url) {
        assertTrue(YouTubeLinks.isPlaylistOnly(url), url);
    }

    @ParameterizedTest
    @ValueSource(strings = {
        "https://www.youtube.com/watch?v=dQw4w9WgXcQ",
        "https://www.youtube.com/watch?v=dQw4w9WgXcQ&list=PL123",
        "https://www.youtube.com/watch?list=PL123&v=dQw4w9WgXcQ",
        "https://youtu.be/dQw4w9WgXcQ?list=PL123",
        "https://www.youtube.com/playlist",
        "https://example.com/playlist?list=PL123",
        "https://example.com/watch?list=PL123",
        "not a url",
    })
    void otherLinksAreNotPlaylists(String url) {
        assertFalse(YouTubeLinks.isPlaylistOnly(url), url);
    }

    @Test
    void videoWithPlaylistBecomesOneVideo() {
        assertEquals("https://www.youtube.com/watch?v=X1",
                YouTubeLinks.withoutPlaylist("https://www.youtube.com/watch?v=X1&list=PL123"));
        assertEquals("https://www.youtube.com/watch?v=X1",
                YouTubeLinks.withoutPlaylist("https://www.youtube.com/watch?list=PL123&v=X1&index=4"));
        assertEquals("https://www.youtube.com/watch?v=X1&t=42",
                YouTubeLinks.withoutPlaylist("https://www.youtube.com/watch?v=X1&list=PL123&t=42"));
        assertEquals("https://youtu.be/X1?t=42",
                YouTubeLinks.withoutPlaylist("https://youtu.be/X1?list=PL123&t=42"));
        assertEquals("https://music.youtube.com/watch?v=X1#frag",
                YouTubeLinks.withoutPlaylist("https://music.youtube.com/watch?v=X1&list=RD1#frag"));
        // Still detected as a single YouTube video.
        assertEquals(SourceType.YOUTUBE,
                SourceDetector.detect(YouTubeLinks.withoutPlaylist("https://www.youtube.com/watch?v=X1&list=PL1")));
    }

    @Test
    void otherLinksAreKeptAsIs() {
        for (String url : new String[] {
            "https://www.youtube.com/watch?v=X1",
            "https://www.youtube.com/watch?v=X1&t=42",
            "https://example.com/watch?v=X1&list=PL123",
            "https://cdn.example.com/a.m3u8?list=1",
        }) {
            assertEquals(url, YouTubeLinks.withoutPlaylist(url));
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"ru_RU", "en_US"})
    void refusalMessageExistsInBothLanguages(String language) throws Exception {
        YamlConfiguration yaml;
        try (InputStream in = getClass().getResourceAsStream("/lang/" + language + ".yml")) {
            assertNotNull(in);
            yaml = YamlConfiguration.loadConfiguration(new InputStreamReader(in, StandardCharsets.UTF_8));
        }
        assertTrue(yaml.isString("cmd.playlist-via-mod"), language);
        String text = PlainTextComponentSerializer.plainText()
                .serialize(Messages.of(yaml).get("cmd.playlist-via-mod"));
        assertTrue(text.contains("Shift"), text);
        if (language.equals("ru_RU")) {
            assertTrue(text.endsWith("Плейлисты импортируются через меню мода (Shift+ПКМ по экрану)."), text);
        }
    }
}
