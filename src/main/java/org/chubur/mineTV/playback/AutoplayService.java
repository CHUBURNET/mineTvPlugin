package org.chubur.mineTV.playback;

import java.util.concurrent.TimeUnit;
import java.util.logging.Level;
import java.util.logging.Logger;
import org.chubur.mineTV.scheduler.TaskHandle;
import org.chubur.mineTV.scheduler.TaskScheduler;
import org.chubur.mineTV.screen.ScreenRegistry;

/**
 * The single async ticking service (every 250 ms) that checks all screens for ended items,
 * pending error skips and LOCAL fallbacks. There is deliberately no task per screen.
 */
public final class AutoplayService {

    /** Tick period. */
    public static final long PERIOD_MS = 250;

    private final PlaybackEngine engine;
    private final ScreenRegistry registry;
    private final Logger logger;
    private TaskHandle task;

    /**
     * @param engine   playback engine
     * @param registry screens
     * @param logger   logger
     */
    public AutoplayService(PlaybackEngine engine, ScreenRegistry registry, Logger logger) {
        this.engine = engine;
        this.registry = registry;
        this.logger = logger;
    }

    /** Starts ticking on the async scheduler. */
    public void start(TaskScheduler scheduler) {
        stop();
        task = scheduler.asyncRepeating(this::tickSafely, PERIOD_MS, PERIOD_MS, TimeUnit.MILLISECONDS);
    }

    /** Stops ticking. */
    public void stop() {
        if (task != null) {
            task.cancel();
            task = null;
        }
    }

    private void tickSafely() {
        try {
            engine.tick(registry.all());
        } catch (RuntimeException e) {
            logger.log(Level.SEVERE, "Autoplay tick failed", e);
        }
    }
}
