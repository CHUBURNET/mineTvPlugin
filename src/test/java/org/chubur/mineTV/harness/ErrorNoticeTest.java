package org.chubur.mineTV.harness;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.bukkit.configuration.file.YamlConfiguration;
import org.chubur.mineTV.config.Messages;
import org.chubur.mineTV.playback.PlaybackEngine;
import org.chubur.mineTV.protocol.data.QueueItem;
import org.chubur.mineTV.protocol.packet.C2SPacket;
import org.chubur.mineTV.protocol.type.SourceType;
import org.chubur.mineTV.screen.Screen;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

/** The chat notice to viewers when a failed video is skipped or stops the screen. */
class ErrorNoticeTest {

    private static final UUID NIL = new UUID(0, 0);

    /** Every reason the mod can put in front of an ERROR report (its {@code minetv.error.*} keys). */
    private static final List<String> MOD_REASONS = List.of("resolve_failed", "age_restricted", "private",
            "region_blocked", "members_only", "unavailable", "not_live", "bot_check", "nothing_playable",
            "subscribers_only", "unsupported_codec");

    private record Notice(UUID item, String message, Set<UUID> viewers, boolean skipping) {
    }

    private static List<QueueItem> items(String... urls) {
        List<QueueItem> list = new ArrayList<>();
        for (String u : urls) {
            list.add(new QueueItem(NIL, u, SourceType.UNKNOWN, "", 60_000, NIL));
        }
        return list;
    }

    private static List<Notice> listen(FakeServer server) {
        List<Notice> notices = new ArrayList<>();
        server.core().engine().onError((screen, item, message, viewers, skipping) ->
                notices.add(new Notice(item.itemId(), message, Set.copyOf(viewers), skipping)));
        return notices;
    }

    @Test
    void skippedVideoIsAnnouncedToEveryViewer() {
        FakeServer server = new FakeServer();
        FakeClient owner = server.joinModded("Owner", 0, 64, 0);
        FakeClient viewer = server.joinModded("Viewer", 1, 64, 0);
        Screen s = server.createWall(owner);
        List<Notice> notices = listen(server);
        owner.send(C2SPacket.QueueEdit.add(s.id(), -1, items("https://a.com/1", "https://a.com/2")));
        UUID first = s.currentItem();

        owner.send(C2SPacket.Report.error(s.id(), first, "[minetv.error.private] Video unavailable"));
        assertEquals(1, notices.size());
        Notice n = notices.getFirst();
        assertEquals(first, n.item());
        assertTrue(n.skipping());
        assertEquals("[minetv.error.private] Video unavailable", n.message());
        assertEquals(Set.of(owner.uuid(), viewer.uuid()), n.viewers());

        // The same failure reported again while the screen waits to skip: no second notice.
        viewer.send(C2SPacket.Report.error(s.id(), first, "[minetv.error.private] Video unavailable"));
        assertEquals(1, notices.size());
    }

    @Test
    void stoppedScreenIsAnnouncedAsStopped() {
        FakeServer server = new FakeServer();
        FakeClient owner = server.joinModded("Owner", 0, 64, 0);
        Screen s = server.createWall(owner);
        List<Notice> notices = listen(server);
        owner.send(C2SPacket.QueueEdit.add(s.id(), -1, items("https://a.com/only")));
        owner.send(C2SPacket.Report.error(s.id(), s.currentItem(), "403"));
        assertEquals(1, notices.size());
        assertFalse(notices.getFirst().skipping(), "LoopMode.NONE, last item: the queue ends");
    }

    @Test
    void failedSingleItemWithLoopAllIsAnnouncedAsStopped() {
        FakeServer server = new FakeServer();
        FakeClient owner = server.joinModded("Owner", 0, 64, 0);
        Screen s = server.createWall(owner);
        server.core().screens().setLoop(org.chubur.mineTV.core.Actor.CONSOLE, s,
                org.chubur.mineTV.protocol.type.LoopMode.ALL);
        List<Notice> notices = listen(server);
        owner.send(C2SPacket.QueueEdit.add(s.id(), -1, items("https://a.com/only")));
        owner.send(C2SPacket.Report.error(s.id(), s.currentItem(), "403"));
        assertFalse(notices.getFirst().skipping(), "LoopMode.ALL with one item: stops instead of retrying");
    }

    @Test
    void minorityReportIsNotAnnounced() {
        FakeServer server = new FakeServer();
        FakeClient owner = server.joinModded("Owner", 0, 64, 0);
        FakeClient a = server.joinModded("A", 1, 64, 0);
        server.joinModded("B", 2, 64, 0);
        Screen s = server.createWall(owner);
        List<Notice> notices = listen(server);
        owner.send(C2SPacket.QueueEdit.add(s.id(), -1, items("https://a.com/1", "https://a.com/2")));
        a.send(C2SPacket.Report.error(s.id(), s.currentItem(), "[minetv.error.region_blocked] x"));
        assertTrue(notices.isEmpty(), "1 of 3 viewers, not the owner: the screen keeps playing");
    }

    @Test
    void reportedKeyIsReadFromTheModPrefix() {
        assertEquals("minetv.error.private", PlaybackEngine.reportedKey("[minetv.error.private] Video unavailable"));
        assertEquals("minetv.error.not_live", PlaybackEngine.reportedKey("[minetv.error.not_live]"));
        assertNull(PlaybackEngine.reportedKey("HTTP 403"));
        assertNull(PlaybackEngine.reportedKey("see [minetv.error.private]"), "only at the start");
        assertNull(PlaybackEngine.reportedKey("[minetv.error.Private] x"));
        assertNull(PlaybackEngine.reportedKey(""));
        assertNull(PlaybackEngine.reportedKey(null));
    }

    static List<String> languages() {
        return org.chubur.mineTV.config.Translations.BUNDLED;
    }

    private static Messages messages(String language) throws Exception {
        try (InputStream in = ErrorNoticeTest.class.getResourceAsStream("/lang/" + language + ".yml")) {
            return Messages.of(YamlConfiguration.loadConfiguration(new InputStreamReader(in, StandardCharsets.UTF_8)));
        }
    }

    /** Each player reads the reason in their own language; unknown reasons fall back to a generic text. */
    @ParameterizedTest
    @MethodSource("languages")
    void reasonsAreTranslated(String language) throws Exception {
        Messages m = messages(language);
        PlainTextComponentSerializer plain = PlainTextComponentSerializer.plainText();
        String unknown = plain.serialize(m.get("playback.reasons.unknown"));
        for (String reason : MOD_REASONS) {
            String text = plain.serialize(m.playbackError("minetv.error." + reason));
            assertEquals(plain.serialize(m.get("playback.reasons." + reason)), text, reason);
            assertFalse(text.isBlank() || text.startsWith("playback."), language + ": " + reason);
        }
        assertEquals(unknown, plain.serialize(m.playbackError(null)));
        assertEquals(unknown, plain.serialize(m.playbackError("minetv.error.something_new")));

        String skipped = plain.serialize(m.get("playback.skipped", Messages.text("title", "Clip <b>"),
                Messages.component("reason", m.playbackError("minetv.error.private"))));
        assertTrue(skipped.contains("Clip <b>"), skipped);
        assertTrue(skipped.contains(plain.serialize(m.get("playback.reasons.private"))), skipped);
        String stopped = plain.serialize(m.get("playback.stopped", Messages.text("title", "Clip"),
                Messages.component("reason", m.playbackError(null))));
        assertTrue(stopped.contains("Clip") && stopped.contains(unknown), stopped);
        assertFalse(skipped.equals(stopped));
    }
}
