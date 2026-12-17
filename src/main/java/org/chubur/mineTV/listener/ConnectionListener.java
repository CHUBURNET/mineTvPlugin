package org.chubur.mineTV.listener;

import net.kyori.adventure.text.Component;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerChangedWorldEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerRespawnEvent;
import org.bukkit.event.player.PlayerTeleportEvent;
import org.chubur.mineTV.MineTV;
import org.chubur.mineTV.config.Messages;
import org.chubur.mineTV.config.PluginConfig;
import org.chubur.mineTV.core.Actor;
import org.chubur.mineTV.session.ModState;
import org.chubur.mineTV.session.PlayerSession;
import org.chubur.mineTV.tracking.PlayerTicker;

/** Join / quit / movement events: sessions, mod detection and immediate tracking updates. */
public final class ConnectionListener implements Listener {

    private final MineTV plugin;

    /** @param plugin plugin */
    public ConnectionListener(MineTV plugin) {
        this.plugin = plugin;
    }

    /** Opens the session and schedules mod detection. */
    @EventHandler(priority = EventPriority.MONITOR)
    public void onJoin(PlayerJoinEvent event) {
        handleJoin(event.getPlayer());
    }

    /** Also used for players already online when the plugin is enabled. */
    public void handleJoin(Player player) {
        PlayerSession session = plugin.core().sessions().open(player.getUniqueId(), player.getName(),
                plugin.core().now());
        session.position(PlayerTicker.position(player));
        plugin.core().screens().refreshOwnerName(player.getUniqueId(), player.getName());
        plugin.ticker().start(player);
        long delay = plugin.core().config().modDetectionTimeoutSeconds() * 20L;
        plugin.scheduler().entityDelayed(player, () -> detect(player, session), null, delay);
    }

    private void detect(Player player, PlayerSession session) {
        if (session.modState() != ModState.UNKNOWN || !player.isOnline()) {
            return;
        }
        session.modState(ModState.VANILLA);
        PluginConfig.NonModded nm = plugin.core().config().nonModded();
        if (!nm.joinMessageEnabled()) {
            return;
        }
        Messages m = plugin.messages().of(player);
        Component link = nm.showDownloadLink() && !nm.downloadUrl().isBlank()
                ? m.downloadLink(nm.downloadUrl()) : Component.empty();
        player.sendMessage(m.get("join.no-mod", Messages.component("download_link", link)));
    }

    /** Shows the "outdated mod" message (called by the packet handler). */
    public void outdated(PlayerSession session, int clientVersion) {
        Player player = plugin.getServer().getPlayer(session.uuid());
        if (player == null) {
            return;
        }
        PluginConfig.NonModded nm = plugin.core().config().nonModded();
        Messages m = plugin.messages().of(player);
        Component link = nm.showDownloadLink() && !nm.downloadUrl().isBlank()
                ? m.downloadLink(nm.downloadUrl()) : Component.empty();
        plugin.tell(player, m.get("join.outdated", Messages.text("client", clientVersion),
                Messages.text("server", org.chubur.mineTV.protocol.Protocol.VERSION),
                Messages.component("download_link", link)));
    }

    /** Cleans up. */
    @EventHandler(priority = EventPriority.MONITOR)
    public void onQuit(PlayerQuitEvent event) {
        Player player = event.getPlayer();
        plugin.ticker().stop(player.getUniqueId());
        plugin.core().sessions().close(player.getUniqueId());
        plugin.selections().clear(player.getUniqueId());
        plugin.confirmations().clear(player.getUniqueId());
        plugin.network().forget(player.getUniqueId());
    }

    /** Tracking after a teleport (the event fires before the move, so evaluate one tick later). */
    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onTeleport(PlayerTeleportEvent event) {
        Player player = event.getPlayer();
        plugin.scheduler().entityDelayed(player, () -> plugin.ticker().refresh(player), null, 1);
    }

    /** Tracking after a world change. */
    @EventHandler(priority = EventPriority.MONITOR)
    public void onWorldChange(PlayerChangedWorldEvent event) {
        plugin.ticker().refresh(event.getPlayer());
    }

    /** Tracking after a respawn. */
    @EventHandler(priority = EventPriority.MONITOR)
    public void onRespawn(PlayerRespawnEvent event) {
        Player player = event.getPlayer();
        plugin.scheduler().entityDelayed(player, () -> plugin.ticker().refresh(player), null, 1);
    }

    /** @return actor of a player */
    static Actor actor(Player p) {
        return Actor.player(p.getUniqueId(), p.getName());
    }
}
