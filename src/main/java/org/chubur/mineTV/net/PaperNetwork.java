package org.chubur.mineTV.net;

import java.util.Map;
import java.util.Queue;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.logging.Level;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;
import org.bukkit.plugin.messaging.PluginMessageListener;
import org.chubur.mineTV.core.MineTVCore;
import org.chubur.mineTV.core.PacketSender;
import org.chubur.mineTV.protocol.Protocol;
import org.chubur.mineTV.protocol.ProtocolException;
import org.chubur.mineTV.protocol.packet.PacketCodec;
import org.chubur.mineTV.protocol.packet.S2CPacket;
import org.chubur.mineTV.scheduler.TaskScheduler;

/**
 * Plugin-channel I/O on {@code minetv:main}.
 *
 * <p>Outbound packets are encoded on the calling thread, appended to a per-player FIFO queue and
 * written by one task on the player's entity scheduler, which keeps per-player ordering and follows
 * the player across regions on Folia. {@code ClockPong} bypasses the queue
 * ({@link #sendNow}) so the server timestamp is not delayed by a tick.
 */
public final class PaperNetwork implements PacketSender, PluginMessageListener {

    private static final class Outbox {
        final Queue<byte[]> queue = new ConcurrentLinkedQueue<>();
        final AtomicBoolean scheduled = new AtomicBoolean();
    }

    private final Plugin plugin;
    private final TaskScheduler scheduler;
    private final Map<UUID, Outbox> outboxes = new ConcurrentHashMap<>();
    private volatile MineTVCore core;

    /**
     * @param plugin    plugin
     * @param scheduler scheduler
     */
    public PaperNetwork(Plugin plugin, TaskScheduler scheduler) {
        this.plugin = plugin;
        this.scheduler = scheduler;
    }

    /** Registers the channel in both directions. */
    public void register(MineTVCore value) {
        this.core = value;
        plugin.getServer().getMessenger().registerOutgoingPluginChannel(plugin, Protocol.CHANNEL);
        plugin.getServer().getMessenger().registerIncomingPluginChannel(plugin, Protocol.CHANNEL, this);
    }

    /** Unregisters the channel. */
    public void unregister() {
        plugin.getServer().getMessenger().unregisterIncomingPluginChannel(plugin, Protocol.CHANNEL, this);
        plugin.getServer().getMessenger().unregisterOutgoingPluginChannel(plugin, Protocol.CHANNEL);
    }

    /** Drops pending packets of a player who left. */
    public void forget(UUID player) {
        outboxes.remove(player);
    }

    @Override
    public void onPluginMessageReceived(String channel, Player player, byte[] message) {
        MineTVCore c = core;
        if (c == null || !Protocol.CHANNEL.equals(channel)) {
            return;
        }
        c.packets().handle(player.getUniqueId(), player.getName(), message);
    }

    private static byte[] encode(S2CPacket packet) {
        return PacketCodec.encode(packet);
    }

    @Override
    public void send(UUID playerId, S2CPacket packet) {
        byte[] bytes;
        try {
            bytes = encode(packet);
        } catch (ProtocolException e) {
            plugin.getLogger().log(Level.SEVERE, "Cannot encode " + packet.getClass().getSimpleName(), e);
            return;
        }
        Player player = plugin.getServer().getPlayer(playerId);
        if (player == null) {
            return;
        }
        Outbox box = outboxes.computeIfAbsent(playerId, k -> new Outbox());
        box.queue.add(bytes);
        if (box.scheduled.compareAndSet(false, true)) {
            scheduler.entity(player, () -> drain(player, box), () -> outboxes.remove(playerId));
        }
    }

    private void drain(Player player, Outbox box) {
        box.scheduled.set(false);
        for (byte[] bytes; (bytes = box.queue.poll()) != null; ) {
            if (player.isOnline()) {
                player.sendPluginMessage(plugin, Protocol.CHANNEL, bytes);
            }
        }
        // A packet added after the poll loop but before scheduled was reset is picked up here.
        if (!box.queue.isEmpty() && box.scheduled.compareAndSet(false, true)) {
            scheduler.entity(player, () -> drain(player, box), null);
        }
    }

    @Override
    public void sendNow(UUID playerId, S2CPacket packet) {
        Player player = plugin.getServer().getPlayer(playerId);
        if (player != null && player.isOnline()) {
            // Netty's channel write is thread-safe; answering immediately keeps clock samples accurate.
            player.sendPluginMessage(plugin, Protocol.CHANNEL, encode(packet));
        }
    }
}
