package org.chubur.mineTV.unit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.File;
import java.nio.file.Path;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicLong;
import java.util.logging.Logger;
import org.chubur.mineTV.config.PluginConfig;
import org.chubur.mineTV.core.Actor;
import org.chubur.mineTV.core.MineTVCore;
import org.chubur.mineTV.core.PacketSender;
import org.chubur.mineTV.playback.PlaybackEngine;
import org.chubur.mineTV.protocol.packet.S2CPacket;
import org.chubur.mineTV.protocol.type.Facing;
import org.chubur.mineTV.protocol.type.LoopMode;
import org.chubur.mineTV.protocol.type.PlayState;
import org.chubur.mineTV.protocol.type.PlaybackMode;
import org.chubur.mineTV.screen.Cuboid;
import org.chubur.mineTV.screen.Screen;
import org.chubur.mineTV.storage.Database;
import org.chubur.mineTV.storage.Migrations;
import org.chubur.mineTV.storage.ScreenDao;
import org.chubur.mineTV.storage.StorageService;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class StorageTest {

    private static final PacketSender NO_SEND = new PacketSender() {
        @Override
        public void send(UUID player, S2CPacket packet) {
        }

        @Override
        public void sendNow(UUID player, S2CPacket packet) {
        }
    };

    private record Env(MineTVCore core, StorageService storage, Database db) {
    }

    private static Env open(File dir, AtomicLong clock) throws Exception {
        PluginConfig config = PluginConfig.testDefaults();
        Database db = new Database(config.database(), dir);
        Migrations.migrate(db, Logger.getLogger("test"));
        StorageService storage = new StorageService(db, clock::get, Logger.getLogger("test"));
        MineTVCore core = new MineTVCore(config, NO_SEND, (u, n) -> true, u -> 100, storage, clock::get,
                Logger.getLogger("test"), bound -> 0);
        storage.attach(core.registry());
        return new Env(core, storage, db);
    }

    @Test
    void screensSurviveARestartAndResumePlayback(@TempDir Path dir) throws Exception {
        AtomicLong clock = new AtomicLong(1_000_000);
        Env env = open(dir.toFile(), clock);
        Actor owner = Actor.player(UUID.randomUUID(), "Owner");
        Screen s = env.core().screens().create(owner, "Cinema", "minecraft:overworld",
                Cuboid.of(0, 64, 0, 9, 69, 0), Facing.SOUTH, 2).screen();
        env.core().screens().setLoop(owner, s, LoopMode.ALL);
        env.core().screens().trust(owner, s, UUID.randomUUID());
        env.core().engine().add(owner, s, -1, List.of(PlaybackEngine.NewItem.url("https://a.com/1.mp4"),
                new PlaybackEngine.NewItem("https://youtu.be/x", org.chubur.mineTV.protocol.type.SourceType.YOUTUBE,
                        "Clip", 600_000)), false);
        env.storage().flush(true);

        clock.addAndGet(30_000); // 30 s of playback, then a crash-free shutdown
        env.storage().shutdown();
        long savedAt = clock.get();

        clock.addAndGet(60_000); // server offline for a minute
        Env reopened = open(dir.toFile(), clock);
        Migrations.migrate(reopened.db(), Logger.getLogger("test")); // idempotent
        List<ScreenDao.Stored> stored = reopened.storage().dao().loadAll();
        assertEquals(1, stored.size());
        ScreenDao.Stored st = stored.getFirst();
        assertEquals(savedAt, st.savedAt());
        assertEquals("Cinema", st.snapshot().name());
        assertEquals(LoopMode.ALL, st.snapshot().loop());
        assertEquals(1, st.snapshot().trusted().size());
        assertEquals(2, st.snapshot().queue().size());
        assertEquals("Clip", st.snapshot().queue().get(1).title());
        assertEquals(PlaybackMode.SHARED, st.snapshot().mode());
        assertEquals(2, st.snapshot().rotation(), "rotation is persisted (schema v2)");

        Screen restored = Screen.restore(st.snapshot());
        reopened.core().registry().add(restored);
        reopened.core().engine().resumeAfterRestart(restored, st.savedAt());
        // PROTOCOL.md §11.4: SHARED comes back paused at the saved position.
        assertEquals(PlayState.PAUSED, restored.state());
        assertEquals(30_000, restored.positionAt(clock.get()), "paused at the saved position");
        assertEquals(2, restored.rotation());
        assertTrue(restored.playback().revision() > s.playback().revision() - 1);

        reopened.core().screens().delete(Actor.CONSOLE, restored);
        reopened.storage().flush(true);
        assertTrue(reopened.storage().dao().loadAll().isEmpty());
        reopened.storage().shutdown();
    }
}
