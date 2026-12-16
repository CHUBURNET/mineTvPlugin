package org.chubur.mineTV.selection;

import java.util.function.Supplier;
import net.kyori.adventure.text.Component;
import org.bukkit.NamespacedKey;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.Plugin;
import org.chubur.mineTV.config.Messages;
import org.chubur.mineTV.config.PluginConfig;

/** Creates and recognises the selection wand (PersistentDataContainer tag {@code minetv:wand}). */
public final class WandService {

    private final NamespacedKey key;
    private final Supplier<PluginConfig> config;
    private final Supplier<Messages> messages;

    /**
     * @param plugin   plugin
     * @param config   config supplier
     * @param messages messages supplier
     */
    public WandService(Plugin plugin, Supplier<PluginConfig> config, Supplier<Messages> messages) {
        this.key = new NamespacedKey(plugin, "wand");
        this.config = config;
        this.messages = messages;
    }

    /** @return a new tagged wand */
    public ItemStack create() {
        ItemStack item = ItemStack.of(config.get().wandMaterial());
        ItemMeta meta = item.getItemMeta();
        meta.displayName(messages.get().get("wand.name"));
        meta.lore(java.util.List.of(messages.get().get("wand.lore1"), messages.get().get("wand.lore2")));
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
        return messages.get().get("wand.name");
    }
}
