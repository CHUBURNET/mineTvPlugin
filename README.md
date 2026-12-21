# MineTV: server plugin

🇷🇺 Русская версия → [docs/ru/README.md](docs/ru/README.md)

MineTV turns flat block walls, floors and ceilings into video screens. The MineTV client mod
(Fabric) decodes and draws the video. This plugin is the authoritative server: it stores screens,
permissions, queues and the shared playback timeline, and keeps every viewer in sync.

* Server: **Paper, Purpur or Folia, Minecraft Java 26.2 or newer**, **Java 25**.
* Client: the MineTV mod. Players without it see only a particle outline of each screen, plus a
  message with a download link.
* Network protocol: [`PROTOCOL.md`](PROTOCOL.md) (v2), channel `minetv:main`.
* License: MIT ([`LICENSE`](LICENSE)). Third-party components and their licenses:
  [`THIRD_PARTY_NOTICES.md`](THIRD_PARTY_NOTICES.md).
* Changes between versions: [`CHANGELOG.md`](CHANGELOG.md).

## Installation

1. Put `MineTV-<version>.jar` into `plugins/` and start the server.
2. The first start creates `plugins/MineTV/config.yml`, the language files in `lang/` and the
   `data.db` database (SQLite).
3. On first start the server also downloads two drivers from Maven Central once: the MariaDB
   driver (needed only for MySQL/MariaDB) and a fallback SQLite driver. This is Paper's standard
   `libraries` mechanism. Paper and Folia already ship a SQLite driver, and that built-in one is
   used.
4. LuckPerms is optional. With it installed, meta limits work, and permission changes reach
   modded players instantly.

## Quick start

1. Build a rectangle exactly one block thick from `BLACK_CONCRETE` (the material is configurable).
2. Run `/mtv wand` to get the wand (a diamond axe by default).
   **Left-click** a block for point 1 and **right-click** for point 2. The click is cancelled only
   on screen material, so the axe still works as a normal tool.
3. Stand on the side where the picture should be and type `/mtv create Cinema`.
4. Run `/mtv url https://youtu.be/...` to replace the queue and start the video right away.
5. Players with the mod open a screen's menu with **Shift + right-click** on the screen.

## Playback modes

| Mode | Behaviour |
|---|---|
| `SHARED` (default) | One shared timeline for everyone. Pause, seek and speed apply to all viewers; anyone with the control permission can use them. |
| `BROADCAST` | The same shared timeline, but pause, seek and speed are denied to everyone, the owner included. Late joiners land at the current moment. Switching to BROADCAST unpauses and resets speed to 1.0. |
| `LOCAL` | The queue and the current item are shared, but each player controls position, pause and speed for themselves. The next item starts on `next`/`jump`, or automatically once the owner has finished watching. If the owner is not nearby, `localAutoplayFallback` decides. |

Watched items leave the queue. Moving to the next item (end of video, `next`, `jump`, or a skip
after an error) removes the current one.

Moving items (`/mtv queue move`, or the arrows in the mod's menu) switches the video in two cases:
* an item that was below the playing one is moved to its place or above it: the moved item plays;
* the playing item is moved down below items that came after it: the item that takes its old place
  plays.

The new item starts from the beginning. The item that was playing is not removed: it stays in the
queue at its new place. Moving an item that was above the playing one, or moving the playing item
up, does not switch anything.

Loop (`loop`) has three settings:
* `none`: the screen stops when the queue runs out.
* `one`: the item repeats when it finishes (`next` and `jump` still move on).
* `all`: a finished item goes to the end of the queue, so the queue cycles.

With `shuffle on`, the next item is picked at random from the rest. `prev` restarts the current
item from the beginning.

A playback error from the owner (or from most viewers) puts the screen into `ERROR`. After 3 s it
moves to the next item. If the next item would be the same one, the screen stays in `ERROR`.
Everyone watching the screen gets a chat line in their own language: "“title” skipped: reason",
or "“title” could not be played: reason" when nothing else will play. The reason comes from the
mod's error report (private video, age restriction, region block, channel not live...).

After a server restart:
* `SHARED` screens are paused at the saved position.
* `BROADCAST` screens keep playing from it.
* Live streams resume at the live edge.
* `LOCAL` screens start the current item from the beginning.

When a screen leaves `LOCAL` through the mod menu, the position comes from the player who switched
the mode. When it leaves through a command, playback starts from the beginning.

## Commands

`/minetv` = `/mtv`. Every command that acts on a screen takes an optional `--screen <id|name>`;
without it, the screen the player looks at is used (within 64 blocks). From the console
`--screen` is required. Quote names that contain spaces: `--screen "My TV"`. Queue numbers in
commands start at **1**.

| Command | Description | Permission |
|---|---|---|
| `/mtv wand` | Get the selection wand | `minetv.create` |
| `/mtv wand clear` / `/mtv deselect` | Clear the selection (also: Shift + right-click into the air with the wand; `/mtv create` clears it too) | `minetv.create` |
| `/mtv create [name]` | Create a screen from the selection | `minetv.create` |
| `/mtv delete` → `/mtv confirm` | Delete a screen (confirm within 15 s) | owner / `minetv.admin` |
| `/mtv list [player]` | List screens (click for details) | `minetv.use` |
| `/mtv info` | Screen details | `minetv.use` |
| `/mtv rename <name>` | Rename | screen settings |
| `/mtv flip` | Flip the picture side | screen settings |
| `/mtv lock` / `unlock` | Lock / unlock | owner / `minetv.admin` |
| `/mtv trust <player>` / `untrust <player>` | Trusted players of a locked screen | owner / `minetv.admin` |
| `/mtv url <link>` | Replace the queue and play (REPLACE_ALL) | queue |
| `/mtv queue add <link>` | Add to the end of the queue. As with `/mtv url`, YouTube links to several videos are rejected: playlists (import them through the mod menu, Shift+right-click the screen), channels, search results and feeds; `watch?v=…&list=…` is added as a single video | queue |
| `/mtv queue remove <#>` | Remove an item | queue |
| `/mtv queue move <from> <to>` | Move an item | queue |
| `/mtv queue clear` | Clear the queue | queue |
| `/mtv queue list` | Show the queue (click to jump) | `minetv.use` |
| `/mtv queue jump <#>` | Jump to an item | queue |
| `/mtv play` / `pause` | Play / pause | control |
| `/mtv next` / `prev` | Next item (the current one leaves the queue) / restart the current one | queue |
| `/mtv seek <time>` | Seek: `90`, `1:30`, `1:02:03`, `+10`, `-10` | control |
| `/mtv speed <0.25..2.0>` | Speed | control |
| `/mtv mode <local\|shared\|broadcast>` | Mode (BROADCAST needs `minetv.mode.broadcast`) | screen settings |
| `/mtv loop <none\|one\|all>` | Loop | screen settings |
| `/mtv shuffle <on\|off>` | Shuffle | screen settings |
| `/mtv autoplay <on\|off>` | Autoplay | screen settings |
| `/mtv audio <normal\|spatial>` | Audio mode | screen settings |
| `/mtv radius <blocks>` | Audio radius (up to `maxRadius`) | screen settings |
| `/mtv fit <letterbox\|stretch\|crop>` | Scaling | screen settings |
| `/mtv rotate [0\|90\|180\|270]` | Rotate the picture clockwise; with no argument, by another 90°. A new screen on a floor or ceiling is rotated so its top points away from its creator | screen settings |
| `/mtv volume <0..200>` | Personal volume (mod required) | `minetv.use` |
| `/mtv quality <auto\|1080p\|720p\|...>` | Personal quality (mod required) | `minetv.use` |
| `/mtv subtitles <off\|language code>` | Personal subtitles (mod required) | `minetv.use` |
| `/mtv audiotrack <default\|language code>` | Personal audio track (mod required) | `minetv.use` |
| `/mtv reload` | Reload config and languages | `minetv.reload` |

"Control", "queue" and "screen settings" are screen permission bits (see below). In `LOCAL` mode,
`play`, `pause`, `seek` and `speed` from a player with the mod apply to that player only.

## Permissions

| Permission | Purpose | Default |
|---|---|---|
| `minetv.use` | Open the menu, watch, control unlocked screens | everyone |
| `minetv.create` | Wand and screen creation | everyone |
| `minetv.limit.<n>` | Screen limit = n (the highest one wins) | — |
| `minetv.limit.unlimited` | No limit | — |
| `minetv.source.youtube` / `.twitch` / `.hls` / `.direct` | Allowed sources | everyone |
| `minetv.mode.broadcast` | Switch a screen to BROADCAST | everyone |
| `minetv.bypass.lock` | Control locked screens | — |
| `minetv.admin` | Everything on every screen, deletion included | op |
| `minetv.reload` | `/mtv reload` | op |

Rights on a given screen:

* **Unlocked:** anyone with `minetv.use` can control playback and edit the queue and settings.
* **Locked:** only the owner, trusted players (`/mtv trust`), `minetv.bypass.lock` and
  `minetv.admin`.
* Only the owner and `minetv.admin` can lock or delete.
* In `BROADCAST`, nobody can pause, seek or change speed.
* Only the owner and `minetv.admin` can break a screen block, and doing so deletes the whole
  screen. Screens are protected from explosions, pistons, fire and mobs (endermen and the like).

### Screen limit

The limit counts all of a player's screens on the server. It is determined in this order:

1. `minetv.limit.unlimited`: no limit.
2. The LuckPerms meta key `minetv-limit` (a number, `unlimited` or `-1`), if LuckPerms is
   installed.
3. The highest granted `minetv.limit.<n>`.
4. `screen.defaultScreenLimit` from the config (3 by default).

Administrators (`minetv.admin`) have no limit.

### LuckPerms examples

```
# 2 screens for everyone
/lp group default permission set minetv.limit.2 true
# VIP: 10 screens via the meta key (overrides minetv.limit.<n>)
/lp group vip meta set minetv-limit 10
# one player: no limit
/lp user Steve permission set minetv.limit.unlimited true
# forbid Twitch and direct links for everyone
/lp group default permission set minetv.source.twitch false
/lp group default permission set minetv.source.direct false
# moderators control other players' locked screens
/lp group moderator permission set minetv.bypass.lock true
# MineTV administrators
/lp group admin permission set minetv.admin true
# forbid broadcast mode for players
/lp group default permission set minetv.mode.broadcast false
```

With LuckPerms installed, permission changes reach modded players immediately (`HelloAck` with
the new sources, and `PermissionsUpdate` for visible screens).

## Configuration (`config.yml`)

Every key is commented in the file itself. `/mtv reload` applies everything except `database`.

| Key | Default | Description |
|---|---|---|
| `language` | `en_US` | Language of the console, and of players whose client language has no file |
| `debug` | `false` | Verbose log |
| `screen.materials` | `[BLACK_CONCRETE]` | Blocks a screen may consist of |
| `screen.maxWidth` / `maxHeight` | `50` / `50` | Maximum picture size |
| `screen.defaultScreenLimit` | `3` | Default screen limit |
| `screen.maxRadius` / `defaultRadius` | `64` / `24` | Audio radius |
| `screen.playlistImportLimit` | `200` | Maximum items in a screen's queue |
| `wand.material` | `DIAMOND_AXE` | Wand item |
| `wand.requireTag` | `false` | `true`: only the wand from `/mtv wand` works |
| `network.trackingRange` | `128` | Range within which screens are sent to modded players |
| `network.modDetectionTimeoutSeconds` | `5` | How long to wait for the mod handshake |
| `network.localAutoplayFallback` | `ALL_VIEWERS_ENDED` | `ALL_VIEWERS_ENDED`, `FIRST_VIEWER_ENDED` or `NEVER` |
| `network.rateLimits.control` / `queueEdit` / `other` | `10` / `10` / `20` | Packets per second per player |
| `nonModded.joinMessage` | `true` | Message to players without the mod |
| `nonModded.showDownloadLink` | `true` | Link to the mod page (placeholder `<download_link>`). The address is fixed, https://www.curseforge.com/minecraft/mc-mods/minetv; `false` hides the link |
| `nonModded.particles` | `true` | Particle outline |
| `nonModded.particleRange` | `32` | Outline range |
| `nonModded.particleIntervalTicks` | `20` | Period (ticks) |
| `nonModded.particleSpacing` | `0.5` | Particle spacing (blocks) |
| `nonModded.particleColor` / `particleSize` | `#00E5FF` / `1.0` | `DUST` colour and size |
| `database.*` | SQLite | See below |
| `metrics.enabled` / `serviceId` | `false` / `0` | bStats (off by default) |

### Database

* **SQLite** (default): the file `plugins/MineTV/data.db`.
* **MySQL / MariaDB**: set `database.type: mysql` and fill in `host`, `port`, `name`, `user`,
  `password`.
  * Connections use a HikariCP pool (`poolSize`).
  * The driver is MariaDB Connector/J, which also works with MySQL.
  * Extra JDBC options go in `database.properties` (for example `useSsl=false`).
* The schema is versioned (table `<prefix>schema`) and upgraded automatically.
* Everything is kept in memory and written asynchronously with a delay. The playback position is
  written at most once every 5 seconds per screen. On server shutdown everything is saved
  synchronously.

## Players without the mod

* A player counts as "without the mod" after `modDetectionTimeoutSeconds` seconds with no
  handshake. They then get the `join.no-mod` message (MiniMessage, placeholder `<download_link>`).
  The link always leads to the mod page, https://www.curseforge.com/minecraft/mc-mods/minetv.
  `nonModded.showDownloadLink: false` hides it. The old `nonModded.downloadUrl` setting is no
  longer used: on start the plugin removes it from `config.yml` and logs a warning once.
* Only these players see a `DUST` particle outline around screens within `particleRange`.
* Players with an incompatible mod version get the `join.outdated` message and see the outline
  too.

## Languages

Each player gets server messages in their Minecraft client's language: chat, action bar, command
errors and denials. If there is no file for that language, the plugin falls back in this order:
1. the same language from another country (for example `pt_PT` → `pt_BR`, `zh_TW` → `zh_CN`);
2. `language` from the config;
3. English.

The console uses `language` (default `en_US`).

Bundled languages (`lang/*.yml`, MiniMessage format):

| Language | File |
|---|---|
| English | `en_US` |
| Russian | `ru_RU` |
| Ukrainian | `uk_UA` |
| German | `de_DE` |
| French | `fr_FR` |
| Spanish | `es_ES` |
| Portuguese (Brazil) | `pt_BR` |
| Polish | `pl_PL` |
| Simplified Chinese | `zh_CN` |
| Japanese | `ja_JP` |

A key missing from a file is taken from the bundled file of the same language, then from English.
The copies in `plugins/MineTV/lang/` follow plugin updates: on every start and `/mtv reload`, a
copy gets the keys it is missing, and every line you did not edit gets the new bundled text. Lines
you edited are never touched. The log says how many keys were added or updated. To make this work,
the plugin keeps the bundled texts the copies were last synced from in `lang/.bundled/`; leave
that folder alone.
To add a language of your own, drop a file into `lang/` (for example `lang/ko_KR.yml`). Command
and permission names (`/mtv`, `minetv.*`) are never translated.

All translations except English and Russian are machine translations. If you spot a mistake or
an awkward phrase, please open an issue on GitHub.

## For mod developers

The plugin implements `PROTOCOL.md` v2 with no deviations. That includes section
"10. Clarifications" (translation keys, `ClientSetting` formats, behaviour rules) and
"11. Changes in v2":
* `ScreenData.rotation` and `SET_ROTATION`;
* `SET_MODE` with `positionMs`;
* watched items leave the queue;
* a `MOVE` past the playing item switches without removing it (§11.5);
* SHARED screens are paused after a restart.

v1 clients get the outdated-mod message. Selection problems are explained by the server in the
action bar to every player; the mod only draws the outline.

## Building and tests

```
./gradlew build        # tests + build/libs/mineTV-<version>.jar (shaded, libraries in org.chubur.mineTV.libs)
./gradlew runServer    # test Paper 26.2 in ./run
./gradlew runFolia     # test Folia 26.2 in ./run-folia
```

Tests cover:
* the protocol codec, including the examples `300 → AC 02` and `"hi" → 02 68 69` and a round trip
  of every packet;
* a fake client that feeds raw bytes to the handlers and checks the packets sent back:
  handshake, permissions, modes, queue, autoplay, loop/shuffle, errors, metadata, range and rate
  limiting;
* persistence to a real SQLite database, with recovery after a restart;
* language files: the same keys and placeholders in every language, and the choice of language
  per client locale.

## Known limitations

* **Uploading your own files** is not supported in this version. Sources are links only (YouTube,
  Twitch, HLS `.m3u8`, direct http(s)). The plugin itself never downloads or resolves anything.
* **`ClockPong` accuracy.** The plugin answers a `ClockPing` immediately, on the thread where the
  server delivers the message, without waiting for a tick. However, Paper and Folia deliver
  channel messages to plugins on the main or region thread, not on Netty, and there is no public
  API to intercept them earlier. The delay before handling is part of the RTT; the client
  compensates by using the sample with the lowest RTT (PROTOCOL.md §7).
* **The SQLite driver is not relocated in the jar**, because its JNI methods are bound to the
  `org.sqlite` package. The driver built into Paper/Folia is used, with a fallback download via
  `libraries`.
* Without LuckPerms, a permission change made another way (for example by another permissions
  plugin) reaches the client with the next `ScreenFull`: entering the range, rejoining, or a
  change to the screen. The server itself always checks permissions on every packet.
* Finding "the screen the player looks at" intersects the view ray with screens and ignores
  blocks in between.
* Creating a screen requires its whole area to be loaded (move closer).
* `database` settings take effect only after a restart.
* MySQL/MariaDB DDL statements are not transactional. If a migration step is interrupted, it has
  to be rolled back by hand; in SQLite the step rolls back automatically.
* Watching requires the MineTV client mod for Fabric 26.2 (mod page: https://www.curseforge.com/minecraft/mc-mods/minetv). The plugin was
  tested together with it: a sync test with two clients against Paper, and manual play.
