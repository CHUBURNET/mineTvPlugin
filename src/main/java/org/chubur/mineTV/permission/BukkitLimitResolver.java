package org.chubur.mineTV.permission;

import java.util.UUID;
import java.util.function.Supplier;
import org.bukkit.Server;
import org.bukkit.entity.Player;
import org.bukkit.permissions.PermissionAttachmentInfo;
import org.chubur.mineTV.config.PluginConfig;
import org.chubur.mineTV.core.LimitResolver;

/**
 * Effective screen limit: {@code minetv.limit.unlimited} → LuckPerms meta {@code minetv-limit} (if
 * LuckPerms is present) → highest {@code minetv.limit.<n>} → {@code defaultScreenLimit}.
 */
public final class BukkitLimitResolver implements LimitResolver {

    private final Server server;
    private final Supplier<PluginConfig> config;
    private final LuckPermsHook luckPerms;

    /**
     * @param server    server
     * @param config    config supplier
     * @param luckPerms LuckPerms hook or {@code null}
     */
    public BukkitLimitResolver(Server server, Supplier<PluginConfig> config, LuckPermsHook luckPerms) {
        this.server = server;
        this.config = config;
        this.luckPerms = luckPerms;
    }

    @Override
    public int limitFor(UUID uuid) {
        Player player = server.getPlayer(uuid);
        if (player == null) {
            return config.get().defaultScreenLimit();
        }
        if (player.hasPermission(Nodes.LIMIT_UNLIMITED)) {
            return UNLIMITED;
        }
        if (luckPerms != null) {
            Integer meta = luckPerms.metaLimit(player);
            if (meta != null) {
                return meta;
            }
        }
        int best = -1;
        for (PermissionAttachmentInfo info : player.getEffectivePermissions()) {
            if (!info.getValue()) {
                continue;
            }
            String perm = info.getPermission();
            if (perm.startsWith(Nodes.LIMIT_PREFIX)) {
                try {
                    best = Math.max(best, Integer.parseInt(perm.substring(Nodes.LIMIT_PREFIX.length())));
                } catch (NumberFormatException ignored) {
                    // minetv.limit.unlimited or garbage: not a numeric limit
                }
            }
        }
        return best >= 0 ? best : config.get().defaultScreenLimit();
    }
}
