package org.chubur.mineTV.harness;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.chubur.mineTV.protocol.data.PlaybackState;
import org.chubur.mineTV.protocol.data.QueueItem;
import org.chubur.mineTV.protocol.packet.C2SPacket;
import org.chubur.mineTV.protocol.packet.S2CPacket;
import org.chubur.mineTV.protocol.type.ControlAction;
import org.chubur.mineTV.protocol.type.LoopMode;
import org.chubur.mineTV.protocol.type.PlayState;
import org.chubur.mineTV.protocol.type.PlaybackMode;
import org.chubur.mineTV.protocol.type.SourceType;
import org.chubur.mineTV.screen.Screen;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/**
 * MOVE past the playing item switches without removing it (PROTOCOL.md §11.5). Queues are written
 * as in the protocol: {@code "X A* B"} is X, A, B with A playing.
 */
class QueueMoveTest {

    private static final UUID NIL = new UUID(0, 0);
    private static final long WATCHED_MS = 10_000;

    private final FakeServer server = new FakeServer();
    private final FakeClient owner = server.joinModded("Owner", 0, 64, 0);
    private final Screen screen = server.createWall(owner);

    /** Fills the queue from a written form and starts the marked item, then lets it play a while. */
    private void queue(String written) {
        String[] names = written.split(" ");
        List<QueueItem> list = new ArrayList<>();
        int playing = -1;
        for (int i = 0; i < names.length; i++) {
            String name = names[i];
            if (name.endsWith("*")) {
                playing = i;
                name = name.substring(0, name.length() - 1);
            }
            list.add(new QueueItem(NIL, "https://a.com/" + name, SourceType.DIRECT, name, 60_000, NIL));
        }
        owner.send(C2SPacket.QueueEdit.add(screen.id(), -1, list));
        screen.setItem(server.now(), playing, PlayState.PLAYING);
        server.advance(WATCHED_MS);
    }

    /** The queue in written form, the current item marked. */
    private String written() {
        List<String> out = new ArrayList<>();
        for (QueueItem item : screen.queue()) {
            out.add(item.title() + (item.itemId().equals(screen.currentItem()) ? "*" : ""));
        }
        return String.join(" ", out);
    }

    private void move(String name, int to) {
        UUID id = screen.queue().stream().filter(i -> i.title().equals(name)).findFirst().orElseThrow().itemId();
        owner.send(C2SPacket.QueueEdit.move(screen.id(), id, to));
    }

    private PlaybackState playback() {
        return owner.last(S2CPacket.Playback.class).state();
    }

    /** The examples of PROTOCOL.md §11.5, one to one. */
    @ParameterizedTest(name = "[{0}] move {1} to {2} -> [{3}]")
    @CsvSource({
            "A* B C, C, 0, C* A B",
            "A* B C, A, 1, B* A C",
            "A* B C, A, 2, B* C A",
            "X A* B, X, 2, A* B X",
            "X A* B, X, 1, A* X B",
            "X A* B, B, 0, B* X A",
            "X A* B, A, 2, X B* A",
    })
    void protocolExamples(String before, String item, int to, String after) {
        queue(before);
        move(item, to);
        assertEquals(after, written());
    }

    @ParameterizedTest(name = "[A B C* D E] move {0} to {1} -> [{2}]")
    @CsvSource({
            // An item from after the playing one moved up to or above it: the moved item plays.
            "D, 2, A B D* C E",
            "E, 2, A B E* C D",
            "E, 0, E* A B C D",
            "D, 1, A D* B C E",
            // The playing item moved down: the item now at its previous index plays.
            "C, 3, A B D* C E",
            "C, 4, A B D* E C",
    })
    void moveUpOrDownPastThePlayingItemSwitches(String item, int to, String after) {
        queue("A B C* D E");
        move(item, to);
        assertEquals(after, written());
        PlaybackState st = playback();
        assertEquals(screen.currentItem(), st.itemId());
        assertEquals(after.indexOf('*') / 2, st.queueIndex());
        assertEquals(PlayState.PLAYING, st.state());
        assertEquals(0, st.anchorPositionMs(), "starts at 0");
        assertEquals(5, screen.queue().size(), "nothing is removed");
    }

    @ParameterizedTest(name = "[A B C* D E] move {0} to {1} -> [{2}]")
    @CsvSource({
            "A, 1, B A C* D E", // before the playing item, stays before it
            "B, 0, B A C* D E",
            "A, 2, B C* A D E", // before the playing item, moved past it
            "B, 4, A C* D E B",
            "C, 1, A C* B D E", // the playing item moved up
            "C, 0, C* A B D E",
            "D, 4, A B C* E D", // after the playing item, stays after it
            "E, 3, A B C* E D",
            "C, 2, A B C* D E", // to its own index
    })
    void otherMovesDoNotSwitch(String item, int to, String after) {
        queue("A B C* D E");
        long revision = playback().revision();
        UUID playing = screen.currentItem();
        move(item, to);
        assertEquals(after, written());
        assertEquals(playing, screen.currentItem());
        assertEquals(WATCHED_MS, screen.positionAt(server.now()), "keeps its position");
        if (after.indexOf('*') == "A B C* D E".indexOf('*')) {
            assertEquals(revision, playback().revision(), "playback untouched");
        } else {
            assertEquals(after.indexOf('*') / 2, playback().queueIndex());
        }
    }

    @Test
    void pausedScreenStartsTheNewItem() {
        queue("A* B C");
        owner.send(C2SPacket.Control.simple(screen.id(), ControlAction.PAUSE));
        move("C", 0);
        assertEquals("C* A B", written());
        assertEquals(PlayState.PLAYING, playback().state());
        assertEquals(0, playback().anchorPositionMs());
    }

    @Test
    void loopAllKeepsEveryItem() {
        queue("A* B C");
        owner.send(C2SPacket.Control.withEnum(screen.id(), ControlAction.SET_LOOP, LoopMode.ALL));
        move("A", 2);
        assertEquals("B* C A", written());
    }

    @Test
    void localModeSwitchesForEveryone() {
        queue("A* B C");
        owner.send(C2SPacket.Control.setMode(screen.id(), PlaybackMode.LOCAL, -1));
        FakeClient viewer = server.joinModded("Viewer", 1, 64, 0);
        move("A", 1);
        assertEquals("B* A C", written());
        assertEquals(screen.currentItem(), viewer.last(S2CPacket.Playback.class).state().itemId());
    }

    @Test
    void nothingPlayingDoesNotStartAnything() {
        owner.send(C2SPacket.Control.withBool(screen.id(), ControlAction.SET_AUTOPLAY, false));
        owner.send(C2SPacket.QueueEdit.add(screen.id(), -1, List.of(
                new QueueItem(NIL, "https://a.com/a", SourceType.DIRECT, "A", 60_000, NIL),
                new QueueItem(NIL, "https://a.com/b", SourceType.DIRECT, "B", 60_000, NIL))));
        assertEquals(PlayState.IDLE, screen.state());
        move("B", 0);
        assertEquals("B A", written());
        assertEquals(PlayState.IDLE, screen.state());
        assertNull(screen.currentItem());
    }
}
