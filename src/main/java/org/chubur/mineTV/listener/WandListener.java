package org.chubur.mineTV.listener;

import org.bukkit.block.Block;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.chubur.mineTV.MineTV;
import org.chubur.mineTV.config.Messages;
import org.chubur.mineTV.permission.Nodes;
import org.chubur.mineTV.protocol.data.BlockPos;
import org.chubur.mineTV.protocol.packet.S2CPacket;
import org.chubur.mineTV.screen.Cuboid;
import org.chubur.mineTV.screen.Worlds;
import org.chubur.mineTV.selection.Selection;
import org.chubur.mineTV.selection.SelectionManager;
import org.chubur.mineTV.session.PlayerSession;

/**
 * Wand clicks: left click sets point 1, right click point 2. The event is cancelled only when the
 * clicked block is a screen material, so the wand keeps working as a normal tool otherwise.
 */
public final class WandListener implements Listener {

    private final MineTV plugin;

    /** @param plugin plugin */
    public WandListener(MineTV plugin) {
        this.plugin = plugin;
    }

    /** Handles wand clicks. */
    @EventHandler(priority = EventPriority.HIGH)
    public void onInteract(PlayerInteractEvent event) {
        if (event.getHand() != EquipmentSlot.HAND) {
            return;
        }
        Action action = event.getAction();
        if (action != Action.LEFT_CLICK_BLOCK && action != Action.RIGHT_CLICK_BLOCK) {
            return;
        }
        Block block = event.getClickedBlock();
        Player player = event.getPlayer();
        if (block == null || !plugin.wand().isWand(event.getItem()) || !player.hasPermission(Nodes.CREATE)) {
            return;
        }
        if (plugin.core().config().screenMaterials().contains(block.getType())) {
            event.setCancelled(true);
        }
        boolean first = action == Action.LEFT_CLICK_BLOCK;
        String world = Worlds.key(block.getWorld());
        BlockPos pos = new BlockPos(block.getX(), block.getY(), block.getZ());
        Selection previous = plugin.selections().get(player.getUniqueId());
        if (pos.equals(first ? previous.pos1() : previous.pos2())
                && world.equals(first ? previous.world1() : previous.world2())) {
            return; // repeated click on the same block (e.g. holding the button)
        }
        Selection sel = plugin.selections().update(player.getUniqueId(),
                s -> first ? s.withPos1(world, pos) : s.withPos2(world, pos));

        S2CPacket.Selection packet = SelectionManager.packet(sel, plugin.core().config(), plugin.core().registry(),
                world);
        PlayerSession session = plugin.core().sessions().get(player.getUniqueId());
        if (session != null && session.isModded()) {
            plugin.core().sender().send(player.getUniqueId(), packet);
        }
        Messages m = plugin.messages();
        player.sendMessage(m.get(first ? "selection.pos1" : "selection.pos2",
                Messages.text("x", pos.x()), Messages.text("y", pos.y()), Messages.text("z", pos.z())));
        if (sel.pos1() != null && sel.pos2() != null) {
            if (packet.valid()) {
                Cuboid box = Cuboid.of(sel.pos1().x(), sel.pos1().y(), sel.pos1().z(), sel.pos2().x(),
                        sel.pos2().y(), sel.pos2().z());
                player.sendActionBar(m.get("selection.ready", Messages.text("width", Math.max(box.sizeX(),
                        box.sizeZ())), Messages.text("height", box.sizeY() == 1 ? Math.min(box.sizeX(), box.sizeZ())
                        : box.sizeY())));
            } else {
                player.sendActionBar(m.reason(packet.problem(),
                        Messages.text("max_width", plugin.core().config().maxWidth()),
                        Messages.text("max_height", plugin.core().config().maxHeight())));
            }
        }
    }
}
