package org.chubur.mineTV.storage;

import java.sql.Connection;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Queue;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.LongSupplier;
import java.util.logging.Level;
import java.util.logging.Logger;
import org.chubur.mineTV.core.ScreenPersistence;
import org.chubur.mineTV.scheduler.TaskHandle;
import org.chubur.mineTV.scheduler.TaskScheduler;
import org.chubur.mineTV.screen.Screen;
import org.chubur.mineTV.screen.ScreenRegistry;
import org.chubur.mineTV.screen.ScreenSnapshot;

/**
 * Write-through persistence with debouncing. Everything lives in memory; changes only mark a screen
 * dirty. An async task flushes dirty screens every second. Timeline anchors are written at most once
 * per 5 s per screen; on shutdown everything is flushed synchronously.
 */
public final class StorageService implements ScreenPersistence {

    /** Minimum interval between two timeline-only writes of one screen. */
    public static final long PLAYBACK_DEBOUNCE_MS = 5000;

    private final Database db;
    private final ScreenDao dao;
    private volatile ScreenRegistry registry;
    private final LongSupplier clock;
    private final Logger logger;
    private final Map<UUID, Integer> dirty = new ConcurrentHashMap<>();
    private final Map<UUID, Long> lastPlaybackWrite = new ConcurrentHashMap<>();
    private final Queue<UUID> deletions = new ConcurrentLinkedQueue<>();
    private final ReentrantLock flushLock = new ReentrantLock();
    private TaskHandle task = TaskHandle.NONE;

    /**
     * @param db     database
     * @param clock  server wall clock
     * @param logger logger
     */
    public StorageService(Database db, LongSupplier clock, Logger logger) {
        this.db = db;
        this.dao = new ScreenDao(db, logger);
        this.clock = clock;
        this.logger = logger;
    }

    /** Attaches the registry whose screens are persisted (before {@link #start}). */
    public void attach(ScreenRegistry value) {
        this.registry = value;
    }

    /** @return the DAO (load at start-up) */
    public ScreenDao dao() {
        return dao;
    }

    @Override
    public void changed(Screen screen, int flags) {
        dirty.merge(screen.id(), flags, (a, b) -> a | b);
    }

    @Override
    public void deleted(UUID screenId) {
        dirty.remove(screenId);
        deletions.add(screenId);
    }

    /** Starts the periodic async flush. */
    public void start(TaskScheduler scheduler) {
        task = scheduler.asyncRepeating(() -> flush(false), 1, 1, TimeUnit.SECONDS);
    }

    /** Stops the periodic flush and writes everything synchronously (shutdown). */
    public void shutdown() {
        task.cancel();
        for (Screen s : registry.all()) {
            changed(s, PLAYBACK);
        }
        flush(true);
        db.close();
    }

    /**
     * Writes pending changes.
     *
     * @param force ignore the timeline debounce
     */
    public void flush(boolean force) {
        if (!force && !flushLock.tryLock()) {
            return;
        }
        if (force) {
            flushLock.lock();
        }
        try {
            long now = clock.getAsLong();
            List<UUID> deletes = new ArrayList<>();
            for (UUID id; (id = deletions.poll()) != null; ) {
                deletes.add(id);
            }
            if (!deletes.isEmpty()) {
                try (Connection con = db.connection()) {
                    for (UUID id : deletes) {
                        dao.delete(con, id);
                        lastPlaybackWrite.remove(id);
                    }
                } catch (SQLException e) {
                    logger.log(Level.SEVERE, "Failed to delete screens, will retry", e);
                    deletions.addAll(deletes);
                }
            }
            for (UUID id : List.copyOf(dirty.keySet())) {
                Integer flags = dirty.remove(id);
                if (flags == null) {
                    continue;
                }
                if (!force && flags == PLAYBACK
                        && now - lastPlaybackWrite.getOrDefault(id, 0L) < PLAYBACK_DEBOUNCE_MS) {
                    dirty.merge(id, flags, (a, b) -> a | b);
                    continue;
                }
                Screen screen = registry.get(id);
                if (screen == null) {
                    continue;
                }
                ScreenSnapshot snap = screen.snapshot();
                try (Connection con = db.connection()) {
                    boolean autoCommit = con.getAutoCommit();
                    con.setAutoCommit(false);
                    try {
                        if ((flags & (META | PLAYBACK)) != 0) {
                            dao.saveScreen(con, snap, now);
                            lastPlaybackWrite.put(id, now);
                        }
                        if ((flags & QUEUE) != 0) {
                            dao.saveQueue(con, id, snap.queue());
                        }
                        if ((flags & TRUST) != 0) {
                            dao.saveTrusted(con, id, snap.trusted());
                        }
                        con.commit();
                    } catch (SQLException e) {
                        con.rollback();
                        throw e;
                    } finally {
                        con.setAutoCommit(autoCommit);
                    }
                } catch (SQLException e) {
                    logger.log(Level.SEVERE, "Failed to save screen " + id + ", will retry", e);
                    dirty.merge(id, flags, (a, b) -> a | b);
                }
            }
        } finally {
            flushLock.unlock();
        }
    }
}
