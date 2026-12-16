package org.chubur.mineTV.permission;

import java.util.Locale;
import java.util.function.Consumer;
import java.util.UUID;
import net.luckperms.api.LuckPerms;
import net.luckperms.api.event.EventSubscription;
import net.luckperms.api.event.user.UserDataRecalculateEvent;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;
import org.bukkit.plugin.RegisteredServiceProvider;

/**
 * Optional LuckPerms integration: reads the {@code minetv-limit} meta value and reports permission
 * recalculations so updated bitmasks can be pushed. Only loaded when LuckPerms is installed.
 */
public final class LuckPermsHook {

    private final LuckPerms api;
    private EventSubscription<UserDataRecalculateEvent> subscription;

    private LuckPermsHook(LuckPerms api) {
        this.api = api;
    }

    /**
     * @param plugin plugin
     * @return the hook, or {@code null} if LuckPerms is not available
     */
    public static LuckPermsHook create(Plugin plugin) {
        if (plugin.getServer().getPluginManager().getPlugin("LuckPerms") == null) {
            return null;
        }
        RegisteredServiceProvider<LuckPerms> provider =
                plugin.getServer().getServicesManager().getRegistration(LuckPerms.class);
        return provider == null ? null : new LuckPermsHook(provider.getProvider());
    }

    /**
     * @param player online player
     * @return the meta limit ({@code unlimited}, {@code -1} = unlimited), or {@code null} if unset/invalid
     */
    public Integer metaLimit(Player player) {
        String value = api.getPlayerAdapter(Player.class).getMetaData(player).getMetaValue(Nodes.META_LIMIT);
        if (value == null) {
            return null;
        }
        String v = value.trim().toLowerCase(Locale.ROOT);
        if (v.equals("unlimited") || v.equals("-1")) {
            return Integer.MAX_VALUE;
        }
        try {
            return Math.max(0, Integer.parseInt(v));
        } catch (NumberFormatException e) {
            return null;
        }
    }

    /** Subscribes to permission recalculations of users. */
    public void onRecalculate(Plugin plugin, Consumer<UUID> listener) {
        subscription = api.getEventBus().subscribe(plugin, UserDataRecalculateEvent.class,
                e -> listener.accept(e.getUser().getUniqueId()));
    }

    /** Unsubscribes. */
    public void close() {
        if (subscription != null) {
            subscription.close();
        }
    }
}
