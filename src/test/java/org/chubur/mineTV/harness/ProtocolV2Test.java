package org.chubur.mineTV.harness;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.chubur.mineTV.command.SettingValues;
import org.chubur.mineTV.core.Actor;
import org.chubur.mineTV.core.ReasonKeys;
import org.chubur.mineTV.protocol.Bits;
import org.chubur.mineTV.protocol.data.PlaybackState;
import org.chubur.mineTV.protocol.data.QueueItem;
import org.chubur.mineTV.protocol.packet.C2SPacket;
import org.chubur.mineTV.protocol.packet.S2CPacket;
import org.chubur.mineTV.protocol.type.ControlAction;
import org.chubur.mineTV.protocol.type.Facing;
import org.chubur.mineTV.protocol.type.LoopMode;
import org.chubur.mineTV.protocol.type.PlayState;
import org.chubur.mineTV.protocol.type.PlaybackMode;
import org.chubur.mineTV.protocol.type.SourceType;
import org.chubur.mineTV.screen.Cuboid;
import org.chubur.mineTV.screen.FacingResolver;
import org.chubur.mineTV.screen.Screen;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;

/** PROTOCOL.md §11 (changes in v2), one test per rule. */
class ProtocolV2Test {

    private static final UUID NIL = new UUID(0, 0);

    private static List<QueueItem> items(long duration, String... urls) {
        List<QueueItem> list = new ArrayList<>();
        for (String u : urls) {
            list.add(new QueueItem(NIL, u, SourceType.UNKNOWN, "", duration, NIL));
        }
        return list;
    }

    private static List<QueueItem> five() {
        return items(60_000, "https://a.com/0", "https://a.com/1", "https://a.com/2", "https://a.com/3",
                "https://a.com/4");
    }

    private static List<String> urls(Screen s) {
        return s.queue().stream().map(QueueItem::url).toList();
    }

    private static String current(Screen s) {
        QueueItem item = s.currentQueueItem();
        return item == null ? null : item.url();
    }

    private static void loop(FakeServer server, Screen s, LoopMode loop) {
        server.core().screens().setLoop(Actor.CONSOLE, s, loop);
    }

    private static PlaybackState lastPlayback(FakeClient c) {
        return c.last(S2CPacket.Playback.class).state();
    }

    // ================================================================ §11.1 rotation

    /** Yaw: 0 = south, 90 = west, 180 = north, -90 = east. */
    @ParameterizedTest(name = "{0} looking {1} -> {3}")
    @CsvSource({
        // floor: top goes N -> E -> S -> W
        "UP,   north, 180,  0",
        "UP,   east,  -90,  1",
        "UP,   south, 0,    2",
        "UP,   west,  90,   3",
        // ceiling, seen from below (mirrored): N -> W -> S -> E
        "DOWN, north, 180,  0",
        "DOWN, west,  90,   1",
        "DOWN, south, 0,    2",
        "DOWN, east,  -90,  3",
    })
    void defaultRotationOfHorizontalScreensFollowsTheCreatorsLook(Facing facing, String look, float yaw,
                                                                  int expected) {
        assertEquals(expected, FacingResolver.defaultRotation(facing, yaw));
        // Rounded to the nearest compass direction, either way round and in any yaw range.
        assertEquals(expected, FacingResolver.defaultRotation(facing, yaw + 40));
        assertEquals(expected, FacingResolver.defaultRotation(facing, yaw - 40));
        assertEquals(expected, FacingResolver.defaultRotation(facing, yaw + 360));
        assertEquals(expected, FacingResolver.defaultRotation(facing, yaw - 720));
    }

    @ParameterizedTest
    @EnumSource(value = Facing.class, names = {"NORTH", "SOUTH", "EAST", "WEST"})
    void verticalScreensStartAtRotationZero(Facing facing) {
        for (float yaw = -180; yaw < 180; yaw += 15) {
            assertEquals(0, FacingResolver.defaultRotation(facing, yaw));
        }
    }

    @Test
    void createdRotationIsStoredAndSent() {
        FakeServer server = new FakeServer();
        FakeClient owner = server.joinModded("Owner", 0, 70, 0);
        var result = server.core().screens().create(Actor.player(owner.uuid(), owner.name()), null, FakeServer.WORLD,
                Cuboid.of(-2, 64, -2, 2, 64, 2), Facing.UP, FacingResolver.defaultRotation(Facing.UP, -90));
        Screen s = result.screen();
        assertEquals(1, s.rotation());
        assertEquals(1, s.snapshot().rotation());
        assertEquals(1, owner.last(S2CPacket.ScreenFull.class).screen().rotation());
    }

    @Test
    void setRotationSendsScreenFullAndRejectsOutOfRange() {
        FakeServer server = new FakeServer();
        FakeClient owner = server.joinModded("Owner", 0, 64, 0);
        Screen s = server.createWall(owner);
        owner.clear();
        owner.send(C2SPacket.Control.setRotation(s.id(), 3));
        assertEquals(3, s.rotation());
        assertEquals(3, owner.last(S2CPacket.ScreenFull.class).screen().rotation());

        for (int bad : new int[] {4, -1, 127}) {
            owner.clear();
            owner.send(C2SPacket.Control.setRotation(s.id(), bad));
            assertEquals(ReasonKeys.INVALID_VALUE, owner.last(S2CPacket.Denied.class).reasonTranslationKey(),
                    String.valueOf(bad));
            assertEquals(3, s.rotation());
        }
    }

    @Test
    void setRotationNeedsEditSettings() {
        FakeServer server = new FakeServer();
        FakeClient owner = server.joinModded("Owner", 0, 64, 0);
        Screen s = server.createWall(owner);
        server.core().screens().setLocked(Actor.CONSOLE, s, true);
        FakeClient stranger = server.joinModded("Stranger", 0, 64, 0);
        assertTrue(!Bits.has(server.core().permissions().mask(s,
                Actor.player(stranger.uuid(), stranger.name())), Bits.CAN_EDIT_SETTINGS));
        stranger.send(C2SPacket.Control.setRotation(s.id(), 2));
        assertEquals(ReasonKeys.LOCKED, stranger.last(S2CPacket.Denied.class).reasonTranslationKey());
        assertEquals(0, s.rotation());
    }

    @Test
    void flipKeepsTheRotation() {
        FakeServer server = new FakeServer();
        FakeClient owner = server.joinModded("Owner", 0, 64, 0);
        Screen s = server.createWall(owner);
        owner.send(C2SPacket.Control.setRotation(s.id(), 2));
        Facing before = s.facing();
        owner.send(C2SPacket.Control.simple(s.id(), ControlAction.FLIP));
        assertEquals(before.opposite(), s.facing());
        assertEquals(2, s.rotation());
        assertEquals(2, owner.last(S2CPacket.ScreenFull.class).screen().rotation());
    }

    @Test
    void rotateCommandArguments() {
        assertEquals(0, SettingValues.rotation("0"));
        assertEquals(1, SettingValues.rotation("90"));
        assertEquals(2, SettingValues.rotation("180"));
        assertEquals(3, SettingValues.rotation("270"));
        assertNull(SettingValues.rotation("45"));
        assertNull(SettingValues.rotation("360"));
        assertNull(SettingValues.rotation("-90"));
        // Without an argument: 90° clockwise, wrapping round.
        assertEquals(1, SettingValues.nextRotation(0));
        assertEquals(2, SettingValues.nextRotation(1));
        assertEquals(3, SettingValues.nextRotation(2));
        assertEquals(0, SettingValues.nextRotation(3));
    }

    // ================================================================ §11.2 leaving LOCAL

    private static Screen localScreen(FakeServer server, FakeClient owner, List<QueueItem> queue) {
        Screen s = server.createWall(owner);
        owner.send(C2SPacket.Control.withEnum(s.id(), ControlAction.SET_MODE, PlaybackMode.LOCAL));
        owner.send(C2SPacket.QueueEdit.add(s.id(), -1, queue));
        return s;
    }

    @ParameterizedTest
    @EnumSource(value = PlaybackMode.class, names = {"SHARED", "BROADCAST"})
    void leavingLocalKeepsTheSendersPosition(PlaybackMode target) {
        FakeServer server = new FakeServer();
        FakeClient owner = server.joinModded("Owner", 0, 64, 0);
        Screen s = localScreen(server, owner, items(600_000, "https://a.com/1"));
        server.advance(5_000);
        long rev = s.playback().revision();
        owner.send(C2SPacket.Control.setMode(s.id(), target, 83_250));
        PlaybackState p = lastPlayback(owner);
        assertEquals(PlayState.PLAYING, p.state());
        assertEquals(83_250, p.anchorPositionMs());
        assertEquals(server.now(), p.anchorServerTimeMs());
        assertTrue(p.revision() > rev, "new revision");
        server.advance(1_000);
        assertEquals(84_250, s.positionAt(server.now()));
    }

    @Test
    void leavingLocalClampsToTheKnownDuration() {
        FakeServer server = new FakeServer();
        FakeClient owner = server.joinModded("Owner", 0, 64, 0);
        Screen s = localScreen(server, owner, items(60_000, "https://a.com/1"));
        owner.send(C2SPacket.Control.setMode(s.id(), PlaybackMode.SHARED, 999_999));
        assertEquals(60_000, lastPlayback(owner).anchorPositionMs());
    }

    @Test
    void leavingLocalKeepsAnyPositionWhenTheDurationIsUnknown() {
        FakeServer server = new FakeServer();
        FakeClient owner = server.joinModded("Owner", 0, 64, 0);
        Screen s = localScreen(server, owner, items(-1, "https://a.com/1"));
        owner.send(C2SPacket.Control.setMode(s.id(), PlaybackMode.SHARED, 999_999));
        assertEquals(999_999, lastPlayback(owner).anchorPositionMs());
    }

    @Test
    void leavingLocalOnALiveItemStartsAtZero() {
        FakeServer server = new FakeServer();
        FakeClient owner = server.joinModded("Owner", 0, 64, 0);
        Screen s = localScreen(server, owner, items(-2, "https://a.com/live.m3u8"));
        owner.send(C2SPacket.Control.setMode(s.id(), PlaybackMode.SHARED, 40_000));
        assertEquals(0, lastPlayback(owner).anchorPositionMs());
        assertEquals(PlayState.PLAYING, lastPlayback(owner).state());
    }

    @Test
    void otherSwitchesIgnoreThePosition() {
        FakeServer server = new FakeServer();
        FakeClient owner = server.joinModded("Owner", 0, 64, 0);
        Screen s = server.createWall(owner);
        owner.send(C2SPacket.QueueEdit.add(s.id(), -1, items(600_000, "https://a.com/1")));
        server.advance(10_000);
        owner.send(C2SPacket.Control.setMode(s.id(), PlaybackMode.BROADCAST, 500_000));
        assertEquals(10_000, lastPlayback(owner).anchorPositionMs(), "SHARED -> BROADCAST");
        server.advance(5_000);
        owner.send(C2SPacket.Control.setMode(s.id(), PlaybackMode.LOCAL, 500_000));
        assertEquals(15_000, lastPlayback(owner).anchorPositionMs(), "BROADCAST -> LOCAL");
    }

    // ================================================================ §11.3 watched items leave

    @Test
    void nextRemovesTheWatchedItem() {
        FakeServer server = new FakeServer();
        FakeClient owner = server.joinModded("Owner", 0, 64, 0);
        Screen s = server.createWall(owner);
        owner.send(C2SPacket.QueueEdit.add(s.id(), -1, five()));
        owner.send(C2SPacket.Control.simple(s.id(), ControlAction.NEXT));
        assertEquals(List.of("https://a.com/1", "https://a.com/2", "https://a.com/3", "https://a.com/4"), urls(s));
        assertEquals("https://a.com/1", current(s));
        assertEquals(0, s.queueIndex());
        assertEquals(4, owner.last(S2CPacket.QueueState.class).totalCount(), "the queue is re-sent");
    }

    @Test
    void autoplayAtTheEndRemovesTheWatchedItem() {
        FakeServer server = new FakeServer();
        FakeClient owner = server.joinModded("Owner", 0, 64, 0);
        Screen s = server.createWall(owner);
        owner.send(C2SPacket.QueueEdit.add(s.id(), -1, items(10_000, "https://a.com/0", "https://a.com/1")));
        server.advance(10_000);
        server.tick();
        assertEquals(List.of("https://a.com/1"), urls(s));
        assertEquals("https://a.com/1", current(s));
        assertEquals(1, owner.last(S2CPacket.QueueState.class).totalCount(), "the queue is re-sent");
    }

    @Test
    void loopAllMovesTheWatchedItemToTheEnd() {
        FakeServer server = new FakeServer();
        FakeClient owner = server.joinModded("Owner", 0, 64, 0);
        Screen s = server.createWall(owner);
        loop(server, s, LoopMode.ALL);
        owner.send(C2SPacket.QueueEdit.add(s.id(), -1, items(10_000, "https://a.com/0", "https://a.com/1",
                "https://a.com/2")));
        for (String expected : new String[] {"https://a.com/1", "https://a.com/2", "https://a.com/0",
                "https://a.com/1"}) {
            server.advance(10_000);
            server.tick();
            assertEquals(expected, current(s));
            assertEquals(0, s.queueIndex());
            assertEquals(3, s.queue().size(), "the queue goes round");
        }
        assertEquals(List.of("https://a.com/1", "https://a.com/2", "https://a.com/0"), urls(s));
    }

    @Test
    void loopAllWithShufflePicksAmongTheOthers() {
        FakeServer server = new FakeServer();
        FakeClient owner = server.joinModded("Owner", 0, 64, 0);
        Screen s = server.createWall(owner);
        loop(server, s, LoopMode.ALL);
        server.core().screens().setShuffle(Actor.CONSOLE, s, true);
        owner.send(C2SPacket.QueueEdit.replaceAll(s.id(), -1, items(10_000, "https://a.com/0", "https://a.com/1")));
        for (int i = 0; i < 6; i++) {
            String before = current(s);
            server.advance(10_000);
            server.tick();
            assertTrue(!before.equals(current(s)), "never the item that just played");
            assertEquals(2, s.queue().size());
        }
    }

    @Test
    void loopOneRestartsAtTheNaturalEndAndKeepsTheItem() {
        FakeServer server = new FakeServer();
        FakeClient owner = server.joinModded("Owner", 0, 64, 0);
        Screen s = server.createWall(owner);
        loop(server, s, LoopMode.ONE);
        owner.send(C2SPacket.QueueEdit.add(s.id(), -1, items(10_000, "https://a.com/0", "https://a.com/1")));
        long rev = s.playback().revision();
        server.advance(10_000);
        server.tick();
        assertEquals("https://a.com/0", current(s));
        assertEquals(List.of("https://a.com/0", "https://a.com/1"), urls(s));
        assertEquals(0, s.positionAt(server.now()));
        assertTrue(s.playback().revision() > rev);
    }

    @Test
    void loopOneManualNextRemovesLikeNone() {
        FakeServer server = new FakeServer();
        FakeClient owner = server.joinModded("Owner", 0, 64, 0);
        Screen s = server.createWall(owner);
        loop(server, s, LoopMode.ONE);
        owner.send(C2SPacket.QueueEdit.add(s.id(), -1, items(10_000, "https://a.com/0", "https://a.com/1")));
        owner.send(C2SPacket.Control.simple(s.id(), ControlAction.NEXT));
        assertEquals(List.of("https://a.com/1"), urls(s));
        assertEquals("https://a.com/1", current(s));
    }

    @Test
    void loopOneJumpToRemovesLikeNone() {
        FakeServer server = new FakeServer();
        FakeClient owner = server.joinModded("Owner", 0, 64, 0);
        Screen s = server.createWall(owner);
        loop(server, s, LoopMode.ONE);
        owner.send(C2SPacket.QueueEdit.add(s.id(), -1, five()));
        owner.send(C2SPacket.Control.jumpTo(s.id(), 3));
        assertEquals(List.of("https://a.com/1", "https://a.com/2", "https://a.com/3", "https://a.com/4"), urls(s));
        assertEquals("https://a.com/3", current(s));
    }

    @Test
    void jumpToRemovesOnlyThePlayingItem() {
        FakeServer server = new FakeServer();
        FakeClient owner = server.joinModded("Owner", 0, 64, 0);
        Screen s = server.createWall(owner);
        owner.send(C2SPacket.QueueEdit.add(s.id(), -1, five()));
        owner.send(C2SPacket.Control.jumpTo(s.id(), 2)); // 0 played -> removed, 1 stays
        assertEquals(List.of("https://a.com/1", "https://a.com/2", "https://a.com/3", "https://a.com/4"), urls(s));
        assertEquals("https://a.com/2", current(s));
        assertEquals(1, s.queueIndex());
        owner.send(C2SPacket.Control.jumpTo(s.id(), 0)); // jump backwards: 2 removed, 1 plays
        assertEquals(List.of("https://a.com/1", "https://a.com/3", "https://a.com/4"), urls(s));
        assertEquals("https://a.com/1", current(s));
        assertEquals(0, s.queueIndex());
    }

    @Test
    void noneContinuesWithIndexZeroAfterTheLastItemWhenItemsRemainEarlier() {
        FakeServer server = new FakeServer();
        FakeClient owner = server.joinModded("Owner", 0, 64, 0);
        Screen s = server.createWall(owner);
        owner.send(C2SPacket.QueueEdit.add(s.id(), -1,
                items(10_000, "https://a.com/0", "https://a.com/1", "https://a.com/2")));
        owner.send(C2SPacket.Control.jumpTo(s.id(), 2)); // [1, 2], playing 2 (the last one)
        server.advance(10_000);
        server.tick();
        assertEquals(List.of("https://a.com/1"), urls(s));
        assertEquals("https://a.com/1", current(s), "continues with index 0");
        assertEquals(PlayState.PLAYING, s.state());
    }

    @Test
    void noneEndsIdleWithAnEmptyQueue() {
        FakeServer server = new FakeServer();
        FakeClient owner = server.joinModded("Owner", 0, 64, 0);
        Screen s = server.createWall(owner);
        owner.send(C2SPacket.QueueEdit.add(s.id(), -1, items(10_000, "https://a.com/0")));
        server.advance(10_000);
        server.tick();
        PlaybackState p = lastPlayback(owner);
        assertEquals(PlayState.IDLE, p.state());
        assertNull(p.itemId());
        assertEquals(-1, p.queueIndex());
        assertEquals(0, owner.last(S2CPacket.QueueState.class).totalCount());
    }

    @Test
    void prevRestartsTheCurrentItemAtZero() {
        FakeServer server = new FakeServer();
        FakeClient owner = server.joinModded("Owner", 0, 64, 0);
        Screen s = server.createWall(owner);
        owner.send(C2SPacket.QueueEdit.add(s.id(), -1, five()));
        owner.send(C2SPacket.Control.simple(s.id(), ControlAction.NEXT));
        server.advance(1_000); // even within 3 s: there is no history
        long rev = s.playback().revision();
        owner.send(C2SPacket.Control.simple(s.id(), ControlAction.PREV));
        assertEquals("https://a.com/1", current(s));
        assertEquals(0, s.positionAt(server.now()));
        assertTrue(s.playback().revision() > rev);
        assertEquals(4, s.queue().size(), "PREV removes nothing");

        owner.send(C2SPacket.Control.simple(s.id(), ControlAction.PAUSE));
        server.advance(20_000);
        owner.send(C2SPacket.Control.simple(s.id(), ControlAction.PREV));
        assertEquals(PlayState.PAUSED, s.state(), "a paused item stays paused");
        assertEquals(0, s.positionAt(server.now()));
    }

    @Test
    void prevInLocalDoesNotTouchTheServerTimeline() {
        FakeServer server = new FakeServer();
        FakeClient owner = server.joinModded("Owner", 0, 64, 0);
        Screen s = localScreen(server, owner, five());
        server.advance(30_000);
        long rev = s.playback().revision();
        owner.clear();
        owner.send(C2SPacket.Control.simple(s.id(), ControlAction.PREV));
        assertEquals(rev, s.playback().revision(), "each client restarts the item locally");
        assertEquals("https://a.com/0", current(s));
        assertTrue(owner.all(S2CPacket.Denied.class).isEmpty());
    }

    @Test
    void prevWithNothingPlayingIsDenied() {
        FakeServer server = new FakeServer();
        FakeClient owner = server.joinModded("Owner", 0, 64, 0);
        Screen s = server.createWall(owner);
        owner.send(C2SPacket.Control.simple(s.id(), ControlAction.PREV));
        assertEquals(ReasonKeys.NOTHING_PLAYING, owner.last(S2CPacket.Denied.class).reasonTranslationKey());

        server.core().screens().setAutoplay(Actor.CONSOLE, s, false);
        owner.send(C2SPacket.QueueEdit.add(s.id(), -1, five())); // queued but not playing
        owner.clear();
        owner.send(C2SPacket.Control.simple(s.id(), ControlAction.PREV));
        assertEquals(ReasonKeys.NOTHING_PLAYING, owner.last(S2CPacket.Denied.class).reasonTranslationKey());
    }

    @Test
    void errorSkipRemovesTheFailedItem() {
        FakeServer server = new FakeServer();
        FakeClient owner = server.joinModded("Owner", 0, 64, 0);
        Screen s = server.createWall(owner);
        owner.send(C2SPacket.QueueEdit.add(s.id(), -1, items(60_000, "https://a.com/0", "https://a.com/1")));
        owner.send(C2SPacket.Report.error(s.id(), s.currentItem(), "403"));
        server.advance(3_000);
        server.tick();
        assertEquals(List.of("https://a.com/1"), urls(s));
        assertEquals("https://a.com/1", current(s));
        assertEquals(1, owner.last(S2CPacket.QueueState.class).totalCount(), "the queue is re-sent");
    }

    @Test
    void localModeRemovesTheItemWhenItSwitchesForEveryone() {
        FakeServer server = new FakeServer();
        FakeClient owner = server.joinModded("Owner", 0, 64, 0);
        Screen s = localScreen(server, owner, items(60_000, "https://a.com/0", "https://a.com/1"));
        owner.send(C2SPacket.Report.ended(s.id(), s.currentItem()));
        assertEquals(List.of("https://a.com/1"), urls(s));
        assertEquals("https://a.com/1", current(s));
        assertEquals(0, lastPlayback(owner).anchorPositionMs());
    }

    // ================================================================ §11.4 after a restart

    private static Screen playingAt(FakeServer server, PlaybackMode mode, long duration, long playedMs) {
        FakeClient owner = server.joinModded("Owner", 0, 64, 0);
        Screen s = server.createWall(owner);
        owner.send(C2SPacket.QueueEdit.add(s.id(), -1, items(duration, "https://a.com/0")));
        if (mode != PlaybackMode.SHARED) {
            owner.send(C2SPacket.Control.withEnum(s.id(), ControlAction.SET_MODE, mode));
        }
        server.advance(playedMs);
        return s;
    }

    @Test
    void sharedComesBackPausedAtTheSavedPosition() {
        FakeServer server = new FakeServer();
        Screen s = playingAt(server, PlaybackMode.SHARED, 600_000, 30_000);
        long savedAt = server.now();
        server.advance(60_000); // offline
        server.core().engine().resumeAfterRestart(s, savedAt);
        assertEquals(PlayState.PAUSED, s.state());
        server.advance(10_000);
        assertEquals(30_000, s.positionAt(server.now()));
    }

    @Test
    void broadcastComesBackPlaying() {
        FakeServer server = new FakeServer();
        Screen s = playingAt(server, PlaybackMode.BROADCAST, 600_000, 30_000);
        long savedAt = server.now();
        server.advance(60_000);
        server.core().engine().resumeAfterRestart(s, savedAt);
        assertEquals(PlayState.PLAYING, s.state());
        assertEquals(30_000, s.positionAt(server.now()), "continues from the saved position");
    }

    @Test
    void liveComesBackPlayingEvenInShared() {
        FakeServer server = new FakeServer();
        Screen s = playingAt(server, PlaybackMode.SHARED, -2, 30_000);
        long savedAt = server.now();
        server.advance(60_000);
        server.core().engine().resumeAfterRestart(s, savedAt);
        assertEquals(PlayState.PLAYING, s.state());
        assertEquals(0, s.positionAt(server.now()));
    }

    @Test
    void localKeepsItsItemAndClientsStartAtZero() {
        FakeServer server = new FakeServer();
        Screen s = playingAt(server, PlaybackMode.LOCAL, 600_000, 30_000);
        UUID item = s.currentItem();
        long savedAt = server.now();
        server.advance(60_000);
        server.core().engine().resumeAfterRestart(s, savedAt);
        assertEquals(item, s.currentItem());
        assertEquals(PlayState.PLAYING, s.state());
        assertEquals(0, s.playback().anchorPositionMs());
    }
}
