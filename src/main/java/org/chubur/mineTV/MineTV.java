package org.chubur.mineTV;

import io.papermc.paper.plugin.lifecycle.event.types.LifecycleEvents;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import java.util.logging.Level;
import net.kyori.adventure.text.Component;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.bukkit.plugin.java.JavaPlugin;
import org.chubur.mineTV.command.ConfirmationManager;
import org.chubur.mineTV.command.MineTVCommand;
import org.chubur.mineTV.config.ConfigLoader;
import org.chubur.mineTV.config.ConfigMigration;
import org.chubur.mineTV.config.Messages;
import org.chubur.mineTV.config.Translations;
import org.chubur.mineTV.config.PluginConfig;
import org.chubur.mineTV.core.Actor;
import org.chubur.mineTV.core.MineTVCore;
import org.chubur.mineTV.listener.ConnectionListener;
import org.chubur.mineTV.listener.ProtectionListener;
import org.chubur.mineTV.listener.WandListener;
import org.chubur.mineTV.metrics.Metrics;
import org.chubur.mineTV.net.PacketHandler;
import org.chubur.mineTV.net.PaperNetwork;
import org.chubur.mineTV.permission.BukkitLimitResolver;
import org.chubur.mineTV.permission.LuckPermsHook;
import org.chubur.mineTV.playback.AutoplayService;
import org.chubur.mineTV.playback.PlaybackEngine;
import org.chubur.mineTV.protocol.data.QueueItem;
import org.chubur.mineTV.scheduler.PaperTaskScheduler;
import org.chubur.mineTV.scheduler.TaskScheduler;
import org.chubur.mineTV.screen.Screen;
import org.chubur.mineTV.selection.SelectionManager;
import org.chubur.mineTV.selection.WandService;
import org.chubur.mineTV.session.PlayerSession;
import org.chubur.mineTV.storage.Database;
import org.chubur.mineTV.storage.Migrations;
import org.chubur.mineTV.storage.ScreenDao;
import org.chubur.mineTV.storage.StorageService;
import org.chubur.mineTV.tracking.PlayerTicker;

/**
 * MineTV plugin entry point: wires the platform-independent {@link MineTVCore} to Paper
 * (channels, schedulers, listeners, commands, storage).
 */
public final class MineTV extends JavaPlugin {
    private TaskScheduler scheduler;
    private PaperNetwork network;
    private MineTVCore core;
    private StorageService storage;
    private volatile Translations messages;
    private final SelectionManager selections = new SelectionManager();
    private WandService wand;
    private ConfirmationManager confirmations;
    private PlayerTicker ticker;
    private AutoplayService autoplay;
    private ConnectionListener connectionListener;
    private LuckPermsHook luckPerms;
    private Metrics metrics;

    @Override
    public void onEnable() {
        saveDefaultConfig();
        ConfigMigration.migrate(getDataFolder().toPath().resolve("config.yml"), getLogger());
        PluginConfig config = ConfigLoader.load(getConfig(), getLogger());
        messages = Translations.load(this, config.language(), getLogger());
        scheduler = new PaperTaskScheduler(this);
        network = new PaperNetwork(this, scheduler);
        if (getServer().getPluginManager().isPluginEnabled("LuckPerms")) {
            luckPerms = LuckPermsHook.create(this);
        }

        // The pool connects lazily; all database I/O below runs on the async scheduler.
        Database database = new Database(config.database(), getDataFolder());
        storage = new StorageService(database, System::currentTimeMillis, getLogger());
        MineTVCore[] holder = new MineTVCore[1];
        core = new MineTVCore(config, network,
                (uuid, node) -> {
                    Player p = getServer().getPlayer(uuid);
                    return p != null && p.hasPermission(node);
                },
                new BukkitLimitResolver(getServer(), () -> holder[0].config(), luckPerms),
                storage, System::currentTimeMillis, getLogger(),
                bound -> ThreadLocalRandom.current().nextInt(bound));
        holder[0] = core;
        storage.attach(core.registry());

        confirmations = new ConfirmationManager(core::now);
        wand = new WandService(this, core::config, () -> messages);
        ticker = new PlayerTicker(this);
        autoplay = new AutoplayService(core.engine(), core.registry(), getLogger());
        core.engine().onError((screen, item, message, viewers, skipping) ->
                notifyError(item, message, viewers, skipping));
        connectionListener = new ConnectionListener(this);

        network.register(core);
        core.packets().listener(new PacketHandler.Listener() {
            @Override
            public void onModded(PlayerSession session) {
                if (core.config().debug()) {
                    getLogger().info(session.name() + " uses MineTV mod " + session.modVersion());
                }
            }

            @Override
            public void onOutdated(PlayerSession session, int clientVersion) {
                connectionListener.outdated(session, clientVersion);
            }
        });

        getServer().getPluginManager().registerEvents(connectionListener, this);
        getServer().getPluginManager().registerEvents(new WandListener(this), this);
        getServer().getPluginManager().registerEvents(new ProtectionListener(this), this);

        MineTVCommand command = new MineTVCommand(this);
        getLifecycleManager().registerEventHandler(LifecycleEvents.COMMANDS, event ->
                event.registrar().register(command.build().build(), "MineTV video screens", List.of("mtv")));

        if (luckPerms != null) {
            luckPerms.onRecalculate(this, this::permissionsChanged);
        }

        scheduler.async(() -> loadStorage(database));
        for (Player player : getServer().getOnlinePlayers()) {
            scheduler.entity(player, () -> connectionListener.handleJoin(player), null);
        }
        metrics = Metrics.start(this);
    }

    private void loadStorage(Database database) {
        try {
            Migrations.migrate(database, getLogger());
            List<ScreenDao.Stored> stored = storage.dao().loadAll();
            for (ScreenDao.Stored s : stored) {
                Screen screen = Screen.restore(s.snapshot());
                core.registry().add(screen);
                core.engine().resumeAfterRestart(screen, s.savedAt());
                storage.changed(screen, StorageService.PLAYBACK);
            }
            core.markReady();
            storage.start(scheduler);
            autoplay.start(scheduler);
            getLogger().info("Loaded " + stored.size() + " screen(s) from " + (core.config().database().isMysql()
                    ? "MySQL/MariaDB" : "SQLite"));
        } catch (Exception e) {
            getLogger().log(Level.SEVERE, "Cannot open the MineTV database - disabling the plugin", e);
            scheduler.global(() -> getServer().getPluginManager().disablePlugin(this));
        }
    }

    @Override
    public void onDisable() {
        if (autoplay != null) {
            autoplay.stop();
        }
        if (ticker != null) {
            ticker.stopAll();
        }
        if (network != null) {
            network.unregister();
        }
        if (metrics != null) {
            metrics.shutdown();
        }
        if (luckPerms != null) {
            luckPerms.close();
        }
        if (storage != null) {
            // Synchronous final flush is intended here: the server is shutting down.
            storage.shutdown();
        }
        if (scheduler != null) {
            scheduler.cancelAll();
        }
    }

    /** Reloads config and language; pushes new limits to mod players. */
    public void reload() {
        ConfigMigration.migrate(getDataFolder().toPath().resolve("config.yml"), getLogger());
        reloadConfig();
        PluginConfig config = ConfigLoader.load(getConfig(), getLogger());
        if (!config.database().equals(core.config().database())) {
            getLogger().warning("Database settings changed: restart the server to apply them");
        }
        core.config(config);
        messages = Translations.load(this, config.language(), getLogger());
        for (PlayerSession session : core.sessions().modded()) {
            core.sender().send(session.uuid(), core.packets().helloAck(session));
        }
    }

    /** Pushes new bitmasks and the source mask after a player's permissions changed (LuckPerms). */
    private void permissionsChanged(java.util.UUID player) {
        PlayerSession session = core.sessions().get(player);
        if (session == null || !session.isModded()) {
            return;
        }
        core.sender().send(player, core.packets().helloAck(session));
        core.broadcaster().permissionsOf(session, core.registry()::get);
    }

    /** Sends a message to a sender from any thread (players through their entity scheduler). */
    public void tell(CommandSender sender, Component message) {
        if (sender instanceof Player player) {
            scheduler.entity(player, () -> player.sendMessage(message), null);
        } else {
            sender.sendMessage(message);
        }
    }

    /**
     * Tells the players around a screen why its video was skipped or stopped: the error a viewer's mod
     * reported, translated for each of them.
     */
    private void notifyError(QueueItem item, String message, List<UUID> viewers, boolean skipping) {
        String title = item.title().isEmpty() ? item.url() : item.title();
        String shown = title.length() > 64 ? title.substring(0, 61) + "..." : title;
        String key = PlaybackEngine.reportedKey(message);
        for (UUID uuid : viewers) {
            Player player = getServer().getPlayer(uuid);
            if (player == null) {
                continue;
            }
            Messages m = messages.of(player);
            tell(player, m.get(skipping ? "playback.skipped" : "playback.stopped", Messages.text("title", shown),
                    Messages.component("reason", m.playbackError(key))));
        }
    }

    /**
     * Clears a player's wand selection and, for a modded player, removes the outline with an empty
     * {@code Selection} packet.
     *
     * @param player player
     * @param world  dimension key for the packet
     * @return whether there was anything selected
     */
    public boolean clearSelection(Player player, String world) {
        org.chubur.mineTV.selection.Selection previous = selections.get(player.getUniqueId());
        boolean had = previous.pos1() != null || previous.pos2() != null;
        selections.clear(player.getUniqueId());
        PlayerSession session = core.sessions().get(player.getUniqueId());
        if (session != null && session.isModded()) {
            core.sender().send(player.getUniqueId(), new org.chubur.mineTV.protocol.packet.S2CPacket.Selection(
                    world, null, null, false, org.chubur.mineTV.core.ReasonKeys.SEL_INCOMPLETE));
        }
        return had;
    }

    /** Tells the owner (if online) that someone else deleted their screen. */
    public void notifyOwner(Screen screen, Actor by) {
        Player owner = getServer().getPlayer(screen.owner());
        if (owner != null) {
            tell(owner, messages.of(owner).get("protect.deleted-by", Messages.text("name", screen.name()),
                    Messages.text("player", by.name())));
        }
    }

    /** @return core */
    public MineTVCore core() {
        return core;
    }

    /** @return every loaded language; pick one per recipient with {@link Translations#of} */
    public Translations messages() {
        return messages;
    }

    /** @return scheduler */
    public TaskScheduler scheduler() {
        return scheduler;
    }

    /** @return network */
    public PaperNetwork network() {
        return network;
    }

    /** @return selections */
    public SelectionManager selections() {
        return selections;
    }

    /** @return wand */
    public WandService wand() {
        return wand;
    }

    /** @return confirmations */
    public ConfirmationManager confirmations() {
        return confirmations;
    }

    /** @return ticker */
    public PlayerTicker ticker() {
        return ticker;
    }
}
