package org.chubur.mineTV.command;

import com.mojang.brigadier.Command;
import com.mojang.brigadier.arguments.FloatArgumentType;
import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.builder.ArgumentBuilder;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.context.CommandContext;
import com.mojang.brigadier.suggestion.Suggestions;
import com.mojang.brigadier.suggestion.SuggestionsBuilder;
import io.papermc.paper.command.brigadier.CommandSourceStack;
import io.papermc.paper.command.brigadier.Commands;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.function.Predicate;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.event.ClickEvent;
import net.kyori.adventure.text.event.HoverEvent;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.OfflinePlayer;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.bukkit.util.Vector;
import org.chubur.mineTV.MineTV;
import org.chubur.mineTV.config.Messages;
import org.chubur.mineTV.config.PluginConfig;
import org.chubur.mineTV.core.Actor;
import org.chubur.mineTV.core.LimitResolver;
import org.chubur.mineTV.core.MineTVCore;
import org.chubur.mineTV.core.OpResult;
import org.chubur.mineTV.core.ReasonKeys;
import org.chubur.mineTV.permission.Nodes;
import org.chubur.mineTV.playback.PlaybackEngine;
import org.chubur.mineTV.protocol.Protocol;
import org.chubur.mineTV.protocol.data.PlaybackState;
import org.chubur.mineTV.protocol.data.QueueItem;
import org.chubur.mineTV.protocol.packet.S2CPacket;
import org.chubur.mineTV.protocol.type.AudioMode;
import org.chubur.mineTV.protocol.type.ClientSettingKey;
import org.chubur.mineTV.protocol.type.Facing;
import org.chubur.mineTV.protocol.type.FitMode;
import org.chubur.mineTV.protocol.type.LoopMode;
import org.chubur.mineTV.protocol.type.PlaybackMode;
import org.chubur.mineTV.screen.Cuboid;
import org.chubur.mineTV.screen.FacingResolver;
import org.chubur.mineTV.screen.Screen;
import org.chubur.mineTV.screen.ScreenService;
import org.chubur.mineTV.screen.Worlds;
import org.chubur.mineTV.selection.Selection;
import org.chubur.mineTV.selection.SelectionValidator;
import org.chubur.mineTV.session.PlayerSession;
import org.chubur.mineTV.source.YouTubeLinks;

/**
 * {@code /minetv} ({@code /mtv}) built with Paper's Brigadier API. Every command that acts on a
 * screen accepts {@code --screen <id|name>}; without it the screen the player looks at (ray-cast up
 * to 64 blocks) is used. Queue indexes in commands are 1-based.
 */
public final class MineTVCommand {

    /** Ray-cast distance for "the screen the player is looking at". */
    public static final double LOOK_DISTANCE = 64;

    private static final List<String> QUALITIES = List.of("auto", "2160p", "1440p", "1080p", "720p", "480p", "360p",
            "240p", "144p");
    private static final List<String> LANGS = List.of("en", "ru", "uk", "de", "fr", "es", "it", "pt", "pl", "ja",
            "ko", "zh");

    /** Action on a resolved screen. */
    @FunctionalInterface
    private interface ScreenAction {
        void run(CommandContext<CommandSourceStack> ctx, CommandSender sender, Actor actor, Screen screen);
    }

    private final MineTV plugin;

    /** @param plugin plugin */
    public MineTVCommand(MineTV plugin) {
        this.plugin = plugin;
    }

    private MineTVCore core() {
        return plugin.core();
    }

    /** @return the messages in the recipient's language (the client locale for players) */
    private Messages msg(CommandSender recipient) {
        return plugin.messages().of(recipient);
    }

    // ================================================================== tree

    /** @return the root node */
    public LiteralArgumentBuilder<CommandSourceStack> build() {
        LiteralArgumentBuilder<CommandSourceStack> root = Commands.literal("minetv")
                .requires(perm(Nodes.USE).or(perm(Nodes.CREATE)).or(perm(Nodes.ADMIN)).or(perm(Nodes.RELOAD)))
                .executes(this::help);
        root.then(Commands.literal("help").executes(this::help));

        root.then(Commands.literal("wand").requires(perm(Nodes.CREATE)).executes(this::wand)
                .then(Commands.literal("clear").executes(this::wandClear)));
        root.then(Commands.literal("deselect").requires(perm(Nodes.CREATE)).executes(this::wandClear));
        root.then(Commands.literal("create").requires(perm(Nodes.CREATE))
                .executes(ctx -> create(ctx, null))
                .then(Commands.argument("name", StringArgumentType.greedyString())
                        .executes(ctx -> create(ctx, StringArgumentType.getString(ctx, "name")))));
        root.then(screenCommand("delete", Nodes.USE, this::delete));
        root.then(Commands.literal("confirm").executes(this::confirm));
        root.then(Commands.literal("list").requires(perm(Nodes.USE))
                .executes(ctx -> list(ctx, null))
                .then(Commands.argument("player", StringArgumentType.word()).suggests(this::suggestPlayers)
                        .executes(ctx -> list(ctx, StringArgumentType.getString(ctx, "player")))));
        root.then(screenCommand("info", Nodes.USE, this::info));
        root.then(greedyScreenCommand("rename", "name", Nodes.USE, (ctx, s, a, screen, text) ->
                result(s, core().screens().rename(a, screen, text), "cmd.renamed", Messages.text("name", text))));
        root.then(screenCommand("flip", Nodes.USE, (ctx, s, a, screen) ->
                result(s, core().screens().flip(a, screen), "cmd.flipped",
                        Messages.text("facing", screen.facing().name().toLowerCase(Locale.ROOT)))));
        root.then(screenCommand("lock", Nodes.USE, (ctx, s, a, screen) ->
                result(s, core().screens().setLocked(a, screen, true), "cmd.locked")));
        root.then(screenCommand("unlock", Nodes.USE, (ctx, s, a, screen) ->
                result(s, core().screens().setLocked(a, screen, false), "cmd.unlocked")));
        root.then(playerScreenCommand("trust", true));
        root.then(playerScreenCommand("untrust", false));

        root.then(greedyScreenCommand("url", "url", Nodes.USE, (ctx, s, a, screen, url) ->
                addUrl(s, a, screen, url, true)));
        root.then(queueCommand());

        root.then(screenCommand("play", Nodes.USE, (ctx, s, a, screen) -> timeline(s, a, screen,
                ClientSettingKey.LOCAL_PLAY, "", () -> core().engine().play(a, screen), "cmd.played", false)));
        root.then(screenCommand("pause", Nodes.USE, (ctx, s, a, screen) -> timeline(s, a, screen,
                ClientSettingKey.LOCAL_PAUSE, "", () -> core().engine().pause(a, screen), "cmd.paused", true)));
        root.then(screenCommand("next", Nodes.USE, (ctx, s, a, screen) ->
                result(s, core().engine().next(a, screen), "cmd.next")));
        root.then(screenCommand("prev", Nodes.USE, (ctx, s, a, screen) -> prev(s, a, screen)));
        root.then(greedyScreenCommand("seek", "time", Nodes.USE, this::seek));
        root.then(argScreenCommand("speed", Commands.argument("speed",
                FloatArgumentType.floatArg(Protocol.MIN_SPEED, Protocol.MAX_SPEED)).suggests((c, b) ->
                suggest(b, List.of("0.25", "0.5", "0.75", "1", "1.25", "1.5", "2"))), Nodes.USE, (ctx, s, a, screen) -> {
                    float speed = FloatArgumentType.getFloat(ctx, "speed");
                    timeline(s, a, screen, ClientSettingKey.LOCAL_SPEED, Float.toString(speed),
                            () -> core().engine().setSpeed(a, screen, speed), "cmd.speed", true,
                            Messages.text("speed", speed));
                }));

        root.then(enumCommand("mode", PlaybackMode.class, (ctx, s, a, screen, v) ->
                result(s, core().engine().setMode(a, screen, v), "cmd.mode", Messages.text("value", lower(v)))));
        root.then(enumCommand("loop", LoopMode.class, (ctx, s, a, screen, v) ->
                result(s, core().screens().setLoop(a, screen, v), "cmd.loop", Messages.text("value", lower(v)))));
        root.then(toggleCommand("shuffle", (s, a, screen, v) -> result(s, core().screens().setShuffle(a, screen, v),
                v ? "cmd.shuffle-on" : "cmd.shuffle-off")));
        root.then(toggleCommand("autoplay", (s, a, screen, v) -> result(s,
                core().screens().setAutoplay(a, screen, v), v ? "cmd.autoplay-on" : "cmd.autoplay-off")));
        root.then(enumCommand("audio", AudioMode.class, (ctx, s, a, screen, v) ->
                result(s, core().screens().setAudioMode(a, screen, v), "cmd.audio", Messages.text("value", lower(v)))));
        root.then(argScreenCommand("radius", Commands.argument("blocks", FloatArgumentType.floatArg(0.5f, 4096f)),
                Nodes.USE, (ctx, s, a, screen) -> {
                    float r = FloatArgumentType.getFloat(ctx, "blocks");
                    result(s, core().screens().setRadius(a, screen, r), "cmd.radius", Messages.text("value", r),
                            Messages.text("max", core().config().maxRadius()));
                }));
        root.then(enumCommand("fit", FitMode.class, (ctx, s, a, screen, v) ->
                result(s, core().screens().setFit(a, screen, v), "cmd.fit", Messages.text("value", lower(v)))));
        root.then(rotateCommand());

        root.then(clientSettingCommand("volume", Commands.argument("value", IntegerArgumentType.integer(0, 200)),
                ClientSettingKey.VOLUME, ctx -> String.valueOf(IntegerArgumentType.getInteger(ctx, "value"))));
        root.then(clientSettingCommand("quality", Commands.argument("value", StringArgumentType.word())
                        .suggests((c, b) -> suggest(b, QUALITIES)), ClientSettingKey.QUALITY,
                ctx -> SettingValues.quality(StringArgumentType.getString(ctx, "value"))));
        root.then(clientSettingCommand("subtitles", Commands.argument("value", StringArgumentType.word())
                        .suggests((c, b) -> suggest(b, concat("off", LANGS))), ClientSettingKey.SUBTITLES,
                ctx -> SettingValues.language(StringArgumentType.getString(ctx, "value"), "off")));
        root.then(clientSettingCommand("audiotrack", Commands.argument("value", StringArgumentType.word())
                        .suggests((c, b) -> suggest(b, concat("default", LANGS))), ClientSettingKey.AUDIO_TRACK,
                ctx -> SettingValues.language(StringArgumentType.getString(ctx, "value"), "default")));

        root.then(Commands.literal("reload").requires(perm(Nodes.RELOAD)).executes(ctx -> {
            plugin.reload();
            ctx.getSource().getSender().sendMessage(msg(ctx.getSource().getSender()).get("cmd.reloaded"));
            return Command.SINGLE_SUCCESS;
        }));
        return root;
    }

    private static Predicate<CommandSourceStack> perm(String node) {
        return src -> src.getSender().hasPermission(node);
    }

    private static List<String> concat(String first, List<String> rest) {
        List<String> list = new ArrayList<>(rest.size() + 1);
        list.add(first);
        list.addAll(rest);
        return list;
    }

    /**
     * A shown value (state, picture side) in the recipient's language: {@code values.<group>.<name>}.
     * Values typed in commands (mode, loop, fit, audio, source) stay as they are typed.
     */
    private String value(CommandSender recipient, String group, Enum<?> e) {
        return msg(recipient).raw("values." + group + "." + lower(e));
    }

    private static String lower(Enum<?> e) {
        return e.name().toLowerCase(Locale.ROOT);
    }

    // ================================================================== builders

    /** {@code <name> [--screen <id|name>]}. */
    private LiteralArgumentBuilder<CommandSourceStack> screenCommand(String name, String node, ScreenAction action) {
        return Commands.literal(name).requires(perm(node))
                .executes(ctx -> withScreen(ctx, null, action))
                .then(screenFlag(action));
    }

    /** {@code <name> <arg> [--screen <id|name>]}. */
    private LiteralArgumentBuilder<CommandSourceStack> argScreenCommand(String name,
            ArgumentBuilder<CommandSourceStack, ?> argument, String node, ScreenAction action) {
        return Commands.literal(name).requires(perm(node))
                .then(argument.executes(ctx -> withScreen(ctx, null, action)).then(screenFlag(action)));
    }

    private ArgumentBuilder<CommandSourceStack, ?> screenFlag(ScreenAction action) {
        return Commands.literal(CommandFlags.SCREEN)
                .then(Commands.argument("screen", StringArgumentType.string()).suggests(this::suggestScreens)
                        .executes(ctx -> withScreen(ctx, StringArgumentType.getString(ctx, "screen"), action)));
    }

    @FunctionalInterface
    private interface GreedyAction {
        void run(CommandContext<CommandSourceStack> ctx, CommandSender sender, Actor actor, Screen screen,
                 String text);
    }

    /** {@code <name> <text...> [--screen <id|name>]} where the text may contain any character. */
    private LiteralArgumentBuilder<CommandSourceStack> greedyScreenCommand(String name, String argName, String node,
                                                                         GreedyAction action) {
        return Commands.literal(name).requires(perm(node))
                .then(Commands.argument(argName, StringArgumentType.greedyString()).suggests(this::suggestGreedyFlag)
                        .executes(ctx -> {
                            CommandFlags.Parsed parsed = CommandFlags.parse(StringArgumentType.getString(ctx, argName));
                            if (parsed.main().isEmpty()) {
                                ctx.getSource().getSender().sendMessage(msg(ctx.getSource().getSender()).get("cmd.missing-argument"));
                                return 0;
                            }
                            return withScreen(ctx, parsed.screen(),
                                    (c, s, a, screen) -> action.run(c, s, a, screen, parsed.main()));
                        }));
    }

    @FunctionalInterface
    private interface EnumAction<E extends Enum<E>> {
        void run(CommandContext<CommandSourceStack> ctx, CommandSender sender, Actor actor, Screen screen, E value);
    }

    private <E extends Enum<E>> LiteralArgumentBuilder<CommandSourceStack> enumCommand(String name, Class<E> type,
                                                                                    EnumAction<E> action) {
        List<String> values = java.util.Arrays.stream(type.getEnumConstants()).map(MineTVCommand::lower).toList();
        return argScreenCommand(name, Commands.argument("value", StringArgumentType.word())
                .suggests((c, b) -> suggest(b, values)), Nodes.USE, (ctx, s, a, screen) -> {
                    String raw = StringArgumentType.getString(ctx, "value");
                    E value;
                    try {
                        value = Enum.valueOf(type, raw.toUpperCase(Locale.ROOT));
                    } catch (IllegalArgumentException e) {
                        s.sendMessage(msg(s).get("cmd.invalid-choice", Messages.text("value", raw),
                                Messages.text("choices", String.join(", ", values))));
                        return;
                    }
                    action.run(ctx, s, a, screen, value);
                });
    }

    @FunctionalInterface
    private interface ToggleAction {
        void run(CommandSender sender, Actor actor, Screen screen, boolean value);
    }

    private LiteralArgumentBuilder<CommandSourceStack> toggleCommand(String name, ToggleAction action) {
        return argScreenCommand(name, Commands.argument("value", StringArgumentType.word())
                .suggests((c, b) -> suggest(b, List.of("on", "off"))), Nodes.USE, (ctx, s, a, screen) -> {
                    String raw = StringArgumentType.getString(ctx, "value").toLowerCase(Locale.ROOT);
                    Boolean value = switch (raw) {
                        case "on", "true", "yes" -> Boolean.TRUE;
                        case "off", "false", "no" -> Boolean.FALSE;
                        default -> null;
                    };
                    if (value == null) {
                        s.sendMessage(msg(s).get("cmd.invalid-choice", Messages.text("value", raw),
                                Messages.text("choices", "on, off")));
                        return;
                    }
                    action.run(s, a, screen, value);
                });
    }

    private LiteralArgumentBuilder<CommandSourceStack> playerScreenCommand(String name, boolean trust) {
        return argScreenCommand(name, Commands.argument("player", StringArgumentType.word())
                .suggests(this::suggestPlayers), Nodes.USE, (ctx, s, a, screen) -> {
                    String target = StringArgumentType.getString(ctx, "player");
                    OfflinePlayer op = Bukkit.getPlayerExact(target);
                    if (op == null) {
                        op = Bukkit.getOfflinePlayerIfCached(target);
                    }
                    if (op == null) {
                        s.sendMessage(msg(s).get("cmd.unknown-player", Messages.text("player", target)));
                        return;
                    }
                    UUID id = op.getUniqueId();
                    OpResult r = trust ? core().screens().trust(a, screen, id) : core().screens().untrust(a, screen, id);
                    result(s, r, trust ? "cmd.trusted" : "cmd.untrusted", Messages.text("player",
                            op.getName() == null ? target : op.getName()), Messages.text("name", screen.name()));
                });
    }

    @FunctionalInterface
    private interface ValueExtractor {
        String get(CommandContext<CommandSourceStack> ctx);
    }

    /** Per-player settings: sent as {@code ClientSetting}; only meaningful for mod players. */
    private LiteralArgumentBuilder<CommandSourceStack> clientSettingCommand(String name,
            ArgumentBuilder<CommandSourceStack, ?> argument, ClientSettingKey key, ValueExtractor value) {
        return Commands.literal(name).requires(perm(Nodes.USE))
                .then(argument.executes(ctx -> clientSetting(ctx, key, value.get(ctx), null))
                        .then(Commands.literal(CommandFlags.SCREEN)
                                .then(Commands.argument("screen", StringArgumentType.string())
                                        .suggests(this::suggestScreens)
                                        .executes(ctx -> clientSetting(ctx, key, value.get(ctx),
                                                StringArgumentType.getString(ctx, "screen"))))));
    }

    private LiteralArgumentBuilder<CommandSourceStack> queueCommand() {
        return Commands.literal("queue").requires(perm(Nodes.USE))
                .then(greedyScreenCommand("add", "url", Nodes.USE, (ctx, s, a, screen, url) ->
                        addUrl(s, a, screen, url, false)))
                .then(argScreenCommand("remove", Commands.argument("index", IntegerArgumentType.integer(1)),
                        Nodes.USE, (ctx, s, a, screen) -> {
                            int index = IntegerArgumentType.getInteger(ctx, "index") - 1;
                            List<QueueItem> q = screen.queue();
                            if (index >= q.size()) {
                                fail(s, ReasonKeys.INVALID_INDEX);
                                return;
                            }
                            result(s, core().engine().remove(a, screen, q.get(index).itemId()), "cmd.queue-removed",
                                    Messages.text("index", index + 1));
                        }))
                .then(Commands.literal("move").then(Commands.argument("from", IntegerArgumentType.integer(1))
                        .then(argOnly(Commands.argument("to", IntegerArgumentType.integer(1)), (ctx, s, a, screen) -> {
                            int from = IntegerArgumentType.getInteger(ctx, "from") - 1;
                            int to = IntegerArgumentType.getInteger(ctx, "to") - 1;
                            List<QueueItem> q = screen.queue();
                            if (from >= q.size()) {
                                fail(s, ReasonKeys.INVALID_INDEX);
                                return;
                            }
                            result(s, core().engine().move(a, screen, q.get(from).itemId(), to), "cmd.queue-moved",
                                    Messages.text("from", from + 1), Messages.text("to", to + 1));
                        }))))
                .then(screenCommand("clear", Nodes.USE, (ctx, s, a, screen) ->
                        result(s, core().engine().clear(a, screen), "cmd.queue-cleared")))
                .then(screenCommand("list", Nodes.USE, (ctx, s, a, screen) -> queueList(s, screen)))
                .then(argScreenCommand("jump", Commands.argument("index", IntegerArgumentType.integer(1)), Nodes.USE,
                        (ctx, s, a, screen) -> {
                            int index = IntegerArgumentType.getInteger(ctx, "index");
                            result(s, core().engine().jump(a, screen, index - 1), "cmd.jumped",
                                    Messages.text("index", index));
                        }));
    }

    /** An argument node that executes the action, with an optional {@code --screen}. */
    private ArgumentBuilder<CommandSourceStack, ?> argOnly(ArgumentBuilder<CommandSourceStack, ?> argument,
                                                          ScreenAction action) {
        return argument.executes(ctx -> withScreen(ctx, null, action)).then(screenFlag(action));
    }

    // ================================================================== resolution

    private static Actor actor(CommandSender sender) {
        if (sender instanceof Player p) {
            return Actor.player(p.getUniqueId(), p.getName());
        }
        return Actor.CONSOLE;
    }

    private int withScreen(CommandContext<CommandSourceStack> ctx, String screenArg, ScreenAction action) {
        CommandSender sender = ctx.getSource().getSender();
        if (!core().isReady()) {
            fail(sender, ReasonKeys.NOT_READY);
            return 0;
        }
        Screen screen = resolveScreen(sender, screenArg);
        if (screen == null) {
            return 0;
        }
        action.run(ctx, sender, actor(sender), screen);
        return Command.SINGLE_SUCCESS;
    }

    /** Resolves {@code --screen} or the screen the player is looking at; messages the sender on failure. */
    private Screen resolveScreen(CommandSender sender, String arg) {
        if (arg != null) {
            Screen s = core().registry().resolve(arg);
            if (s == null) {
                sender.sendMessage(msg(sender).get("cmd.screen-not-found", Messages.text("screen", arg)));
            }
            return s;
        }
        if (!(sender instanceof Player player)) {
            sender.sendMessage(msg(sender).get("cmd.specify-screen"));
            return null;
        }
        Location eye = player.getEyeLocation();
        Vector dir = eye.getDirection();
        Screen s = core().registry().rayCast(Worlds.key(eye.getWorld()), eye.getX(), eye.getY(), eye.getZ(),
                dir.getX(), dir.getY(), dir.getZ(), LOOK_DISTANCE);
        if (s == null) {
            sender.sendMessage(msg(sender).get("cmd.not-looking"));
        }
        return s;
    }

    // ================================================================== output helpers

    private void fail(CommandSender sender, String reasonKey) {
        PluginConfig c = core().config();
        sender.sendMessage(msg(sender).reason(reasonKey, Messages.text("max_width", c.maxWidth()),
                Messages.text("max_height", c.maxHeight()), Messages.text("max", c.playlistImportLimit())));
    }

    private void result(CommandSender sender, OpResult r, String successKey,
                        net.kyori.adventure.text.minimessage.tag.resolver.TagResolver... resolvers) {
        if (r.success()) {
            sender.sendMessage(msg(sender).get(successKey, resolvers));
        }
        if (!r.reason().isEmpty()) {
            fail(sender, r.reason());
        }
    }

    private static CompletableFuture<Suggestions> suggest(SuggestionsBuilder builder, Collection<String> values) {
        String remaining = builder.getRemainingLowerCase();
        for (String v : values) {
            if (v.toLowerCase(Locale.ROOT).startsWith(remaining)) {
                builder.suggest(v);
            }
        }
        return builder.buildFuture();
    }

    private CompletableFuture<Suggestions> suggestScreens(CommandContext<CommandSourceStack> ctx,
                                                          SuggestionsBuilder builder) {
        List<String> names = new ArrayList<>();
        for (Screen s : core().registry().all()) {
            String name = s.name();
            names.add(name.matches("[0-9A-Za-z_\\-.+]+") ? name : "\"" + name.replace("\"", "") + "\"");
        }
        return suggest(builder, names);
    }

    private CompletableFuture<Suggestions> suggestPlayers(CommandContext<CommandSourceStack> ctx,
                                                          SuggestionsBuilder builder) {
        return suggest(builder, Bukkit.getOnlinePlayers().stream().map(Player::getName).toList());
    }

    /** Suggests {@code --screen} and screen names inside greedy arguments. */
    private CompletableFuture<Suggestions> suggestGreedyFlag(CommandContext<CommandSourceStack> ctx,
                                                             SuggestionsBuilder builder) {
        String input = builder.getRemaining();
        String marker = " " + CommandFlags.SCREEN + " ";
        int idx = input.lastIndexOf(marker);
        if (idx >= 0) {
            SuggestionsBuilder sub = builder.createOffset(builder.getStart() + idx + marker.length());
            return suggestScreens(ctx, sub);
        }
        if (!input.isEmpty() && input.endsWith(" ")) {
            SuggestionsBuilder sub = builder.createOffset(builder.getStart() + input.length());
            sub.suggest(CommandFlags.SCREEN);
            return sub.buildFuture();
        }
        return builder.buildFuture();
    }

    // ================================================================== commands

    private int help(CommandContext<CommandSourceStack> ctx) {
        ctx.getSource().getSender().sendMessage(msg(ctx.getSource().getSender()).get("cmd.help"));
        return Command.SINGLE_SUCCESS;
    }

    private int wand(CommandContext<CommandSourceStack> ctx) {
        if (!(ctx.getSource().getSender() instanceof Player player)) {
            ctx.getSource().getSender().sendMessage(msg(ctx.getSource().getSender()).get("cmd.players-only"));
            return 0;
        }
        player.getInventory().addItem(plugin.wand().create(player)).values()
                .forEach(left -> player.getWorld().dropItem(player.getLocation(), left));
        player.sendMessage(msg(player).get("cmd.wand-given"));
        return Command.SINGLE_SUCCESS;
    }

    /** {@code /mtv wand clear} and {@code /mtv deselect}: forget the selection. */
    private int wandClear(CommandContext<CommandSourceStack> ctx) {
        if (!(ctx.getSource().getSender() instanceof Player player)) {
            ctx.getSource().getSender().sendMessage(msg(ctx.getSource().getSender()).get("cmd.players-only"));
            return 0;
        }
        plugin.clearSelection(player, Worlds.key(player.getWorld()));
        player.sendMessage(msg(player).get("selection.cleared"));
        return Command.SINGLE_SUCCESS;
    }

    private int create(CommandContext<CommandSourceStack> ctx, String name) {
        if (!(ctx.getSource().getSender() instanceof Player player)) {
            ctx.getSource().getSender().sendMessage(msg(ctx.getSource().getSender()).get("cmd.players-only"));
            return 0;
        }
        if (!core().isReady()) {
            fail(player, ReasonKeys.NOT_READY);
            return 0;
        }
        String finalName = name == null ? null : name.trim();
        if (finalName != null && (finalName.isEmpty() || finalName.length() > Protocol.MAX_NAME)) {
            fail(player, ReasonKeys.INVALID_NAME);
            return 0;
        }
        Selection sel = plugin.selections().get(player.getUniqueId());
        PluginConfig config = core().config();
        String problem = SelectionValidator.check(sel.world1(), sel.pos1(), sel.world2(), sel.pos2(), config,
                core().registry());
        if (!problem.isEmpty()) {
            fail(player, problem);
            return 0;
        }
        Actor actor = actor(player);
        ScreenService screens = core().screens();
        if (screens.atLimit(actor)) {
            int limit = screens.limitOf(actor);
            player.sendMessage(msg(player).get("reasons.selection.limit_reached",
                    Messages.text("limit", limit == LimitResolver.UNLIMITED ? "∞" : String.valueOf(limit))));
            return 0;
        }
        World world = Worlds.world(sel.world1());
        if (world == null) {
            fail(player, ReasonKeys.SEL_NOT_LOADED);
            return 0;
        }
        Cuboid box = Cuboid.of(sel.pos1().x(), sel.pos1().y(), sel.pos1().z(), sel.pos2().x(), sel.pos2().y(),
                sel.pos2().z());
        Location eye = player.getEyeLocation();
        Facing facing = FacingResolver.resolve(box, eye.getX(), eye.getY(), eye.getZ());
        int rotation = FacingResolver.defaultRotation(facing, eye.getYaw());
        // Block reads must happen on the thread that owns the region of the screen.
        plugin.scheduler().region(world, box.minX() >> 4, box.minZ() >> 4,
                () -> createInRegion(player, actor, finalName, world, box, facing, rotation));
        return Command.SINGLE_SUCCESS;
    }

    private void createInRegion(Player player, Actor actor, String name, World world, Cuboid box, Facing facing,
                                int rotation) {
        for (int cx = box.minChunkX(); cx <= box.maxChunkX(); cx++) {
            for (int cz = box.minChunkZ(); cz <= box.maxChunkZ(); cz++) {
                if (!Bukkit.isOwnedByCurrentRegion(world, cx, cz) || !world.isChunkLoaded(cx, cz)) {
                    plugin.tell(player, msg(player).reason(ReasonKeys.SEL_NOT_LOADED));
                    return;
                }
            }
        }
        var materials = core().config().screenMaterials();
        for (int x = box.minX(); x <= box.maxX(); x++) {
            for (int y = box.minY(); y <= box.maxY(); y++) {
                for (int z = box.minZ(); z <= box.maxZ(); z++) {
                    Block block = world.getBlockAt(x, y, z);
                    if (!materials.contains(block.getType())) {
                        plugin.tell(player, msg(player).reason(ReasonKeys.SEL_WRONG_BLOCK, Messages.text("x", x),
                                Messages.text("y", y), Messages.text("z", z),
                                Messages.text("block", block.getType().getKey().asString())));
                        return;
                    }
                }
            }
        }
        ScreenService.CreateResult result = core().screens().create(actor, name, Worlds.key(world), box, facing,
                rotation);
        if (!result.result().success()) {
            plugin.tell(player, msg(player).reason(result.result().reason(),
                    Messages.text("limit", core().screens().limitOf(actor))));
            return;
        }
        Screen screen = result.screen();
        int[] size = FacingResolver.pictureSize(box, facing);
        plugin.getLogger().info(player.getName() + " created screen " + screen.name() + " (" + screen.id() + ") "
                + size[0] + "x" + size[1] + " in " + screen.world());
        plugin.scheduler().entity(player, () -> {
            player.sendMessage(msg(player).get("cmd.created", Messages.text("name", screen.name()),
                    Messages.text("width", size[0]), Messages.text("height", size[1]),
                    Messages.text("facing", value(player, "facing", facing))));
            plugin.clearSelection(player, Worlds.key(world));
        }, null);
    }

    private void delete(CommandContext<CommandSourceStack> ctx, CommandSender sender, Actor actor, Screen screen) {
        if (!core().permissions().isAdmin(actor) && !screen.owner().equals(actor.uuid())) {
            fail(sender, ReasonKeys.NO_PERMISSION);
            return;
        }
        plugin.confirmations().request(actor.uuid(), screen.id());
        sender.sendMessage(msg(sender).get("cmd.delete-confirm", Messages.text("name", screen.name()),
                Messages.text("seconds", ConfirmationManager.TIMEOUT_MS / 1000)));
    }

    private int confirm(CommandContext<CommandSourceStack> ctx) {
        CommandSender sender = ctx.getSource().getSender();
        Actor actor = actor(sender);
        UUID id = plugin.confirmations().consume(actor.uuid());
        Screen screen = id == null ? null : core().registry().get(id);
        if (screen == null) {
            sender.sendMessage(msg(sender).get("cmd.nothing-to-confirm"));
            return 0;
        }
        OpResult r = core().screens().delete(actor, screen);
        if (r.success()) {
            plugin.getLogger().info(actor.name() + " deleted screen " + screen.name() + " (" + screen.id() + ")");
            if (!screen.owner().equals(actor.uuid())) {
                plugin.notifyOwner(screen, actor);
            }
        }
        result(sender, r, "cmd.deleted", Messages.text("name", screen.name()));
        return Command.SINGLE_SUCCESS;
    }

    private int list(CommandContext<CommandSourceStack> ctx, String playerName) {
        CommandSender sender = ctx.getSource().getSender();
        List<Screen> screens;
        String owner;
        if (playerName == null && sender instanceof Player p) {
            screens = core().registry().ownedBy(p.getUniqueId());
            owner = p.getName();
        } else if (playerName == null) {
            screens = new ArrayList<>(core().registry().all());
            owner = "*";
        } else {
            OfflinePlayer op = Bukkit.getPlayerExact(playerName);
            if (op == null) {
                op = Bukkit.getOfflinePlayerIfCached(playerName);
            }
            if (op == null) {
                sender.sendMessage(msg(sender).get("cmd.unknown-player", Messages.text("player", playerName)));
                return 0;
            }
            screens = core().registry().ownedBy(op.getUniqueId());
            owner = op.getName() == null ? playerName : op.getName();
        }
        screens.sort(java.util.Comparator.comparing(Screen::name, String.CASE_INSENSITIVE_ORDER));
        if (screens.isEmpty()) {
            sender.sendMessage(msg(sender).get("cmd.list-empty", Messages.text("player", owner)));
            return Command.SINGLE_SUCCESS;
        }
        sender.sendMessage(msg(sender).get("cmd.list-header", Messages.text("player", owner),
                Messages.text("count", screens.size())));
        for (Screen s : screens) {
            var b = s.bounds();
            Component line = msg(sender).get("cmd.list-entry", Messages.text("name", s.name()),
                            Messages.text("owner", s.ownerName()), Messages.text("world", s.world()),
                            Messages.text("x", b.minX()), Messages.text("y", b.minY()), Messages.text("z", b.minZ()),
                            Messages.text("state", value(sender, "state", s.state())))
                    .clickEvent(ClickEvent.runCommand("/minetv info --screen " + s.id()))
                    .hoverEvent(HoverEvent.showText(msg(sender).get("cmd.list-hover")));
            sender.sendMessage(line);
        }
        return Command.SINGLE_SUCCESS;
    }

    private void info(CommandContext<CommandSourceStack> ctx, CommandSender sender, Actor actor, Screen s) {
        var b = s.bounds();
        int[] size = FacingResolver.pictureSize(b, s.facing());
        PlaybackState p = s.playback();
        QueueItem current = s.currentQueueItem();
        long now = core().now();
        Messages m = msg(sender);
        String position = current == null ? "-" : TimeParser.format(s.positionAt(now))
                + (current.durationMs() > 0 ? " / " + TimeParser.format(current.durationMs())
                : current.isLive() ? " (" + m.raw("values.live") + ")" : "");
        sender.sendMessage(m.get("cmd.info",
                Messages.text("name", s.name()), Messages.text("id", s.id()), Messages.text("owner", s.ownerName()),
                Messages.text("world", s.world()), Messages.text("x1", b.minX()), Messages.text("y1", b.minY()),
                Messages.text("z1", b.minZ()), Messages.text("x2", b.maxX()), Messages.text("y2", b.maxY()),
                Messages.text("z2", b.maxZ()), Messages.text("width", size[0]), Messages.text("height", size[1]),
                Messages.text("facing", value(sender, "facing", s.facing())), Messages.text("mode", lower(s.mode())),
                Messages.text("loop", lower(s.loop())),
                Messages.text("shuffle", m.raw(s.shuffle() ? "values.enabled" : "values.disabled")),
                Messages.text("autoplay", m.raw(s.autoplay() ? "values.enabled" : "values.disabled")),
                Messages.text("audio", lower(s.audioMode())),
                Messages.text("radius", s.radius()), Messages.text("fit", lower(s.fit())),
                Messages.text("locked", m.raw(s.locked() ? "values.enabled" : "values.disabled")),
                Messages.text("trusted", s.trusted().size()),
                Messages.text("queue", s.queue().size()), Messages.text("state", value(sender, "state", p.state())),
                Messages.text("speed", p.speed()),
                Messages.text("current", current == null ? "-" : display(current)),
                Messages.text("position", position)));
    }

    private static String display(QueueItem item) {
        String text = item.title().isEmpty() ? item.url() : item.title();
        return text.length() > 64 ? text.substring(0, 61) + "..." : text;
    }

    private void queueList(CommandSender sender, Screen screen) {
        List<QueueItem> q = screen.queue();
        if (q.isEmpty()) {
            sender.sendMessage(msg(sender).get("cmd.queue-empty", Messages.text("name", screen.name())));
            return;
        }
        sender.sendMessage(msg(sender).get("cmd.queue-header", Messages.text("name", screen.name()),
                Messages.text("count", q.size())));
        int current = screen.queueIndex();
        for (int i = 0; i < q.size(); i++) {
            QueueItem item = q.get(i);
            String duration = item.isLive() ? msg(sender).raw("values.live") : TimeParser.format(item.durationMs());
            Component line = msg(sender).get(i == current ? "cmd.queue-entry-current" : "cmd.queue-entry",
                            Messages.text("index", i + 1), Messages.text("title", display(item)),
                            Messages.text("duration", duration), Messages.text("source", lower(item.sourceType())))
                    .clickEvent(ClickEvent.runCommand("/minetv queue jump " + (i + 1) + " --screen " + screen.id()))
                    .hoverEvent(HoverEvent.showText(Component.text(item.url())));
            sender.sendMessage(line);
        }
    }

    private void addUrl(CommandSender sender, Actor actor, Screen screen, String url, boolean replace) {
        String clean = url.trim();
        if (clean.contains(" ")) {
            fail(sender, ReasonKeys.INVALID_URL);
            return;
        }
        // Commands take single videos only; playlists are imported through the mod menu.
        switch (YouTubeLinks.classify(clean)) {
            case PLAYLIST -> {
                sender.sendMessage(msg(sender).get("cmd.playlist-via-mod"));
                return;
            }
            case MULTIPLE_VIDEOS -> {
                sender.sendMessage(msg(sender).get("cmd.multiple-videos"));
                return;
            }
            case OTHER -> {
            }
        }
        clean = YouTubeLinks.withoutPlaylist(clean);
        OpResult r = core().engine().add(actor, screen, -1, List.of(PlaybackEngine.NewItem.url(clean)), replace);
        result(sender, r, replace ? "cmd.url-set" : "cmd.queue-added", Messages.text("url", clean),
                Messages.text("name", screen.name()));
    }

    /**
     * Timeline commands. In LOCAL mode a mod player gets a {@code ClientSetting LOCAL_*} so only their
     * own playback changes; others are told to use the mod. PAUSE, SEEK and SET_SPEED on a live item
     * are refused in every mode (PROTOCOL.md §10.1).
     */
    private void timeline(CommandSender sender, Actor actor, Screen screen, ClientSettingKey localKey,
                          String localValue, java.util.function.Supplier<OpResult> shared, String successKey,
                          boolean refusedWhenLive,
                          net.kyori.adventure.text.minimessage.tag.resolver.TagResolver... resolvers) {
        if (refusedWhenLive) {
            OpResult live = core().engine().liveGate(screen);
            if (live != null) {
                result(sender, live, successKey, resolvers);
                return;
            }
        }
        if (screen.mode() == PlaybackMode.LOCAL) {
            PlayerSession session = sender instanceof Player p ? core().sessions().get(p.getUniqueId()) : null;
            if (session == null || !session.isModded()) {
                fail(sender, ReasonKeys.LOCAL_MODE);
                return;
            }
            core().sender().send(session.uuid(), new S2CPacket.ClientSetting(screen.id(), localKey, localValue));
            sender.sendMessage(msg(sender).get("cmd.local-applied"));
            return;
        }
        result(sender, shared.get(), successKey, resolvers);
    }

    /**
     * {@code /mtv rotate [0|90|180|270]} (PROTOCOL.md §11.1); without an argument the picture turns
     * 90° clockwise.
     */
    private LiteralArgumentBuilder<CommandSourceStack> rotateCommand() {
        ScreenAction turn = (ctx, s, a, screen) -> rotate(s, a, screen, SettingValues.nextRotation(screen.rotation()));
        ScreenAction set = (ctx, s, a, screen) -> {
            String raw = StringArgumentType.getString(ctx, "degrees");
            Integer quarters = SettingValues.rotation(raw);
            if (quarters == null) {
                s.sendMessage(msg(s).get("cmd.invalid-choice", Messages.text("value", raw),
                        Messages.text("choices", String.join(", ", SettingValues.ROTATIONS))));
                return;
            }
            rotate(s, a, screen, quarters);
        };
        return Commands.literal("rotate").requires(perm(Nodes.USE))
                .executes(ctx -> withScreen(ctx, null, turn))
                .then(screenFlag(turn))
                .then(Commands.argument("degrees", StringArgumentType.word())
                        .suggests((c, b) -> suggest(b, SettingValues.ROTATIONS))
                        .executes(ctx -> withScreen(ctx, null, set))
                        .then(screenFlag(set)));
    }

    private void rotate(CommandSender sender, Actor actor, Screen screen, int quarters) {
        result(sender, core().screens().setRotation(actor, screen, quarters), "cmd.rotated",
                Messages.text("degrees", quarters * 90), Messages.text("name", screen.name()));
    }

    /**
     * PREV restarts the current item (PROTOCOL.md §11.3). In LOCAL each client restarts it itself, so
     * a mod player gets {@code LOCAL_SEEK "0"}; players without the mod cannot do that.
     */
    private void prev(CommandSender sender, Actor actor, Screen screen) {
        OpResult r = core().engine().prev(actor, screen);
        QueueItem item = screen.currentQueueItem();
        if (!r.success() || screen.mode() != PlaybackMode.LOCAL || item == null || item.isLive()) {
            result(sender, r, "cmd.prev");
            return;
        }
        PlayerSession session = sender instanceof Player p ? core().sessions().get(p.getUniqueId()) : null;
        if (session == null || !session.isModded()) {
            fail(sender, ReasonKeys.LOCAL_MODE);
            return;
        }
        core().sender().send(session.uuid(), new S2CPacket.ClientSetting(screen.id(), ClientSettingKey.LOCAL_SEEK,
                "0"));
        sender.sendMessage(msg(sender).get("cmd.local-applied"));
    }

    private void seek(CommandContext<CommandSourceStack> ctx, CommandSender sender, Actor actor, Screen screen,
                      String text) {
        TimeParser.Time time = TimeParser.parse(text);
        if (time == null) {
            sender.sendMessage(msg(sender).get("cmd.invalid-time", Messages.text("value", text)));
            return;
        }
        String local = time.relative() ? (time.millis() >= 0 ? "+" : "") + time.millis() : Long.toString(time.millis());
        timeline(sender, actor, screen, ClientSettingKey.LOCAL_SEEK, local,
                () -> core().engine().seek(actor, screen, time.millis(), time.relative()), "cmd.seeked", true,
                Messages.text("time", text));
    }

    private int clientSetting(CommandContext<CommandSourceStack> ctx, ClientSettingKey key, String value,
                              String screenArg) {
        CommandSender sender = ctx.getSource().getSender();
        if (!(sender instanceof Player player)) {
            sender.sendMessage(msg(sender).get("cmd.players-only"));
            return 0;
        }
        if (value == null) {
            sender.sendMessage(msg(sender).get("cmd.invalid-setting"));
            return 0;
        }
        PlayerSession session = core().sessions().get(player.getUniqueId());
        if (session == null || !session.isModded()) {
            sender.sendMessage(msg(sender).get("cmd.mod-required"));
            return 0;
        }
        UUID screenId = null;
        if (screenArg != null) {
            Screen screen = resolveScreen(sender, screenArg);
            if (screen == null) {
                return 0;
            }
            screenId = screen.id();
        }
        core().sender().send(player.getUniqueId(), new S2CPacket.ClientSetting(screenId, key, value));
        sender.sendMessage(msg(sender).get("cmd.client-setting", Messages.text("setting", lower(key)),
                Messages.text("value", value)));
        return Command.SINGLE_SUCCESS;
    }
}
