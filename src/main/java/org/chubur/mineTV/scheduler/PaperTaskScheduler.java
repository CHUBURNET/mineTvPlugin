package org.chubur.mineTV.scheduler;

import io.papermc.paper.threadedregions.scheduler.ScheduledTask;
import java.util.concurrent.TimeUnit;
import org.bukkit.Location;
import org.bukkit.Server;
import org.bukkit.World;
import org.bukkit.entity.Entity;
import org.bukkit.plugin.Plugin;

/** {@link TaskScheduler} backed by Paper's region-aware schedulers. */
public final class PaperTaskScheduler implements TaskScheduler {

    private final Plugin plugin;
    private final Server server;

    /** @param plugin owning plugin */
    public PaperTaskScheduler(Plugin plugin) {
        this.plugin = plugin;
        this.server = plugin.getServer();
    }

    private static TaskHandle wrap(ScheduledTask task) {
        return task == null ? TaskHandle.NONE : task::cancel;
    }

    @Override
    public TaskHandle global(Runnable task) {
        return wrap(server.getGlobalRegionScheduler().run(plugin, t -> task.run()));
    }

    @Override
    public TaskHandle globalDelayed(Runnable task, long delayTicks) {
        return wrap(server.getGlobalRegionScheduler().runDelayed(plugin, t -> task.run(), Math.max(1, delayTicks)));
    }

    @Override
    public TaskHandle region(Location location, Runnable task) {
        return wrap(server.getRegionScheduler().run(plugin, location, t -> task.run()));
    }

    @Override
    public TaskHandle region(World world, int chunkX, int chunkZ, Runnable task) {
        return wrap(server.getRegionScheduler().run(plugin, world, chunkX, chunkZ, t -> task.run()));
    }

    @Override
    public TaskHandle entity(Entity entity, Runnable task, Runnable retired) {
        return wrap(entity.getScheduler().run(plugin, t -> task.run(), retired));
    }

    @Override
    public TaskHandle entityDelayed(Entity entity, Runnable task, Runnable retired, long delayTicks) {
        return wrap(entity.getScheduler().runDelayed(plugin, t -> task.run(), retired, Math.max(1, delayTicks)));
    }

    @Override
    public TaskHandle entityRepeating(Entity entity, Runnable task, Runnable retired, long initialDelayTicks,
                                      long periodTicks) {
        return wrap(entity.getScheduler().runAtFixedRate(plugin, t -> task.run(), retired,
                Math.max(1, initialDelayTicks), Math.max(1, periodTicks)));
    }

    @Override
    public TaskHandle async(Runnable task) {
        return wrap(server.getAsyncScheduler().runNow(plugin, t -> task.run()));
    }

    @Override
    public TaskHandle asyncDelayed(Runnable task, long delay, TimeUnit unit) {
        return wrap(server.getAsyncScheduler().runDelayed(plugin, t -> task.run(), delay, unit));
    }

    @Override
    public TaskHandle asyncRepeating(Runnable task, long initialDelay, long period, TimeUnit unit) {
        return wrap(server.getAsyncScheduler().runAtFixedRate(plugin, t -> task.run(), Math.max(1, initialDelay),
                period, unit));
    }

    @Override
    public void cancelAll() {
        server.getGlobalRegionScheduler().cancelTasks(plugin);
        server.getAsyncScheduler().cancelTasks(plugin);
    }
}
