package org.chubur.mineTV.playback;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.function.LongSupplier;
import java.util.function.Supplier;
import java.util.logging.Logger;
import org.chubur.mineTV.config.LocalAutoplayFallback;
import org.chubur.mineTV.config.PluginConfig;
import org.chubur.mineTV.core.Actor;
import org.chubur.mineTV.core.OpResult;
import org.chubur.mineTV.core.ReasonKeys;
import org.chubur.mineTV.core.ScreenPersistence;
import org.chubur.mineTV.net.Broadcaster;
import org.chubur.mineTV.permission.Nodes;
import org.chubur.mineTV.permission.PermissionService;
import org.chubur.mineTV.protocol.Bits;
import org.chubur.mineTV.protocol.Protocol;
import org.chubur.mineTV.protocol.data.QueueItem;
import org.chubur.mineTV.protocol.type.LoopMode;
import org.chubur.mineTV.protocol.type.PlayState;
import org.chubur.mineTV.protocol.type.PlaybackMode;
import org.chubur.mineTV.protocol.type.SourceType;
import org.chubur.mineTV.screen.Screen;
import org.chubur.mineTV.session.PlayerSession;
import org.chubur.mineTV.session.SessionManager;
import org.chubur.mineTV.source.SourceDetector;
import org.chubur.mineTV.source.UrlValidator;

/**
 * Server timeline and queue logic (PROTOCOL.md §4, §8, §9).
 *
 * <p>Every operation mutates a screen inside {@code synchronized (screen)}, then broadcasts and
 * marks the screen dirty after releasing the lock. Every timeline change re-anchors at the current
 * computed position and increments the revision.
 */
public final class PlaybackEngine {

    /** Delay between an accepted ERROR report and the skip. */
    public static final long ERROR_SKIP_DELAY_MS = 3000;
    /** Tolerance of the ENDED plausibility check. */
    public static final long ENDED_TOLERANCE_MS = 5000;

    /**
     * An item to add, as given by a client or a command.
     *
     * @param url        URL
     * @param sourceType client-reported type, {@code UNKNOWN} if none
     * @param title      title or {@code ""}
     * @param durationMs duration, -1 unknown, -2 live
     */
    public record NewItem(String url, SourceType sourceType, String title, long durationMs) {

        /** @return an item with only a URL (console / players without the mod) */
        public static NewItem url(String url) {
            return new NewItem(url, SourceType.UNKNOWN, "", Protocol.DURATION_UNKNOWN);
        }
    }

    /**
     * Told when an accepted ERROR report turns a screen to {@code ERROR}. Called without the screen lock.
     */
    @FunctionalInterface
    public interface ErrorListener {
        /**
         * @param screen   screen
         * @param item     the item that failed
         * @param message  the reported message ({@code "[minetv.error.*] detail"} from the mod)
         * @param viewers  players tracking the screen
         * @param skipping {@code true} when another item will play, {@code false} when nothing else will
         *                 (the screen stops in {@code ERROR}, or the queue ends)
         */
        void failed(Screen screen, QueueItem item, String message, List<UUID> viewers, boolean skipping);
    }

    /** The mod puts the key of its error text in front of the detail: {@code "[minetv.error.private] ..."}. */
    private static final java.util.regex.Pattern REPORTED_KEY =
            java.util.regex.Pattern.compile("^\\[(minetv\\.error\\.[a-z0-9_]+)]");

    private volatile ErrorListener errorListener = (screen, item, message, viewers, skipping) -> { };
    private final Supplier<PluginConfig> config;
    private final PermissionService permissions;
    private final Broadcaster broadcaster;
    private final SessionManager sessions;
    private final ScreenPersistence persistence;
    private final LongSupplier clock;
    private final Logger logger;
    private final RandomSource random;

    /** Source of randomness for shuffle (replaceable in tests). */
    @FunctionalInterface
    public interface RandomSource {
        /** @return a value in {@code [0, bound)} */
        int nextInt(int bound);
    }

    /**
     * @param config      config supplier
     * @param permissions permission service
     * @param broadcaster broadcaster
     * @param sessions    sessions
     * @param persistence persistence hook
     * @param clock       server wall clock in ms
     * @param logger      logger
     * @param random      randomness for shuffle
     */
    public PlaybackEngine(Supplier<PluginConfig> config, PermissionService permissions, Broadcaster broadcaster,
                          SessionManager sessions, ScreenPersistence persistence, LongSupplier clock, Logger logger,
                          RandomSource random) {
        this.config = config;
        this.permissions = permissions;
        this.broadcaster = broadcaster;
        this.sessions = sessions;
        this.persistence = persistence;
        this.clock = clock;
        this.logger = logger;
        this.random = random;
    }

    // ================================================================== helpers

    private OpResult require(Screen s, Actor a, int bit) {
        if (Bits.has(permissions.mask(s, a), bit)) {
            return null;
        }
        return OpResult.fail(permissions.denialReason(s, a, bit));
    }

    private void playbackChanged(Screen s) {
        persistence.changed(s, ScreenPersistence.PLAYBACK);
        broadcaster.playback(s);
    }

    /**
     * Broadcasts a timeline change; when moving on also changed the queue (PROTOCOL.md §11.3),
     * the queue goes out as well.
     */
    private void timelineChanged(Screen s, long queueRevisionBefore) {
        if (s.queueRevision() != queueRevisionBefore) {
            queueChanged(s, true);
        } else {
            playbackChanged(s);
        }
    }

    private void queueChanged(Screen s, boolean playbackToo) {
        persistence.changed(s, ScreenPersistence.QUEUE | (playbackToo ? ScreenPersistence.PLAYBACK : 0));
        broadcaster.queue(s);
        if (playbackToo) {
            broadcaster.playback(s);
        }
    }

    /**
     * PAUSE, SEEK and SET_SPEED are refused while the current item is live, in every mode
     * (PROTOCOL.md §10.1). Checked before the mode and permission gates.
     *
     * @param s screen
     * @return a {@code minetv.denied.live} failure, or {@code null} when the action may proceed
     */
    public OpResult liveGate(Screen s) {
        synchronized (s) {
            QueueItem item = s.currentQueueItem();
            return item != null && item.isLive() ? OpResult.fail(ReasonKeys.LIVE) : null;
        }
    }

    /** Timeline control is not available in LOCAL (client-side) or BROADCAST (rejected). */
    private OpResult controlGate(Screen s, Actor a) {
        if (s.mode() == PlaybackMode.LOCAL) {
            return OpResult.fail(ReasonKeys.LOCAL_MODE);
        }
        return require(s, a, Bits.CAN_CONTROL);
    }

    /**
     * Moves on from the current item (PROTOCOL.md §11.3; caller holds the lock). The item that was
     * playing leaves the queue: it is removed, or with {@code LoopMode.ALL} moved to the end. Then
     * the next item plays: the one that took its place (index 0 after the last one), a random other
     * item with shuffle, or nothing when the queue is empty. {@code LoopMode.ONE} restarts the item,
     * but only at its natural end; manual NEXT / JUMP_TO and the ERROR skip treat it as NONE.
     *
     * @param natural the item reached its end (autoplay)
     * @param target  JUMP_TO index in the queue before the change, or {@code -1} for the next item
     */
    private void forwardLocked(Screen s, long now, boolean natural, int target) {
        List<QueueItem> q = s.queueUnsafe();
        int cur = s.queueIndex();
        if (cur < 0 || cur >= q.size()) {
            // Nothing is playing: nothing leaves the queue.
            if (q.isEmpty()) {
                s.setItem(now, -1, PlayState.IDLE);
            } else {
                s.setItem(now, target >= 0 ? target : firstIndexLocked(s), PlayState.PLAYING);
            }
            return;
        }
        if (natural && s.loop() == LoopMode.ONE) {
            s.setItem(now, cur, PlayState.PLAYING);
            return;
        }
        QueueItem played = q.remove(cur);
        boolean goesRound = s.loop() == LoopMode.ALL;
        if (goesRound) {
            q.add(played);
        }
        s.bumpQueueRevision();
        int next;
        if (q.isEmpty()) {
            next = -1;
        } else if (target >= 0) {
            next = target > cur ? target - 1 : target;
        } else if (s.shuffle()) {
            // "Among the others": the item that just played is the last one when it went round.
            int others = goesRound && q.size() > 1 ? q.size() - 1 : q.size();
            next = random.nextInt(others);
        } else {
            int candidates = goesRound ? q.size() - 1 : q.size();
            next = cur < candidates ? cur : 0;
        }
        s.setItem(now, next, next < 0 ? PlayState.IDLE : PlayState.PLAYING);
    }

    /** First item to start when nothing is playing: index 0, or a random one with shuffle. */
    private int firstIndexLocked(Screen s) {
        return s.shuffle() ? random.nextInt(s.queueUnsafe().size()) : 0;
    }

    /**
     * Whether skipping a failed item would play the same item again: {@code LoopMode.ONE}, or a
     * single-item queue that loops (PROTOCOL.md §10.3). The screen then stays in ERROR with the item
     * kept instead of retrying (caller holds the lock).
     */
    private boolean skipLandsOnSameItemLocked(Screen s) {
        return s.loop() == LoopMode.ONE || (s.loop() != LoopMode.NONE && s.queueUnsafe().size() == 1);
    }

    /** Handles the end of the current item in SHARED/BROADCAST and LOCAL (caller holds the lock). */
    private void onItemEndedLocked(Screen s, long now) {
        if (s.loop() == LoopMode.ONE) {
            s.setItem(now, s.queueIndex(), PlayState.PLAYING);
        } else if (s.autoplay()) {
            forwardLocked(s, now, true, -1);
        } else if (s.mode() != PlaybackMode.LOCAL) {
            QueueItem item = s.currentQueueItem();
            long end = item != null && item.durationMs() > 0 ? item.durationMs() : s.positionAt(now);
            s.reanchor(now, PlayState.PAUSED, end, s.speed());
        }
    }

    // ================================================================== timeline control

    /** PLAY: resume, or start the queue when nothing is selected. */
    public OpResult play(Actor a, Screen s) {
        OpResult gate = controlGate(s, a);
        if (gate != null) {
            return gate;
        }
        long now = clock.getAsLong();
        synchronized (s) {
            if (s.currentItem() == null) {
                if (s.queueUnsafe().isEmpty()) {
                    return OpResult.fail(ReasonKeys.QUEUE_EMPTY);
                }
                s.setItem(now, firstIndexLocked(s), PlayState.PLAYING);
            } else if (s.state() == PlayState.PLAYING) {
                return OpResult.OK;
            } else {
                if (s.state() == PlayState.ERROR) {
                    s.errorViewersUnsafe().clear();
                }
                s.reanchor(now, PlayState.PLAYING, s.positionAt(now), s.speed());
                s.pendingSkip(0, null);
            }
        }
        playbackChanged(s);
        return OpResult.OK;
    }

    /** PAUSE. */
    public OpResult pause(Actor a, Screen s) {
        OpResult live = liveGate(s);
        if (live != null) {
            return live;
        }
        OpResult gate = controlGate(s, a);
        if (gate != null) {
            return gate;
        }
        long now = clock.getAsLong();
        synchronized (s) {
            if (s.currentItem() == null) {
                return OpResult.fail(ReasonKeys.NOTHING_PLAYING);
            }
            if (s.currentQueueItem() != null && s.currentQueueItem().isLive()) {
                return OpResult.fail(ReasonKeys.LIVE);
            }
            if (s.state() != PlayState.PLAYING) {
                return OpResult.OK;
            }
            s.reanchor(now, PlayState.PAUSED, s.positionAt(now), s.speed());
        }
        playbackChanged(s);
        return OpResult.OK;
    }

    /**
     * SEEK.
     *
     * @param positionMs absolute target, or a delta when {@code relative}
     * @param relative   whether {@code positionMs} is relative to the current position
     */
    public OpResult seek(Actor a, Screen s, long positionMs, boolean relative) {
        OpResult live = liveGate(s);
        if (live != null) {
            return live;
        }
        OpResult gate = controlGate(s, a);
        if (gate != null) {
            return gate;
        }
        long now = clock.getAsLong();
        synchronized (s) {
            QueueItem item = s.currentQueueItem();
            if (item == null) {
                return OpResult.fail(ReasonKeys.NOTHING_PLAYING);
            }
            if (item.isLive()) {
                // The item became live after the gate above (metadata report): still refuse.
                return OpResult.fail(ReasonKeys.LIVE);
            }
            long target = relative ? s.positionAt(now) + positionMs : positionMs;
            target = Math.max(0, target);
            if (item.durationMs() > 0) {
                target = Math.min(target, item.durationMs());
            }
            PlayState state = s.state() == PlayState.PAUSED ? PlayState.PAUSED : PlayState.PLAYING;
            s.reanchor(now, state, target, s.speed());
        }
        playbackChanged(s);
        return OpResult.OK;
    }

    /** SET_SPEED (0.25..2.0). */
    public OpResult setSpeed(Actor a, Screen s, float speed) {
        OpResult live = liveGate(s);
        if (live != null) {
            return live;
        }
        OpResult gate = controlGate(s, a);
        if (gate != null) {
            return gate;
        }
        if (!(speed >= Protocol.MIN_SPEED && speed <= Protocol.MAX_SPEED)) {
            return OpResult.fail(ReasonKeys.INVALID_VALUE);
        }
        long now = clock.getAsLong();
        synchronized (s) {
            QueueItem item = s.currentQueueItem();
            if (item != null && item.isLive()) {
                return OpResult.fail(ReasonKeys.LIVE);
            }
            s.reanchor(now, s.state(), s.positionAt(now), speed);
        }
        playbackChanged(s);
        return OpResult.OK;
    }

    /** NEXT (manual; {@code LoopMode.ONE} counts as NONE, PROTOCOL.md §11.3). */
    public OpResult next(Actor a, Screen s) {
        OpResult denied = require(s, a, Bits.CAN_EDIT_QUEUE);
        if (denied != null) {
            return denied;
        }
        long now = clock.getAsLong();
        synchronized (s) {
            if (s.queueUnsafe().isEmpty()) {
                return OpResult.fail(ReasonKeys.QUEUE_EMPTY);
            }
            forwardLocked(s, now, false, -1);
        }
        queueChanged(s, true);
        return OpResult.OK;
    }

    /**
     * PREV (PROTOCOL.md §11.3): there is no history, so it restarts the current item at 0 in
     * SHARED/BROADCAST. Live items have no position and are left alone. In LOCAL each client
     * restarts the item itself; the server timeline does not change. Nothing playing is
     * {@code minetv.denied.nothing_playing}.
     */
    public OpResult prev(Actor a, Screen s) {
        OpResult denied = require(s, a, Bits.CAN_EDIT_QUEUE);
        if (denied != null) {
            return denied;
        }
        long now = clock.getAsLong();
        synchronized (s) {
            QueueItem item = s.currentQueueItem();
            if (item == null) {
                return OpResult.fail(ReasonKeys.NOTHING_PLAYING);
            }
            if (s.mode() == PlaybackMode.LOCAL || item.isLive()) {
                return OpResult.OK;
            }
            PlayState state = s.state() == PlayState.PAUSED ? PlayState.PAUSED : PlayState.PLAYING;
            s.reanchor(now, state, 0, s.speed());
        }
        playbackChanged(s);
        return OpResult.OK;
    }

    /**
     * JUMP_TO an index (PROTOCOL.md §11.3): only the item that was playing leaves the queue; the
     * items before the target stay. Jumping to the playing item restarts it.
     */
    public OpResult jump(Actor a, Screen s, int index) {
        OpResult denied = require(s, a, Bits.CAN_EDIT_QUEUE);
        if (denied != null) {
            return denied;
        }
        long now = clock.getAsLong();
        synchronized (s) {
            if (index < 0 || index >= s.queueUnsafe().size()) {
                return OpResult.fail(ReasonKeys.INVALID_INDEX);
            }
            if (index == s.queueIndex()) {
                s.setItem(now, index, PlayState.PLAYING);
            } else {
                forwardLocked(s, now, false, index);
            }
        }
        queueChanged(s, true);
        return OpResult.OK;
    }

    /** SET_MODE without a local position ({@code positionMs = -1}): console, commands, no mod. */
    public OpResult setMode(Actor a, Screen s, PlaybackMode mode) {
        return setMode(a, s, mode, -1);
    }

    /**
     * SET_MODE (PROTOCOL.md §10.3, §11.2). Switching to BROADCAST needs {@code minetv.mode.broadcast};
     * since nobody can control a BROADCAST timeline, a paused timeline resumes and the speed is reset
     * to 1.0. Leaving LOCAL re-anchors the current item in PLAYING at {@code positionMs} (the sender's
     * local position, clamped to the known duration) or at 0 when it is {@code -1} or the item is
     * live. Entering LOCAL anchors at the current timeline position. Other switches ignore
     * {@code positionMs}.
     *
     * @param positionMs local position of the sender, {@code -1} = none
     */
    public OpResult setMode(Actor a, Screen s, PlaybackMode mode, long positionMs) {
        OpResult denied = require(s, a, Bits.CAN_EDIT_SETTINGS);
        if (denied != null) {
            return denied;
        }
        if (mode == PlaybackMode.BROADCAST && !permissions.has(a, Nodes.MODE_BROADCAST)
                && !permissions.isAdmin(a)) {
            return OpResult.fail(ReasonKeys.NO_PERMISSION);
        }
        long now = clock.getAsLong();
        synchronized (s) {
            if (s.mode() == mode) {
                return OpResult.OK;
            }
            boolean leavingLocal = s.mode() == PlaybackMode.LOCAL;
            float speed = mode == PlaybackMode.BROADCAST ? 1f : s.speed();
            s.mode(mode);
            s.endedViewersUnsafe().clear();
            QueueItem item = s.currentQueueItem();
            if (leavingLocal && item != null) {
                long start = 0;
                if (positionMs >= 0 && !item.isLive()) {
                    start = item.durationMs() > 0 ? Math.min(positionMs, item.durationMs()) : positionMs;
                }
                s.reanchor(now, PlayState.PLAYING, start, speed);
                s.markItemStarted(now - start);
            } else {
                long pos = s.positionAt(now);
                PlayState state = s.state();
                if (mode == PlaybackMode.BROADCAST && state == PlayState.PAUSED) {
                    state = PlayState.PLAYING;
                }
                s.reanchor(now, state, pos, speed);
            }
        }
        persistence.changed(s, ScreenPersistence.META | ScreenPersistence.PLAYBACK);
        broadcaster.full(s);
        // PROTOCOL.md §10.3 names a Playback packet for mode switches; it carries the same revision.
        broadcaster.playback(s);
        broadcaster.permissions(s);
        return OpResult.OK;
    }

    // ================================================================== queue

    /**
     * ADD (or REPLACE_ALL). Invalid or forbidden items are skipped; items beyond
     * {@code playlistImportLimit} are rejected.
     *
     * @param a           actor
     * @param s           screen
     * @param insertIndex index, {@code -1} = end
     * @param items       items
     * @param replaceAll  clear first and start index 0
     * @return success if at least one item was added (or nothing was requested); the reason holds
     *         the first rejection, if any
     */
    public OpResult add(Actor a, Screen s, int insertIndex, List<NewItem> items, boolean replaceAll) {
        OpResult denied = require(s, a, Bits.CAN_EDIT_QUEUE);
        if (denied != null) {
            return denied;
        }
        if (insertIndex < -1) {
            return OpResult.fail(ReasonKeys.INVALID_INDEX);
        }
        String firstReason = "";
        List<QueueItem> accepted = new ArrayList<>();
        for (NewItem in : items) {
            String url = in.url().trim();
            if (!UrlValidator.isValid(url)) {
                firstReason = firstReason.isEmpty() ? ReasonKeys.INVALID_URL : firstReason;
                continue;
            }
            SourceType detected = SourceDetector.detect(url);
            SourceType claimed = in.sourceType();
            if (!permissions.canUseSource(a, detected)
                    || (claimed != SourceType.UNKNOWN && !permissions.canUseSource(a, claimed))) {
                firstReason = firstReason.isEmpty() ? ReasonKeys.SOURCE_NOT_ALLOWED : firstReason;
                continue;
            }
            SourceType type = claimed != SourceType.UNKNOWN ? claimed : detected;
            long duration = in.durationMs() >= Protocol.DURATION_LIVE ? in.durationMs() : Protocol.DURATION_UNKNOWN;
            String title = in.title().length() > Protocol.MAX_TITLE ? in.title().substring(0, Protocol.MAX_TITLE)
                    : in.title();
            accepted.add(new QueueItem(UUID.randomUUID(), url, type, title, duration, a.uuid()));
        }
        int limit = config.get().playlistImportLimit();
        long now = clock.getAsLong();
        boolean playbackTouched;
        synchronized (s) {
            List<QueueItem> q = s.queueUnsafe();
            if (accepted.isEmpty() && !items.isEmpty()) {
                return OpResult.fail(firstReason);
            }
            if (replaceAll) {
                q.clear();
            }
            int room = Math.max(0, limit - q.size());
            if (accepted.size() > room) {
                accepted = accepted.subList(0, room);
                firstReason = ReasonKeys.QUEUE_FULL;
            }
            if (accepted.isEmpty() && !items.isEmpty()) {
                return OpResult.fail(firstReason);
            }
            int at = insertIndex < 0 || insertIndex > q.size() ? q.size() : insertIndex;
            q.addAll(at, accepted);
            s.bumpQueueRevision();
            if (replaceAll) {
                // PROTOCOL.md §5: REPLACE_ALL always starts index 0, even with shuffle on.
                s.setItem(now, q.isEmpty() ? -1 : 0, q.isEmpty() ? PlayState.IDLE : PlayState.PLAYING);
                playbackTouched = true;
            } else if (s.currentItem() == null && s.autoplay() && !accepted.isEmpty()) {
                s.setItem(now, at, PlayState.PLAYING);
                playbackTouched = true;
            } else if (s.queueIndex() >= at && s.currentItem() != null) {
                s.queueIndex(s.queueIndex() + accepted.size());
                s.bumpRevision();
                playbackTouched = true;
            } else {
                playbackTouched = false;
            }
        }
        queueChanged(s, playbackTouched);
        return new OpResult(true, firstReason);
    }

    /** REMOVE an item; removing the current item moves on to the item that takes its place. */
    public OpResult remove(Actor a, Screen s, UUID itemId) {
        OpResult denied = require(s, a, Bits.CAN_EDIT_QUEUE);
        if (denied != null) {
            return denied;
        }
        long now = clock.getAsLong();
        boolean playbackTouched = false;
        synchronized (s) {
            int idx = s.indexOf(itemId);
            if (idx < 0) {
                return OpResult.fail(ReasonKeys.UNKNOWN_ITEM);
            }
            List<QueueItem> q = s.queueUnsafe();
            q.remove(idx);
            s.bumpQueueRevision();
            int cur = s.queueIndex();
            if (idx < cur) {
                s.queueIndex(cur - 1);
                s.bumpRevision();
                playbackTouched = true;
            } else if (idx == cur) {
                playbackTouched = true;
                if (q.isEmpty()) {
                    s.setItem(now, -1, PlayState.IDLE);
                } else if (idx < q.size()) {
                    s.setItem(now, idx, PlayState.PLAYING);
                } else if (s.loop() != LoopMode.NONE) {
                    s.setItem(now, 0, PlayState.PLAYING);
                } else {
                    s.setItem(now, -1, PlayState.IDLE);
                }
            }
        }
        queueChanged(s, playbackTouched);
        return OpResult.OK;
    }

    /**
     * MOVE an item to a new index; an index outside the queue is rejected as invalid
     * (PROTOCOL.md §11.5). An item from after the playing one moved to or above its position starts
     * playing; the playing item moved down hands over to the item that takes its previous index.
     * Either way the new item starts at 0 and the item that was playing stays in the queue. Any
     * other move only lets the playing item's index follow it.
     */
    public OpResult move(Actor a, Screen s, UUID itemId, int newIndex) {
        OpResult denied = require(s, a, Bits.CAN_EDIT_QUEUE);
        if (denied != null) {
            return denied;
        }
        long now = clock.getAsLong();
        boolean playbackTouched;
        synchronized (s) {
            int idx = s.indexOf(itemId);
            if (idx < 0) {
                return OpResult.fail(ReasonKeys.UNKNOWN_ITEM);
            }
            List<QueueItem> q = s.queueUnsafe();
            if (newIndex < 0 || newIndex >= q.size()) {
                return OpResult.fail(ReasonKeys.INVALID_INDEX);
            }
            if (idx == newIndex) {
                return OpResult.OK;
            }
            q.add(newIndex, q.remove(idx));
            s.bumpQueueRevision();
            UUID current = s.currentItem();
            int cur = current == null ? -1 : s.queueIndex();
            if (cur >= 0 && idx > cur && newIndex <= cur) {
                // An item from after the playing one moved up past it: the moved item plays.
                s.setItem(now, newIndex, PlayState.PLAYING);
                playbackTouched = true;
            } else if (cur >= 0 && idx == cur && newIndex > cur) {
                // The playing item moved down: the item now at its previous index plays.
                s.setItem(now, cur, PlayState.PLAYING);
                playbackTouched = true;
            } else {
                int newCur = current == null ? -1 : s.indexOf(current);
                playbackTouched = newCur != cur;
                if (playbackTouched) {
                    s.queueIndex(newCur);
                    s.bumpRevision();
                }
            }
        }
        queueChanged(s, playbackTouched);
        return OpResult.OK;
    }

    /** CLEAR the queue and stop. */
    public OpResult clear(Actor a, Screen s) {
        OpResult denied = require(s, a, Bits.CAN_EDIT_QUEUE);
        if (denied != null) {
            return denied;
        }
        long now = clock.getAsLong();
        synchronized (s) {
            s.queueUnsafe().clear();
            s.bumpQueueRevision();
            s.setItem(now, -1, PlayState.IDLE);
        }
        queueChanged(s, true);
        return OpResult.OK;
    }

    // ================================================================== reports

    private boolean ownerWatching(Screen s) {
        PlayerSession owner = sessions.get(s.owner());
        return owner != null && owner.isModded() && owner.tracked().contains(s.id());
    }

    private List<UUID> viewers(Screen s) {
        return sessions.trackers(s.id()).stream().map(PlayerSession::uuid).toList();
    }

    /** Evaluates LOCAL-mode autoplay (caller holds the lock). @return whether the item switched */
    private boolean evaluateLocalEndLocked(Screen s, long now, UUID reporter) {
        if (s.endedViewersUnsafe().isEmpty() || s.currentItem() == null) {
            return false;
        }
        boolean trigger;
        if (reporter != null && reporter.equals(s.owner())) {
            trigger = true;
        } else if (s.endedViewersUnsafe().contains(s.owner())) {
            trigger = true;
        } else if (ownerWatching(s)) {
            trigger = false;
        } else {
            LocalAutoplayFallback fallback = config.get().localAutoplayFallback();
            trigger = switch (fallback) {
                case NEVER -> false;
                case FIRST_VIEWER_ENDED -> true;
                case ALL_VIEWERS_ENDED -> {
                    List<UUID> viewers = viewers(s);
                    yield !viewers.isEmpty() && s.endedViewersUnsafe().containsAll(viewers);
                }
            };
        }
        if (!trigger) {
            return false;
        }
        if (!s.autoplay() && s.loop() != LoopMode.ONE) {
            return false;
        }
        onItemEndedLocked(s, now);
        return true;
    }

    /**
     * Handles {@code Report ENDED}.
     *
     * @param viewer reporting player (must track the screen)
     * @param s      screen
     * @param itemId item the client finished
     */
    public void reportEnded(UUID viewer, Screen s, UUID itemId) {
        long now = clock.getAsLong();
        boolean changed = false;
        long queueBefore;
        synchronized (s) {
            if (!itemId.equals(s.currentItem())) {
                return;
            }
            queueBefore = s.queueRevision();
            if (s.mode() == PlaybackMode.LOCAL) {
                s.endedViewersUnsafe().add(viewer);
                changed = evaluateLocalEndLocked(s, now, viewer);
            } else {
                if (s.state() != PlayState.PLAYING) {
                    return;
                }
                QueueItem item = s.currentQueueItem();
                if (item == null) {
                    return;
                }
                boolean plausible;
                if (item.durationMs() > 0 && !item.isLive()) {
                    plausible = s.positionAt(now) >= item.durationMs() - ENDED_TOLERANCE_MS;
                } else {
                    plausible = now - s.itemStartedAt() >= 1000;
                }
                if (plausible) {
                    onItemEndedLocked(s, now);
                    changed = true;
                }
            }
        }
        if (changed) {
            timelineChanged(s, queueBefore);
        }
    }

    /**
     * Handles {@code Report ERROR}: if the owner (or the majority of viewers) reports it, the screen
     * enters {@code ERROR} and skips to the next item after 3 s.
     */
    public void reportError(UUID viewer, String viewerName, Screen s, UUID itemId, String message) {
        long now = clock.getAsLong();
        boolean changed = false;
        QueueItem failed = null;
        boolean skipping = false;
        List<UUID> notify = List.of();
        synchronized (s) {
            if (!itemId.equals(s.currentItem()) || s.pendingSkipAt() != 0 || s.state() == PlayState.ERROR) {
                return;
            }
            s.errorViewersUnsafe().put(viewer, message);
            List<UUID> viewers = viewers(s);
            boolean owner = viewer.equals(s.owner());
            boolean majority = s.errorViewersUnsafe().size() * 2 > Math.max(1, viewers.size());
            if (owner || majority) {
                QueueItem item = s.currentQueueItem();
                logger.warning("Screen " + s.name() + " (" + s.id() + "): playback error on "
                        + (item == null ? itemId : item.url()) + " reported by " + viewerName + ": " + message
                        + (skipLandsOnSameItemLocked(s) ? " - stopping (nothing else to play)" : " - skipping in 3 s"));
                s.reanchor(now, PlayState.ERROR, s.positionAt(now), s.speed());
                boolean skip = !skipLandsOnSameItemLocked(s);
                if (skip) {
                    s.pendingSkip(now + ERROR_SKIP_DELAY_MS, itemId);
                }
                // Something else plays only if another item stays in the queue; skipping the last
                // item with LoopMode.NONE just ends the queue.
                skipping = skip && s.queueUnsafe().size() > 1;
                failed = item;
                notify = viewers;
                changed = true;
            }
        }
        if (changed) {
            playbackChanged(s);
        }
        if (failed != null) {
            errorListener.failed(s, failed, message, notify, skipping);
        }
    }

    /** @param listener receives accepted playback errors (replaces the previous one) */
    public void onError(ErrorListener listener) {
        this.errorListener = listener;
    }

    /**
     * @param message an ERROR report's message
     * @return the {@code minetv.error.*} key the mod puts in front of it ({@code "[minetv.error.private] ..."}),
     *         or {@code null} when there is none
     */
    public static String reportedKey(String message) {
        java.util.regex.Matcher m = REPORTED_KEY.matcher(message == null ? "" : message);
        return m.find() ? m.group(1) : null;
    }

    /**
     * Handles {@code Report METADATA}: fills unknown title / duration / type of an item and
     * rebroadcasts the queue.
     */
    public void reportMetadata(Screen s, UUID itemId, String title, long durationMs, SourceType type) {
        if (durationMs < Protocol.DURATION_LIVE) {
            return;
        }
        synchronized (s) {
            int idx = s.indexOf(itemId);
            if (idx < 0) {
                return;
            }
            QueueItem item = s.queueUnsafe().get(idx);
            String newTitle = item.title().isEmpty() ? title : item.title();
            long newDuration = item.durationMs() == Protocol.DURATION_UNKNOWN ? durationMs : item.durationMs();
            SourceType newType = item.sourceType() == SourceType.UNKNOWN ? type : item.sourceType();
            QueueItem updated = item.withMetadata(newTitle, newDuration, newType);
            if (updated.equals(item)) {
                return;
            }
            s.queueUnsafe().set(idx, updated);
            s.bumpQueueRevision();
        }
        queueChanged(s, false);
    }

    // ================================================================== ticking

    /**
     * Advances every screen whose item ended on the server timeline, performs scheduled error skips
     * and re-evaluates LOCAL fallbacks. Called every 250 ms by {@link AutoplayService}.
     *
     * @param screens all screens
     */
    public void tick(Iterable<Screen> screens) {
        long now = clock.getAsLong();
        for (Screen s : screens) {
            boolean changed = false;
            long queueBefore;
            synchronized (s) {
                queueBefore = s.queueRevision();
                long skipAt = s.pendingSkipAt();
                if (skipAt != 0) {
                    if (now >= skipAt) {
                        UUID failed = s.pendingSkipItem();
                        s.pendingSkip(0, null);
                        // The settings may have changed during the delay: re-check before skipping.
                        if (failed.equals(s.currentItem()) && !skipLandsOnSameItemLocked(s)) {
                            forwardLocked(s, now, false, -1);
                            changed = true;
                        }
                    }
                } else if (s.mode() == PlaybackMode.LOCAL) {
                    changed = evaluateLocalEndLocked(s, now, null);
                } else if (s.state() == PlayState.PLAYING) {
                    QueueItem item = s.currentQueueItem();
                    if (item != null && item.durationMs() > 0 && s.positionAt(now) >= item.durationMs()) {
                        onItemEndedLocked(s, now);
                        changed = true;
                    }
                }
            }
            if (changed) {
                timelineChanged(s, queueBefore);
            }
        }
    }

    /**
     * Restores the timeline after a restart (PROTOCOL.md §11.4). SHARED screens with a non-live item
     * come back PAUSED at the saved position; BROADCAST screens continue PLAYING from the position
     * they had when last saved (nobody could unpause them); live items rejoin the live edge in
     * PLAYING; LOCAL screens keep their current item and clients start it at 0.
     *
     * @param s       restored screen
     * @param savedAt server time the anchor was last written
     */
    public void resumeAfterRestart(Screen s, long savedAt) {
        long now = clock.getAsLong();
        synchronized (s) {
            QueueItem item = s.currentQueueItem();
            if (item == null || !item.itemId().equals(s.currentItem())) {
                s.setItem(now, -1, PlayState.IDLE);
                return;
            }
            if (item.isLive() || s.mode() == PlaybackMode.LOCAL) {
                s.reanchor(now, PlayState.PLAYING, 0, s.speed());
                return;
            }
            // positionAt(savedAt) is the frozen anchor position for PAUSED / ERROR.
            long base = s.positionAt(savedAt);
            long pos = item.durationMs() > 0 ? Math.min(base, item.durationMs()) : base;
            PlayState state = s.mode() == PlaybackMode.BROADCAST ? PlayState.PLAYING : PlayState.PAUSED;
            s.reanchor(now, state, pos, s.speed());
        }
    }
}
