# Changelog

All notable changes to the MineTV server plugin are documented in this file.

The format is based on [Keep a Changelog](https://keepachangelog.com/en/1.1.0/), and this project
adheres to [Semantic Versioning](https://semver.org/spec/v2.0.0.html).

🇷🇺 Русская версия → [docs/ru/CHANGELOG.md](docs/ru/CHANGELOG.md)

## [Unreleased]

## [1.0.0-beta.7] - 2026-12-21

Compatibility: network protocol v2; requires the MineTV mod **1.0.0-beta.9 or newer**.
**Update the plugin and the mod together:** the new queue behaviour works only when both have it.
With an older mod, the menu asks to switch and then jumps to the item, which removes the item that
was playing.

### Changed
- Moving items in the queue no longer removes the video that was playing. If an item from below
  the playing video is moved to its place or above it, the moved item plays; if the playing video
  is moved down below the items after it, the item that takes its old place plays. The new video
  starts from the beginning, and the video that was playing stays in the queue at its new place.
  Moving an item from above the playing video, or moving the playing video up, switches nothing.
  This applies to the mod's menu and to `/mtv queue move` (no confirmation).

## [1.0.0-beta.6] - 2026-12-21

Compatibility: network protocol v2; requires the MineTV mod **1.0.0-beta.2 or newer**.

### Added
- `/mtv wand clear` (alias `/mtv deselect`) and Shift + right-click into the air with the wand
  clear the selection; the mod's outline disappears too. The wand has a third tooltip line about
  it. New language keys `selection.cleared` and `wand.lore3`.
- When a video fails and the screen skips it, everyone watching the screen gets a chat line
  "“title” skipped: reason"; when nothing else will play, "“title” could not be played: reason".
  The reason (private video, age restriction, region block, channel not live...) is the one the
  viewer's mod reported, in each player's own language. New language keys `playback.*`.

### Changed
- **Language files:** the copies in `plugins/MineTV/lang/` no longer freeze the texts. On every
  start and `/mtv reload`, each copy gets the keys it is missing, and every line you did not edit
  gets the new bundled text; lines you edited are kept. One log line tells how many keys were
  added or updated. The plugin keeps the bundled texts the copies were synced from in
  `lang/.bundled/`.
- `/mtv help` lists `/mtv wand [clear]`.

## [1.0.0-beta.5] - 2026-12-21

Compatibility: network protocol v2; requires the MineTV mod **1.0.0-beta.2 or newer**.

### Added
- This changelog, with a Russian version in `docs/ru/CHANGELOG.md`.
- `/mtv url` and `/mtv queue add` refuse YouTube links that stand for several videos but are not
  a playlist: channel pages (except a channel's `/live` page), search results, feeds, hashtags,
  the home page, `watch_videos?video_ids=…` lists, and YouTube Music albums, artists and
  searches. The message asks for a link to a single video (new language key
  `cmd.multiple-videos`).

### Fixed
- More playlist link forms are refused with the hint to import playlists through the mod menu,
  instead of being queued and failing to play: `embed/videoseries?list=…` (also on
  youtube-nocookie.com), `embed?listType=playlist&list=…`, `youtube.com/?list=…` and YouTube
  Music `browse/VL…`.

## [1.0.0-beta.4] - 2026-12-17

Compatibility: network protocol v2; requires the MineTV mod **1.0.0-beta.2 or newer**.

### Changed
- The download link shown to players without the mod (or with an incompatible one) now always
  leads to the mod page, https://www.curseforge.com/minecraft/mc-mods/minetv.
  `nonModded.showDownloadLink: false` still hides the link, but the address can no longer be
  changed.

### Removed
- **Config:** `nonModded.downloadUrl`. No action needed: if your `config.yml` still has it, the
  setting is ignored, removed from the file on start (your other settings and comments stay as
  they are) and a warning is logged once.

## [1.0.0-beta.3] - 2026-12-17

Compatibility: network protocol v2; requires the MineTV mod **1.0.0-beta.2 or newer**.

### Added
- Each player gets server messages (chat, action bar, command errors, denials) in the language of
  their Minecraft client. Without a file for that language, the plugin falls back in this order:
  the same language of another country (`pt_PT` → `pt_BR`, `zh_TW` → `zh_CN`, `es_MX` → `es_ES`),
  then `language` from the config, then English.
- New languages: Ukrainian (`uk_UA`), German (`de_DE`), French (`fr_FR`), Spanish (`es_ES`),
  Portuguese (Brazil) (`pt_BR`), Polish (`pl_PL`), Simplified Chinese (`zh_CN`) and Japanese
  (`ja_JP`), next to English and Russian. All but English and Russian are machine translations;
  please report mistakes as GitHub issues.
- The plugin jar now contains `LICENSE` and `THIRD_PARTY_NOTICES.md` (licenses of HikariCP,
  bStats and the database drivers).

### Changed
- **Config:** `language` now defaults to `en_US`, and is used for the console and for players
  whose client language has no file. An existing `config.yml` keeps its value.
- **Language files:** the words in `/mtv info`, `/mtv list` and `/mtv queue list` (on/off, live,
  playback state, facing) are now translated, from the new `values` section. Files already in
  `plugins/MineTV/lang/` are never overwritten: new keys come from the bundled file of the same
  language. Delete a file to get the new bundled version.
- Clearer texts: the live-stream denial now names pause, seek and speed; `/mtv prev` says that
  the current item was restarted.
- The README is now in English; the Russian version is in `docs/ru/README.md`.

### Fixed
- `/mtv help` did not list `/mtv rotate`.

## [1.0.0-beta.2] - 2026-12-16

Compatibility: **network protocol v2**; requires the MineTV mod **1.0.0-beta.2 or newer**.

### Added
- `/mtv rotate [0|90|180|270]`: rotate the picture clockwise; without an argument, by another
  90°.
- A new screen on a floor or ceiling is rotated so that its top points away from its creator.

### Changed
- **Action required: update the mod together with the plugin.** The network protocol is now v2.
  Mods that speak protocol v1 (1.0.0-beta.1) are told that their version is outdated and cannot
  use screens.
- The database is upgraded automatically on first start (a new column for picture rotation); no
  action needed.
- Watched items leave the queue. Moving on (end of video, `next`, `jump`, a skip after an error)
  removes the current item. With `loop all` a finished item goes to the end of the queue; with
  `loop one` it repeats only when it plays to the end, while `next` and `jump` still move on.
- `/mtv prev` restarts the current item from the beginning.
- With `loop none`, the queue continues from its first item after a jump. When the queue is
  empty, the screen stops.
- After a server restart, `SHARED` screens come back paused at the saved position.
- Leaving `LOCAL` mode from the mod menu keeps the position of the player who switched the mode.

### Fixed
- A selection problem (for example a too-large area) showed two different messages. Now only the
  server's detailed message with the sizes is shown, to every player; the mod draws the outline
  only.

## [1.0.0-beta.1] - 2026-12-16

First public beta. Compatibility: network protocol v1; requires the MineTV mod
**1.0.0-beta.1**.

### Added
- Video screens from flat walls, floors and ceilings (one block thick, `BLACK_CONCRETE` by
  default). Create them with the selection wand (`/mtv wand`, `/mtv create`). Screens are
  protected from players, explosions, pistons, fire and mobs.
- Playback modes `SHARED`, `BROADCAST` and `LOCAL`, with a shared queue, loop, shuffle,
  autoplay, and a skip after playback errors. Sources: YouTube, Twitch, HLS and direct links.
- `/mtv` (`/minetv`) commands for screens, the queue, playback, screen settings and personal
  settings; `--screen <id|name>` targets a screen without looking at it.
- YouTube playlist links are rejected in `/mtv url` and `/mtv queue add` (playlists are imported
  through the mod menu); `watch?v=…&list=…` is added as a single video.
- Permissions `minetv.*`, including source restrictions (`minetv.source.*`, children of
  `minetv.admin`), screen locking and trusted players, and screen limits via permissions or the
  LuckPerms meta key `minetv-limit`.
- Players without the mod get a message with a download link and see a particle outline of
  nearby screens.
- SQLite (default) or MySQL/MariaDB storage.
- Paper, Purpur and Folia support for Minecraft 26.2, Java 25.
- Languages: Russian (default) and English.

[Unreleased]: https://github.com/CHUBURNET/mineTvPlugin/compare/v1.0.0-beta.7...HEAD
[1.0.0-beta.7]: https://github.com/CHUBURNET/mineTvPlugin/compare/v1.0.0-beta.6...v1.0.0-beta.7
[1.0.0-beta.6]: https://github.com/CHUBURNET/mineTvPlugin/compare/v1.0.0-beta.5...v1.0.0-beta.6
[1.0.0-beta.5]: https://github.com/CHUBURNET/mineTvPlugin/compare/v1.0.0-beta.4...v1.0.0-beta.5
[1.0.0-beta.4]: https://github.com/CHUBURNET/mineTvPlugin/compare/v1.0.0-beta.3...v1.0.0-beta.4
[1.0.0-beta.3]: https://github.com/CHUBURNET/mineTvPlugin/compare/v1.0.0-beta.2...v1.0.0-beta.3
[1.0.0-beta.2]: https://github.com/CHUBURNET/mineTvPlugin/compare/v1.0.0-beta.1...v1.0.0-beta.2
[1.0.0-beta.1]: https://github.com/CHUBURNET/mineTvPlugin/releases/tag/v1.0.0-beta.1
