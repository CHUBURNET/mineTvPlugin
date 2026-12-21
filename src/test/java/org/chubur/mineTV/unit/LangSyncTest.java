package org.chubur.mineTV.unit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Function;
import java.util.logging.Handler;
import java.util.logging.Level;
import java.util.logging.LogRecord;
import java.util.logging.Logger;
import org.bukkit.configuration.file.YamlConfiguration;
import org.chubur.mineTV.config.LangSync;
import org.chubur.mineTV.config.Translations;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Server copies of the bundled language files follow new versions without losing the admin's edits. */
class LangSyncTest {

    private static final Function<String, InputStream> RESOURCES =
            name -> LangSyncTest.class.getClassLoader().getResourceAsStream(name);

    private static YamlConfiguration yaml(String text) {
        YamlConfiguration y = new YamlConfiguration();
        try {
            y.loadFromString(text);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
        return y;
    }

    private static YamlConfiguration resource(String name) throws Exception {
        try (InputStream in = RESOURCES.apply(name)) {
            return YamlConfiguration.loadConfiguration(new InputStreamReader(in, StandardCharsets.UTF_8));
        }
    }

    private static Logger capture(List<LogRecord> records) {
        Logger logger = Logger.getAnonymousLogger();
        logger.setUseParentHandlers(false);
        logger.addHandler(new Handler() {
            @Override
            public void publish(LogRecord record) {
                records.add(record);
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

    @Test
    void untouchedLinesFollowTheNewVersionEditedLinesStay() {
        YamlConfiguration snapshot = yaml("a: old A\nb: old B\nc: old C\n");
        YamlConfiguration bundled = yaml("a: new A\nb: new B\nc: old C\nd: new D\nsection:\n  e: new E\n");
        YamlConfiguration copy = yaml("a: old A\nb: my B\nc: old C\nextra: mine\n");

        LangSync.Result r = LangSync.sync(copy, bundled, snapshot, null);

        assertEquals("new A", copy.getString("a"), "not edited: updated");
        assertEquals("my B", copy.getString("b"), "edited by the admin: kept");
        assertEquals("old C", copy.getString("c"), "unchanged in the new version");
        assertEquals("new D", copy.getString("d"), "missing: added");
        assertEquals("new E", copy.getString("section.e"), "missing nested key: added");
        assertEquals("mine", copy.getString("extra"), "the admin's own keys stay");
        assertEquals(new LangSync.Result(2, 1), r);
    }

    @Test
    void withoutSnapshotAnyReleasedTextCountsAsUntouched() {
        YamlConfiguration history = yaml("a:\n- first A\n- second A\nb:\n- old B\n");
        YamlConfiguration bundled = yaml("a: new A\nb: new B\n");
        YamlConfiguration copy = yaml("a: first A\nb: my B\n");
        LangSync.Result r = LangSync.sync(copy, bundled, null, history);
        assertEquals("new A", copy.getString("a"));
        assertEquals("my B", copy.getString("b"));
        assertEquals(new LangSync.Result(0, 1), r);

        // No snapshot and no history: only missing keys are added.
        YamlConfiguration bare = yaml("a: first A\n");
        assertEquals(new LangSync.Result(1, 0), LangSync.sync(bare, bundled, null, null));
        assertEquals("first A", bare.getString("a"));
    }

    @Test
    void freshFolderGetsCopiesAndSnapshotsAndNoLogLine(@TempDir Path dir) throws Exception {
        List<LogRecord> log = new ArrayList<>();
        LangSync.Result r = Translations.syncCopies(dir, RESOURCES, capture(log));
        assertEquals(new LangSync.Result(0, 0), r);
        for (String tag : Translations.BUNDLED) {
            byte[] bundled;
            try (InputStream in = RESOURCES.apply("lang/" + tag + ".yml")) {
                bundled = in.readAllBytes();
            }
            assertTrue(java.util.Arrays.equals(bundled, Files.readAllBytes(dir.resolve(tag + ".yml"))), tag);
            assertTrue(java.util.Arrays.equals(bundled, Files.readAllBytes(dir.resolve(".bundled/" + tag + ".yml"))));
        }
        assertTrue(log.isEmpty(), log.toString());
    }

    /** A copy written by an older release (no snapshot yet), partly edited by the admin. */
    @Test
    void copyFromAnOlderReleaseIsUpdatedOnceAndKeepsTheAdminsLines(@TempDir Path dir) throws Exception {
        YamlConfiguration current = resource("lang/en_US.yml");
        YamlConfiguration history = resource("lang-history/en_US.yml");
        String oldHelp = history.getStringList("cmd.help").stream()
                .filter(h -> !h.equals(current.getString("cmd.help"))).findFirst().orElseThrow();
        String oldPrev = history.getStringList("cmd.prev").stream()
                .filter(h -> !h.equals(current.getString("cmd.prev"))).findFirst().orElseThrow();

        YamlConfiguration old = resource("lang/en_US.yml");
        old.set("cmd.help", oldHelp);                       // as an older release bundled it
        old.set("cmd.prev", oldPrev);
        old.set("cmd.multiple-videos", null);               // added later
        old.set("playback", null);
        old.set("cmd.paused", "<prefix> <green>Paused, enjoy the break!");   // the admin's wording
        Files.writeString(dir.resolve("en_US.yml"), old.saveToString(), StandardCharsets.UTF_8);

        List<LogRecord> log = new ArrayList<>();
        LangSync.Result r = Translations.syncCopies(dir, RESOURCES, capture(log));

        YamlConfiguration synced = YamlConfiguration.loadConfiguration(dir.resolve("en_US.yml").toFile());
        assertEquals(current.getString("cmd.help"), synced.getString("cmd.help"), "multi-line text survives the save");
        assertEquals(current.getString("cmd.prev"), synced.getString("cmd.prev"));
        assertEquals(current.getString("cmd.multiple-videos"), synced.getString("cmd.multiple-videos"));
        assertEquals(current.getString("playback.reasons.private"), synced.getString("playback.reasons.private"));
        assertEquals("<prefix> <green>Paused, enjoy the break!", synced.getString("cmd.paused"));
        assertTrue(r.added() > 0 && r.updated() == 2, r.toString());

        assertEquals(1, log.size(), "one log line");
        assertEquals(Level.INFO, log.getFirst().getLevel());
        assertTrue(log.getFirst().getMessage().contains(r.added() + " key(s) added, 2 text(s) updated"),
                log.getFirst().getMessage());
        assertTrue(Files.exists(dir.resolve(".bundled/en_US.yml")));

        // Next start: nothing left to do, nothing logged, the admin's line still there.
        log.clear();
        assertEquals(new LangSync.Result(0, 0), Translations.syncCopies(dir, RESOURCES, capture(log)));
        assertTrue(log.isEmpty());
        assertEquals("<prefix> <green>Paused, enjoy the break!",
                YamlConfiguration.loadConfiguration(dir.resolve("en_US.yml").toFile()).getString("cmd.paused"));
    }

    /** After an upgrade, lines equal to the previous snapshot follow the new bundled text. */
    @Test
    void snapshotDecidesAfterTheFirstSync(@TempDir Path dir) throws Exception {
        Translations.syncCopies(dir, RESOURCES, null);
        // Pretend the previous version bundled another cmd.played and the copy still has it.
        Path snapshot = dir.resolve(".bundled/de_DE.yml");
        YamlConfiguration previous = YamlConfiguration.loadConfiguration(snapshot.toFile());
        previous.set("cmd.played", "<prefix> <green>Läuft (alt).");
        Files.writeString(snapshot, previous.saveToString(), StandardCharsets.UTF_8);
        YamlConfiguration copy = YamlConfiguration.loadConfiguration(dir.resolve("de_DE.yml").toFile());
        copy.set("cmd.played", "<prefix> <green>Läuft (alt).");
        copy.set("cmd.paused", "<prefix> <green>Meine Pause.");
        Files.writeString(dir.resolve("de_DE.yml"), copy.saveToString(), StandardCharsets.UTF_8);

        assertEquals(new LangSync.Result(0, 1), Translations.syncCopies(dir, RESOURCES, null));
        YamlConfiguration synced = YamlConfiguration.loadConfiguration(dir.resolve("de_DE.yml").toFile());
        assertEquals(resource("lang/de_DE.yml").getString("cmd.played"), synced.getString("cmd.played"));
        assertEquals("<prefix> <green>Meine Pause.", synced.getString("cmd.paused"));
        assertNotEquals(previous.getString("cmd.played"), synced.getString("cmd.played"));
    }

    @Test
    void historyCoversEveryBundledLanguage() throws Exception {
        for (String tag : Translations.BUNDLED) {
            YamlConfiguration history = resource("lang-history/" + tag + ".yml");
            assertFalse(history.getStringList("cmd.played").isEmpty(), tag);
        }
    }
}
