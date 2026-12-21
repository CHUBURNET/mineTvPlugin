package org.chubur.mineTV.selection;

import java.util.function.Supplier;
import net.kyori.adventure.text.Component;
import org.bukkit.NamespacedKey;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.Plugin;
import org.bukkit.command.CommandSender;
import org.chubur.mineTV.config.Messages;
import org.chubur.mineTV.config.Translations;
import org.chubur.mineTV.config.PluginConfig;

/** Creates and recognises the selection wand (PersistentDataContainer tag {@code minetv:wand}). */
public final class WandService {

    private final NamespacedKey key;
    private final Supplier<PluginConfig> config;
    private final Supplier<Translations> messages;

    /**
     * @param plugin   plugin
     * @param config   config supplier
     * @param messages translations supplier
     */
    public WandService(Plugin plugin, Supplier<PluginConfig> config, Supplier<Translations> messages) {
        this.key = new NamespacedKey(plugin, "wand");
        this.config = config;
        this.messages = messages;
    }

    /**
     * @param receiver player who gets the wand; its name and lore are in their language
     * @return a new tagged wand
     */
    public ItemStack create(CommandSender receiver) {
        Messages m = messages.get().of(receiver);
        ItemStack item = ItemStack.of(config.get().wandMaterial());
        ItemMeta meta = item.getItemMeta();
        meta.displayName(m.get("wand.name"));
        meta.lore(java.util.List.of(m.get("wand.lore1"), m.get("wand.lore2"), m.get("wand.lore3")));
        meta.getPersistentDataContainer().set(key, PersistentDataType.BYTE, (byte) 1);
        item.setItemMeta(meta);
        return item;
    }

    /** @return whether the item acts as the wand under the current config */
    public boolean isWand(ItemStack item) {
        if (item == null || item.getType() != config.get().wandMaterial()) {
            return false;
        }
        if (!config.get().wandRequireTag()) {
            return true;
        }
        return item.hasItemMeta() && item.getItemMeta().getPersistentDataContainer().has(key);
    }

    /** @return a component for logs/tests */
    public Component name() {
        return messages.get().defaults().get("wand.name");
    }
}
