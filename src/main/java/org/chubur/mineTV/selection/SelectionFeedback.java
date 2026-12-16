package org.chubur.mineTV.selection;

import net.kyori.adventure.text.Component;
import org.chubur.mineTV.config.Messages;
import org.chubur.mineTV.config.PluginConfig;
import org.chubur.mineTV.protocol.packet.S2CPacket;
import org.chubur.mineTV.screen.Cuboid;

/**
 * The one action-bar line a player gets after a wand click (PROTOCOL.md §10.1, v2). The mod draws
 * the outline without any text, so the server shows the reason, with details such as the maximum
 * size, to every player, with or without the mod.
 */
public final class SelectionFeedback {

    private SelectionFeedback() {
    }

    /**
     * @param messages messages
     * @param sel      selection after the click
     * @param packet   the {@code Selection} packet built for it
     * @param config   config (size limits)
     * @return the action-bar line: the size when valid, otherwise the detailed reason
     */
    public static Component actionBar(Messages messages, Selection sel, S2CPacket.Selection packet,
                                      PluginConfig config) {
        if (packet.valid()) {
            Cuboid box = Cuboid.of(sel.pos1().x(), sel.pos1().y(), sel.pos1().z(), sel.pos2().x(), sel.pos2().y(),
                    sel.pos2().z());
            int width = Math.max(box.sizeX(), box.sizeZ());
            int height = box.sizeY() == 1 ? Math.min(box.sizeX(), box.sizeZ()) : box.sizeY();
            return messages.get("selection.ready", Messages.text("width", width), Messages.text("height", height));
        }
        return messages.reason(packet.problem(),
                Messages.text("max_width", config.maxWidth()),
                Messages.text("max_height", config.maxHeight()));
    }
}
