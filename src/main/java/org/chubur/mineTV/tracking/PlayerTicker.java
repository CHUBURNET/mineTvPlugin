package org.chubur.mineTV.tracking;

import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import org.bukkit.Location;
import org.bukkit.entity.Player;
import org.chubur.mineTV.MineTV;
import org.chubur.mineTV.config.PluginConfig;
import org.chubur.mineTV.scheduler.TaskHandle;
import org.chubur.mineTV.screen.Worlds;
import org.chubur.mineTV.session.ModState;
import org.chubur.mineTV.session.PlayerSession;
import org.chubur.mineTV.session.Position;

/**
 * One repeating task per online player on the player's entity scheduler (so it always runs on the
 * thread that owns the player on Folia). Every second it re-evaluates tracking; every
 * {@code particleIntervalTicks} it draws particle outlines for players without the mod.
 */
public final class PlayerTicker {

    /** Ticks between tracking updates (1 s). */
    public static final int TRACKING_PERIOD = 20;

    private final MineTV plugin;
    private final Map<UUID, TaskHandle> tasks = new ConcurrentHashMap<>();

    /** @param plugin plugin */
    public PlayerTicker(MineTV plugin) {
        this.plugin = plugin;
    }

    /** Starts the task of a player (call on join). */
    public void start(Player player) {
        stop(player.getUniqueId());
        int[] counter = {0};
        TaskHandle handle = plugin.scheduler().entityRepeating(player, () -> tick(player, ++counter[0]),
                () -> tasks.remove(player.getUniqueId()), 1, 1);
        tasks.put(player.getUniqueId(), handle);
    }

    /** Stops the task of a player. */
    public void stop(UUID player) {
        TaskHandle handle = tasks.remove(player);
        if (handle != null) {
            handle.cancel();
        }
    }

    /** Stops every task. */
    public void stopAll() {
        tasks.values().forEach(TaskHandle::cancel);
        tasks.clear();
    }

    /** @return the position of a player as a session position (call on the player's thread) */
    public static Position position(Player player) {
        Location l = player.getLocation();
        return new Position(Worlds.key(l.getWorld()), l.getX(), l.getY(), l.getZ());
    }

    /** Re-evaluates tracking now (call on the player's thread: join, teleport, world change). */
    public void refresh(Player player) {
        PlayerSession session = plugin.core().sessions().get(player.getUniqueId());
        if (session != null) {
            plugin.core().tracking().update(session, position(player));
        }
    }

    private void tick(Player player, int counter) {
        PlayerSession session = plugin.core().sessions().get(player.getUniqueId());
        if (session == null) {
            return;
        }
        if (counter % TRACKING_PERIOD == 0) {
            plugin.core().tracking().update(session, position(player));
        }
        PluginConfig config = plugin.core().config();
        ModState state = session.modState();
        if (config.nonModded().particlesEnabled() && (state == ModState.VANILLA || state == ModState.OUTDATED)
                && counter % config.nonModded().particleIntervalTicks() == 0) {
            ParticleOutline.draw(player, plugin.core().registry(), config);
        }
    }
}
