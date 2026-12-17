package org.chubur.mineTV.listener;

import java.util.List;
import org.bukkit.block.Block;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockBurnEvent;
import org.bukkit.event.block.BlockExplodeEvent;
import org.bukkit.event.block.BlockFadeEvent;
import org.bukkit.event.block.BlockIgniteEvent;
import org.bukkit.event.block.BlockPistonExtendEvent;
import org.bukkit.event.block.BlockPistonRetractEvent;
import org.bukkit.event.entity.EntityChangeBlockEvent;
import org.bukkit.event.entity.EntityExplodeEvent;
import org.chubur.mineTV.MineTV;
import org.chubur.mineTV.config.Messages;
import org.chubur.mineTV.core.Actor;
import org.chubur.mineTV.permission.Nodes;
import org.chubur.mineTV.screen.Screen;
import org.chubur.mineTV.screen.Worlds;

/**
 * Protects screen blocks. Breaking by the owner or an admin deletes the whole screen; everything
 * else (other players, explosions, pistons, fire, entities) is cancelled. Runs on the region thread
 * of the event and only reads the thread-safe registry.
 */
public final class ProtectionListener implements Listener {

    private final MineTV plugin;

    /** @param plugin plugin */
    public ProtectionListener(MineTV plugin) {
        this.plugin = plugin;
    }

    private Screen screenAt(Block block) {
        return plugin.core().registry().at(Worlds.key(block.getWorld()), block.getX(), block.getY(), block.getZ());
    }

    /** Breaking a screen block. */
    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onBreak(BlockBreakEvent event) {
        Screen screen = screenAt(event.getBlock());
        if (screen == null) {
            return;
        }
        Player player = event.getPlayer();
        boolean owner = screen.owner().equals(player.getUniqueId());
        if (!owner && !player.hasPermission(Nodes.ADMIN)) {
            event.setCancelled(true);
            player.sendActionBar(plugin.messages().of(player).get("protect.denied"));
            return;
        }
        plugin.core().screens().forceDelete(screen);
        player.sendMessage(plugin.messages().of(player).get("protect.deleted", Messages.text("name", screen.name())));
        plugin.getLogger().info(player.getName() + " deleted screen " + screen.name() + " (" + screen.id()
                + ") by breaking a block");
        if (!owner) {
            plugin.notifyOwner(screen, Actor.player(player.getUniqueId(), player.getName()));
        }
    }

    private void removeScreenBlocks(List<Block> blocks) {
        blocks.removeIf(b -> screenAt(b) != null);
    }

    /** Creeper, TNT, ... */
    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onEntityExplode(EntityExplodeEvent event) {
        removeScreenBlocks(event.blockList());
    }

    /** Beds, respawn anchors, ... */
    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onBlockExplode(BlockExplodeEvent event) {
        removeScreenBlocks(event.blockList());
    }

    /** Pistons pushing screen blocks. */
    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onPistonExtend(BlockPistonExtendEvent event) {
        for (Block b : event.getBlocks()) {
            if (screenAt(b) != null) {
                event.setCancelled(true);
                return;
            }
        }
    }

    /** Sticky pistons pulling screen blocks. */
    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onPistonRetract(BlockPistonRetractEvent event) {
        for (Block b : event.getBlocks()) {
            if (screenAt(b) != null) {
                event.setCancelled(true);
                return;
            }
        }
    }

    /** Fire burning a (flammable) screen block. */
    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onBurn(BlockBurnEvent event) {
        if (screenAt(event.getBlock()) != null) {
            event.setCancelled(true);
        }
    }

    /** Igniting a screen block. */
    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onIgnite(BlockIgniteEvent event) {
        if (screenAt(event.getBlock()) != null) {
            event.setCancelled(true);
        }
    }

    /** Endermen, falling blocks, withers, ravagers, silverfish, ... */
    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onEntityChange(EntityChangeBlockEvent event) {
        if (screenAt(event.getBlock()) != null) {
            event.setCancelled(true);
        }
    }

    /** Blocks that fade (e.g. a screen made of snow, ice or coral). */
    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onFade(BlockFadeEvent event) {
        if (screenAt(event.getBlock()) != null) {
            event.setCancelled(true);
        }
    }
}
