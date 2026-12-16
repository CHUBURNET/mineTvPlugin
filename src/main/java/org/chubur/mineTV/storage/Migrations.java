package org.chubur.mineTV.storage;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.List;
import java.util.function.Function;
import java.util.logging.Logger;

/**
 * Schema-versioned migrations. Each migration runs once, in order, inside a transaction; the
 * applied version is stored in {@code <prefix>schema}. New migrations are only ever appended.
 */
public final class Migrations {

    /**
     * One schema step.
     *
     * @param version    target version
     * @param statements SQL statements produced for a dialect and a table-name mapper
     */
    record Migration(int version, Function<Ctx, List<String>> statements) {
    }

    /**
     * Context for producing SQL.
     *
     * @param db database
     */
    record Ctx(Database db) {
        String t(String name) {
            return db.table(name);
        }

        String tableSuffix() {
            return db.dialect() == Database.Dialect.MYSQL ? " ENGINE=InnoDB DEFAULT CHARSET=utf8mb4" : "";
        }
    }

    static final List<Migration> MIGRATIONS = List.of(
            new Migration(1, c -> List.of(
                    "CREATE TABLE " + c.t("screens") + " ("
                            + "id VARCHAR(36) NOT NULL PRIMARY KEY,"
                            + "name VARCHAR(64) NOT NULL,"
                            + "owner VARCHAR(36) NOT NULL,"
                            + "owner_name VARCHAR(16) NOT NULL,"
                            + "world VARCHAR(128) NOT NULL,"
                            + "min_x INT NOT NULL, min_y INT NOT NULL, min_z INT NOT NULL,"
                            + "max_x INT NOT NULL, max_y INT NOT NULL, max_z INT NOT NULL,"
                            + "facing VARCHAR(8) NOT NULL,"
                            + "locked BOOLEAN NOT NULL,"
                            + "mode VARCHAR(16) NOT NULL,"
                            + "loop_mode VARCHAR(8) NOT NULL,"
                            + "shuffle BOOLEAN NOT NULL,"
                            + "autoplay BOOLEAN NOT NULL,"
                            + "audio_mode VARCHAR(8) NOT NULL,"
                            + "radius FLOAT NOT NULL,"
                            + "fit VARCHAR(16) NOT NULL,"
                            + "queue_revision BIGINT NOT NULL,"
                            + "pb_revision BIGINT NOT NULL,"
                            + "pb_item VARCHAR(36) NULL,"
                            + "pb_index INT NOT NULL,"
                            + "pb_state VARCHAR(16) NOT NULL,"
                            + "pb_anchor_time BIGINT NOT NULL,"
                            + "pb_anchor_pos BIGINT NOT NULL,"
                            + "pb_speed FLOAT NOT NULL,"
                            + "pb_saved_at BIGINT NOT NULL"
                            + ")" + c.tableSuffix(),
                    "CREATE TABLE " + c.t("trusted") + " ("
                            + "screen_id VARCHAR(36) NOT NULL,"
                            + "player_id VARCHAR(36) NOT NULL,"
                            + "PRIMARY KEY (screen_id, player_id)"
                            + ")" + c.tableSuffix(),
                    "CREATE TABLE " + c.t("queue") + " ("
                            + "screen_id VARCHAR(36) NOT NULL,"
                            + "position INT NOT NULL,"
                            + "item_id VARCHAR(36) NOT NULL,"
                            + "url VARCHAR(2048) NOT NULL,"
                            + "source_type VARCHAR(16) NOT NULL,"
                            + "title VARCHAR(256) NOT NULL,"
                            + "duration_ms BIGINT NOT NULL,"
                            + "added_by VARCHAR(36) NOT NULL,"
                            + "PRIMARY KEY (screen_id, position)"
                            + ")" + c.tableSuffix())),
            // Protocol v2: picture rotation (PROTOCOL.md §11.1). Existing screens keep rotation 0.
            new Migration(2, c -> List.of(
                    "ALTER TABLE " + c.t("screens") + " ADD COLUMN rotation INT NOT NULL DEFAULT 0")));

    private Migrations() {
    }

    /** @return latest schema version */
    public static int latest() {
        return MIGRATIONS.getLast().version();
    }

    /**
     * Brings the schema to the latest version.
     *
     * @param db     database
     * @param logger logger
     * @throws SQLException on failure (nothing of a failed step is committed)
     */
    public static void migrate(Database db, Logger logger) throws SQLException {
        Ctx ctx = new Ctx(db);
        String schema = db.table("schema");
        try (Connection con = db.connection()) {
            try (Statement st = con.createStatement()) {
                st.executeUpdate("CREATE TABLE IF NOT EXISTS " + schema + " (version INT NOT NULL)"
                        + ctx.tableSuffix());
            }
            int current = 0;
            boolean hasRow = false;
            try (Statement st = con.createStatement(); ResultSet rs = st.executeQuery("SELECT version FROM " + schema)) {
                if (rs.next()) {
                    current = rs.getInt(1);
                    hasRow = true;
                }
            }
            if (current > latest()) {
                throw new SQLException("Database schema version " + current + " is newer than this plugin ("
                        + latest() + "). Update MineTV.");
            }
            boolean autoCommit = con.getAutoCommit();
            con.setAutoCommit(false);
            try {
                for (Migration m : MIGRATIONS) {
                    if (m.version() <= current) {
                        continue;
                    }
                    try (Statement st = con.createStatement()) {
                        for (String sql : m.statements().apply(ctx)) {
                            st.executeUpdate(sql);
                        }
                    }
                    String update = hasRow ? "UPDATE " + schema + " SET version = ?"
                            : "INSERT INTO " + schema + " (version) VALUES (?)";
                    try (PreparedStatement ps = con.prepareStatement(update)) {
                        ps.setInt(1, m.version());
                        ps.executeUpdate();
                    }
                    hasRow = true;
                    con.commit();
                    logger.info("Database migrated to schema version " + m.version());
                }
            } catch (SQLException e) {
                con.rollback();
                throw e;
            } finally {
                con.setAutoCommit(autoCommit);
            }
        }
    }
}
