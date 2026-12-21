# MineTV plugin — implementation plan

Binding contract: `PROTOCOL.md` (v2 since 1.0.0-beta.2). Spec: `PLUGIN_PROMPT.md`.

## Changelog rule

`CHANGELOG.md` (English, Keep a Changelog) and its Russian copy `docs/ru/CHANGELOG.md` are kept
up to date with every change:

* Every user-visible change (players, server administrators: features, fixes, commands,
  permissions, config, compatibility) goes into `## [Unreleased]` of both files **in the same
  commit as the change**, under Added / Changed / Fixed / Removed. Internal details (classes,
  refactoring, tests) are left out unless they affect users.
* Always mark changes that need action (protocol version bump, removed or renamed settings, the
  mod must be updated together with the plugin) and state the minimum compatible mod version.
* On release, `[Unreleased]` becomes `## [1.0.0-beta.N] - YYYY-MM-DD` in the same commit that
  bumps `version` in `gradle.properties`; a new empty `[Unreleased]` stays on top, and the
  compare links at the bottom are updated.

## Verified toolchain (looked up on 2026-12-14)

| Item | Version | Source |
|---|---|---|
| Paper API | `io.papermc.paper:paper-api:26.2.build.135-stable` | repo.papermc.io |
| Java | 25 (minimum for 26.2 per `fill.papermc.io/v3/projects/paper/versions/26.2`) | PaperMC Fill API |
| Gradle | 9.9.4 (current) | services.gradle.org |
| Shadow | `com.gradleup.shadow` 9.6.1 (shades HikariCP and bStats, relocated to `org.chubur.mineTV.libs`) | Gradle plugin portal |
| run-paper | `xyz.jpenilla.run-paper` 3.1.0 | Gradle plugin portal |
| SQLite JDBC | 3.49.1.0 (Apache-2.0) — the version Paper/Folia 26.2 ship; **not shaded** (see below), `plugin.yml` `libraries` fallback | server classpath |
| HikariCP | 7.1.0 (Apache-2.0, shaded) | Maven Central |
| MariaDB Connector/J | 3.5.x line, loaded through `plugin.yml` `libraries` (LGPL-2.1, not shaded; works with MySQL too) | Maven Central |
| bStats base | 3.2.1 (MIT, shaded) | Maven Central |
| LuckPerms API | 5.5 (compileOnly, MIT) | Maven Central |
| JUnit | 6.1.3 | Maven Central |

No GPL dependencies. MySQL Connector/J (GPL) is deliberately **not** used.

## Package layout (`org.chubur.mineTV`)

```
MineTV                      plugin entry point, wiring, lifecycle
core/                       platform-independent core (unit-testable, no Bukkit types)
  MineTVCore                service container used by plugin AND by the fake-client tests
  Actor                     who performs an operation (player or console)
  OpResult                  success / failure with a protocol translation key
  ReasonKeys                all translation keys sent in Denied / Selection packets
  PermissionChecker         (uuid, node) -> boolean
  PacketSender              (uuid, S2CPacket) -> void
  ScreenPersistence         dirty-marking hook implemented by storage
protocol/                   M1 — byte-exact codec of PROTOCOL.md
  PacketBuffer, ProtocolException, Protocol (constants), Bits (bitmasks)
  type/                     PlaybackMode, PlayState, LoopMode, AudioMode, FitMode, SourceType,
                            Facing, ControlAction, QueueOp, ReportEvent, ClientSettingKey
  data/                     QueueItem, PlaybackState, ScreenData, BlockPos
  packet/                   C2SPacket (sealed, records), S2CPacket (sealed, records), PacketCodec
config/                     PluginConfig (immutable), ConfigLoader, Messages (MiniMessage + lang files)
scheduler/                  TaskScheduler abstraction over Global/Region/Entity/Async schedulers
screen/                     Cuboid, Screen (per-screen lock), ScreenRegistry (+ chunk index),
                            ScreenService (create/delete/settings/trust), FacingResolver, RayCaster
playback/                   Timeline (pure math), PlaybackEngine (queue + timeline + modes),
                            AutoplayService (single 250 ms ticker)
permission/                 PermissionService (bitmasks, source mask), LimitResolver, LuckPermsHook
source/                     SourceDetector, UrlValidator
session/                    PlayerSession, SessionManager, RateLimiter (token bucket)
net/                        PacketHandler (C2S logic), Broadcaster, PaperNetwork (channel I/O)
selection/                  Selection, SelectionManager, SelectionValidator, WandService
storage/                    Database (Hikari, SQLite/MariaDB), Migrations, ScreenDao, StorageService
listener/                   WandListener, ProtectionListener, ConnectionListener
tracking/                   PlayerTicker (per-player tracking + particles), ParticleOutline
command/                    MineTVCommand (Brigadier tree), ScreenArgument, TimeParser,
                            ConfirmationManager, CommandFlags
metrics/                    Metrics (bStats-base, opt-in)
```

## Threading model (Folia)

* **Schedulers.** Only Paper's `GlobalRegionScheduler`, `RegionScheduler`, `EntityScheduler`
  and `AsyncScheduler`, wrapped by `scheduler.TaskScheduler`. `BukkitScheduler` is never used.
* **Shared state.** `ScreenRegistry` is a `ConcurrentHashMap<UUID, Screen>` plus a concurrent
  chunk index. Each `Screen` guards its mutable state with its own monitor (`synchronized`);
  everything that leaves the lock is an immutable record (`ScreenData`, `PlaybackState`,
  `QueueItem` lists copied with `List.copyOf`). Per-screen locks were chosen over
  copy-on-write snapshots because playback operations are read-modify-write sequences
  (compute position → re-anchor → bump revision) that must be atomic per screen, while
  different screens never contend. Locks are never nested and no I/O happens under a lock.
* **Sessions.** `SessionManager` is a `ConcurrentHashMap<UUID, PlayerSession>`; per-session
  mutable sets are concurrent sets, simple fields are `volatile`.
* **Block access.** Creation validation reads blocks inside a `RegionScheduler` task at the
  screen location, after checking that every chunk of the rectangle is owned by that region
  (`Bukkit.isOwnedByCurrentRegion`). Protection listeners run on the region thread that fires
  the event and only read the thread-safe registry.
* **Per-player work.** One repeating `EntityScheduler` task per online player
  (`tracking.PlayerTicker`): reads the player's position on its own thread, updates tracking
  (every 20 ticks) and draws particles for non-mod players. Outbound packets are sent through the
  player's entity scheduler, except `ClockPong`, which is written immediately on the thread that
  delivered `ClockPing` so the timestamp is not delayed by a tick.
* **Async.** Database I/O and the playback ticker (`AutoplayService`, one task every 250 ms for
  all screens) run on the `AsyncScheduler`. On shutdown everything is flushed synchronously.

## Milestones

1. **M1** protocol codec + unit tests (both PROTOCOL.md examples, round-trip of every packet).
2. **M2** screens, selection, creation, protection, storage (migrations, debounced write-through).
3. **M3** commands (Brigadier), permissions, limits (LuckPerms meta chain).
4. **M4** playback timeline, clock sync, queue, autoplay, LOCAL/SHARED/BROADCAST semantics.
5. **M5** non-mod detection, join message, particle outline, tracking range.
6. **M6** README (RU), polishing, test runs on Paper and Folia (`runServer`, `runFolia`).

Fake-client harness: `src/test/.../harness/FakeClient` encodes raw C2S bytes, feeds them to
`PacketHandler`, decodes the S2C bytes captured by a recording `PacketSender` and asserts on them.

## Design decisions / interpretations

* **Translation keys** in `Denied` / `Selection.problem` are `minetv.*` keys, listed in
  `core.ReasonKeys` and in README so the mod can translate them.
* **`ClientSetting` values for LOCAL_*:** `LOCAL_PLAY`/`LOCAL_PAUSE` → `""`; `LOCAL_SEEK` →
  absolute milliseconds (`"90000"`) or a signed relative offset (`"+10000"`, `"-10000"`);
  `LOCAL_SPEED` → decimal (`"1.5"`).
* **ENDED plausibility (SHARED/BROADCAST):** if the item's duration is known, an `ENDED` is accepted
  when the server timeline is within 5 s of the end; if unknown (or live), the first `ENDED`
  for the current item while PLAYING is accepted.
* **End of queue with `LoopMode.NONE`:** state becomes `IDLE` with no current item.
* **MySQL/MariaDB driver** is not shaded (LGPL); Paper downloads it via `plugin.yml` `libraries`.
* **SQLite driver cannot be relocated**: its JNI symbols are bound to `org.sqlite.*` (verified: a
  relocated copy fails with `UnsatisfiedLinkError` on the test server), and Paper's plugin class
  loader is parent-first, so an unrelocated shaded copy would be shadowed by the server's own
  `sqlite-jdbc` anyway. The plugin compiles against the server's version (3.49.1.0) and lists it
  in `plugin.yml` `libraries` as a fallback for servers that do not ship it.
* **ClockPong latency**: Paper/Folia deliver plugin-channel messages on the main/region thread,
  not on Netty, and the API offers no earlier hook. The pong is written immediately on that thread
  (no extra scheduling); the residual wait is part of the RTT and is filtered by the client's
  lowest-RTT sample rule.
* **Language file copies** (`config.LangSync`, since 1.0.0-beta.6): on load each copy in
  `lang/` gets missing keys, and lines equal to the snapshot `lang/.bundled/<tag>.yml` (the bundled
  file of the last sync) get the new text; other lines are the admin's. Copies from before
  snapshots existed are compared with `resources/lang-history/<tag>.yml`, every text released
  through v1.0.0-beta.5, generated once from the git tags and frozen (snapshots cover later
  versions, so it never needs regenerating).
* **Skip notice** (since 1.0.0-beta.6): `PlaybackEngine.onError` reports accepted ERROR reports;
  the reason key is the `[minetv.error.<x>]` prefix the mod puts in `Report.message`, translated
  per player from `playback.reasons.<x>`. "skipped" only when another item stays in the queue.
* **Uploads:** out of scope; `source.SourceDetector` and queue items are URL-based, an upload
  service would only have to produce a `DIRECT` URL.

## Status

All milestones M1–M6 are implemented. Verification done:

* `./gradlew build`: 96 tests (codec incl. PROTOCOL.md examples, fake-client protocol harness,
  helpers, real SQLite persistence round-trip).
* `./gradlew runServer` (Paper 26.2 build 135) and `./gradlew runFolia` (Folia 26.2 build 7) with
  scripted console sessions: enable, migration, loading a seeded screen and resuming its timeline,
  every console-usable command, LOCAL/BROADCAST rules, delete + confirm, reload, synchronous flush on
  stop (checked in the database), TNT and piston protection (Paper; Folia's console cannot run
  `execute if block`).
* 1.0.0-beta.2 (protocol v2, PROTOCOL.md §11): rotation, SET_MODE position, watched items leave
  the queue, SHARED paused after a restart, schema migration 2, selection reasons shown by the
  server only. Covered by unit and fake-client tests (191 in total); not yet run on a live server.
* Not verifiable yet: end-to-end with the real mod client (it does not exist yet) and in-game
  player interactions (wand, menu, particles), which need a connected player.
