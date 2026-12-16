package org.chubur.mineTV.scheduler;

import java.util.concurrent.TimeUnit;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.entity.Entity;

/**
 * Small abstraction over Paper's region-aware schedulers ({@code GlobalRegionScheduler},
 * {@code RegionScheduler}, {@code EntityScheduler}, {@code AsyncScheduler}). These exist on Paper,
 * Purpur and Folia, so one code path serves all three. {@code BukkitScheduler} is never used.
 */
public interface TaskScheduler {

    /** Runs on the global region (Folia) / main thread (Paper) on the next tick. */
    TaskHandle global(Runnable task);

    /** Runs on the global region after a delay in ticks. */
    TaskHandle globalDelayed(Runnable task, long delayTicks);

    /** Runs on the thread owning the location's region. */
    TaskHandle region(Location location, Runnable task);

    /** Runs on the thread owning the chunk's region. */
    TaskHandle region(World world, int chunkX, int chunkZ, Runnable task);

    /**
     * Runs on the entity's scheduler (follows the entity across regions).
     *
     * @param retired run if the entity is removed before the task runs, may be {@code null}
     * @return handle, {@link TaskHandle#NONE} if the entity is already removed
     */
    TaskHandle entity(Entity entity, Runnable task, Runnable retired);

    /** Runs on the entity's scheduler after a delay in ticks. */
    TaskHandle entityDelayed(Entity entity, Runnable task, Runnable retired, long delayTicks);

    /** Repeats on the entity's scheduler. */
    TaskHandle entityRepeating(Entity entity, Runnable task, Runnable retired, long initialDelayTicks,
                               long periodTicks);

    /** Runs asynchronously now. */
    TaskHandle async(Runnable task);

    /** Runs asynchronously after a delay. */
    TaskHandle asyncDelayed(Runnable task, long delay, TimeUnit unit);

    /** Repeats asynchronously. */
    TaskHandle asyncRepeating(Runnable task, long initialDelay, long period, TimeUnit unit);

    /** Cancels every task of the plugin. */
    void cancelAll();
}
