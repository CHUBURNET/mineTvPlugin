package org.chubur.mineTV.storage;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.logging.Logger;
import org.chubur.mineTV.protocol.data.PlaybackState;
import org.chubur.mineTV.protocol.data.QueueItem;
import org.chubur.mineTV.protocol.type.AudioMode;
import org.chubur.mineTV.protocol.type.Facing;
import org.chubur.mineTV.protocol.type.FitMode;
import org.chubur.mineTV.protocol.type.LoopMode;
import org.chubur.mineTV.protocol.type.PlayState;
import org.chubur.mineTV.protocol.type.PlaybackMode;
import org.chubur.mineTV.protocol.type.SourceType;
import org.chubur.mineTV.screen.Cuboid;
import org.chubur.mineTV.screen.ScreenSnapshot;

/** Plain JDBC access to the screen tables. Every method blocks: call it from the async scheduler only. */
public final class ScreenDao {

    /**
     * A loaded screen.
     *
     * @param snapshot persisted fields
     * @param savedAt  server time the timeline anchor was written
     */
    public record Stored(ScreenSnapshot snapshot, long savedAt) {
    }

    private final Database db;
    private final Logger logger;

    /**
     * @param db     database
     * @param logger logger
     */
    public ScreenDao(Database db, Logger logger) {
        this.db = db;
        this.logger = logger;
    }

    private static <E extends Enum<E>> E parse(Class<E> type, String value, E fallback) {
        try {
            return Enum.valueOf(type, value);
        } catch (IllegalArgumentException | NullPointerException e) {
            return fallback;
        }
    }

    /** @return every stored screen; rows that cannot be parsed are skipped with a warning */
    public List<Stored> loadAll() throws SQLException {
        Map<UUID, Set<UUID>> trusted = new HashMap<>();
        Map<UUID, List<QueueItem>> queues = new HashMap<>();
        List<Stored> result = new ArrayList<>();
        try (Connection con = db.connection(); Statement st = con.createStatement()) {
            try (ResultSet rs = st.executeQuery("SELECT screen_id, player_id FROM " + db.table("trusted"))) {
                while (rs.next()) {
                    trusted.computeIfAbsent(UUID.fromString(rs.getString(1)), k -> new HashSet<>())
                            .add(UUID.fromString(rs.getString(2)));
                }
            }
            try (ResultSet rs = st.executeQuery("SELECT screen_id, item_id, url, source_type, title, duration_ms,"
                    + " added_by FROM " + db.table("queue") + " ORDER BY screen_id, position")) {
                while (rs.next()) {
                    queues.computeIfAbsent(UUID.fromString(rs.getString(1)), k -> new ArrayList<>())
                            .add(new QueueItem(UUID.fromString(rs.getString(2)), rs.getString(3),
                                    parse(SourceType.class, rs.getString(4), SourceType.DIRECT), rs.getString(5),
                                    rs.getLong(6), UUID.fromString(rs.getString(7))));
                }
            }
            try (ResultSet rs = st.executeQuery("SELECT * FROM " + db.table("screens"))) {
                while (rs.next()) {
                    try {
                        UUID id = UUID.fromString(rs.getString("id"));
                        String item = rs.getString("pb_item");
                        PlaybackState playback = new PlaybackState(rs.getLong("pb_revision"),
                                item == null ? null : UUID.fromString(item), rs.getInt("pb_index"),
                                parse(PlayState.class, rs.getString("pb_state"), PlayState.IDLE),
                                rs.getLong("pb_anchor_time"), rs.getLong("pb_anchor_pos"), rs.getFloat("pb_speed"));
                        ScreenSnapshot snap = new ScreenSnapshot(id, rs.getString("name"),
                                UUID.fromString(rs.getString("owner")), rs.getString("owner_name"),
                                rs.getString("world"),
                                new Cuboid(rs.getInt("min_x"), rs.getInt("min_y"), rs.getInt("min_z"),
                                        rs.getInt("max_x"), rs.getInt("max_y"), rs.getInt("max_z")),
                                parse(Facing.class, rs.getString("facing"), Facing.NORTH),
                                rs.getBoolean("locked"), Set.copyOf(trusted.getOrDefault(id, Set.of())),
                                parse(PlaybackMode.class, rs.getString("mode"), PlaybackMode.SHARED),
                                parse(LoopMode.class, rs.getString("loop_mode"), LoopMode.NONE),
                                rs.getBoolean("shuffle"), rs.getBoolean("autoplay"),
                                parse(AudioMode.class, rs.getString("audio_mode"), AudioMode.SPATIAL),
                                rs.getFloat("radius"), parse(FitMode.class, rs.getString("fit"), FitMode.LETTERBOX),
                                rs.getInt("rotation"),
                                List.copyOf(queues.getOrDefault(id, List.of())), rs.getLong("queue_revision"),
                                playback);
                        result.add(new Stored(snap, rs.getLong("pb_saved_at")));
                    } catch (IllegalArgumentException | NullPointerException e) {
                        logger.warning("Skipping unreadable screen row " + rs.getString("id") + ": " + e);
                    }
                }
            }
        }
        return result;
    }

    /** Inserts or updates the screen row (settings + timeline). */
    public void saveScreen(Connection con, ScreenSnapshot s, long savedAt) throws SQLException {
        String table = db.table("screens");
        String columns = "name = ?, owner = ?, owner_name = ?, world = ?, min_x = ?, min_y = ?, min_z = ?,"
                + " max_x = ?, max_y = ?, max_z = ?, facing = ?, locked = ?, mode = ?, loop_mode = ?, shuffle = ?,"
                + " autoplay = ?, audio_mode = ?, radius = ?, fit = ?, rotation = ?, queue_revision = ?, pb_revision = ?,"
                + " pb_item = ?, pb_index = ?, pb_state = ?, pb_anchor_time = ?, pb_anchor_pos = ?, pb_speed = ?,"
                + " pb_saved_at = ?";
        int updated;
        try (PreparedStatement ps = con.prepareStatement("UPDATE " + table + " SET " + columns + " WHERE id = ?")) {
            int i = bind(ps, s, savedAt);
            ps.setString(i, s.id().toString());
            updated = ps.executeUpdate();
        }
        if (updated == 0) {
            try (PreparedStatement ps = con.prepareStatement("INSERT INTO " + table + " (name, owner, owner_name,"
                    + " world, min_x, min_y, min_z, max_x, max_y, max_z, facing, locked, mode, loop_mode, shuffle,"
                    + " autoplay, audio_mode, radius, fit, rotation, queue_revision, pb_revision, pb_item, pb_index, pb_state,"
                    + " pb_anchor_time, pb_anchor_pos, pb_speed, pb_saved_at, id)"
                    + " VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)")) {
                int i = bind(ps, s, savedAt);
                ps.setString(i, s.id().toString());
                ps.executeUpdate();
            }
        }
    }

    private static int bind(PreparedStatement ps, ScreenSnapshot s, long savedAt) throws SQLException {
        int i = 1;
        ps.setString(i++, s.name());
        ps.setString(i++, s.owner().toString());
        ps.setString(i++, s.ownerName());
        ps.setString(i++, s.world());
        ps.setInt(i++, s.bounds().minX());
        ps.setInt(i++, s.bounds().minY());
        ps.setInt(i++, s.bounds().minZ());
        ps.setInt(i++, s.bounds().maxX());
        ps.setInt(i++, s.bounds().maxY());
        ps.setInt(i++, s.bounds().maxZ());
        ps.setString(i++, s.facing().name());
        ps.setBoolean(i++, s.locked());
        ps.setString(i++, s.mode().name());
        ps.setString(i++, s.loop().name());
        ps.setBoolean(i++, s.shuffle());
        ps.setBoolean(i++, s.autoplay());
        ps.setString(i++, s.audioMode().name());
        ps.setFloat(i++, s.radius());
        ps.setString(i++, s.fit().name());
        ps.setInt(i++, s.rotation());
        ps.setLong(i++, s.queueRevision());
        PlaybackState p = s.playback();
        ps.setLong(i++, p.revision());
        ps.setString(i++, p.itemId() == null ? null : p.itemId().toString());
        ps.setInt(i++, p.queueIndex());
        ps.setString(i++, p.state().name());
        ps.setLong(i++, p.anchorServerTimeMs());
        ps.setLong(i++, p.anchorPositionMs());
        ps.setFloat(i++, p.speed());
        ps.setLong(i++, savedAt);
        return i;
    }

    /** Replaces the stored queue of a screen. */
    public void saveQueue(Connection con, UUID screen, List<QueueItem> queue) throws SQLException {
        try (PreparedStatement del = con.prepareStatement("DELETE FROM " + db.table("queue") + " WHERE screen_id = ?")) {
            del.setString(1, screen.toString());
            del.executeUpdate();
        }
        if (queue.isEmpty()) {
            return;
        }
        try (PreparedStatement ins = con.prepareStatement("INSERT INTO " + db.table("queue")
                + " (screen_id, position, item_id, url, source_type, title, duration_ms, added_by)"
                + " VALUES (?, ?, ?, ?, ?, ?, ?, ?)")) {
            int pos = 0;
            for (QueueItem item : queue) {
                ins.setString(1, screen.toString());
                ins.setInt(2, pos++);
                ins.setString(3, item.itemId().toString());
                ins.setString(4, item.url());
                ins.setString(5, item.sourceType().name());
                ins.setString(6, item.title());
                ins.setLong(7, item.durationMs());
                ins.setString(8, item.addedBy().toString());
                ins.addBatch();
            }
            ins.executeBatch();
        }
    }

    /** Replaces the stored trust list of a screen. */
    public void saveTrusted(Connection con, UUID screen, Set<UUID> players) throws SQLException {
        try (PreparedStatement del = con.prepareStatement("DELETE FROM " + db.table("trusted")
                + " WHERE screen_id = ?")) {
            del.setString(1, screen.toString());
            del.executeUpdate();
        }
        if (players.isEmpty()) {
            return;
        }
        try (PreparedStatement ins = con.prepareStatement("INSERT INTO " + db.table("trusted")
                + " (screen_id, player_id) VALUES (?, ?)")) {
            for (UUID p : players) {
                ins.setString(1, screen.toString());
                ins.setString(2, p.toString());
                ins.addBatch();
            }
            ins.executeBatch();
        }
    }

    /** Deletes a screen with its queue and trust list. */
    public void delete(Connection con, UUID screen) throws SQLException {
        for (String table : new String[] {"queue", "trusted", "screens"}) {
            String column = table.equals("screens") ? "id" : "screen_id";
            try (PreparedStatement ps = con.prepareStatement("DELETE FROM " + db.table(table) + " WHERE " + column
                    + " = ?")) {
                ps.setString(1, screen.toString());
                ps.executeUpdate();
            }
        }
    }
}
