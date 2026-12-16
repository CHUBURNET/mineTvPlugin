package org.chubur.mineTV.storage;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.nio.file.Path;
import java.sql.Connection;
import java.sql.Statement;
import java.util.List;
import java.util.logging.Logger;
import org.chubur.mineTV.config.PluginConfig;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** A database created by 1.0.0-beta.1 (schema v1) gains the rotation column with rotation 0. */
class MigrationV2Test {

    @Test
    void schemaV1ScreensGetRotationZero(@TempDir Path dir) throws Exception {
        Logger logger = Logger.getLogger("test");
        try (Database db = new Database(PluginConfig.testDefaults().database(), dir.toFile())) {
            Migrations.Ctx ctx = new Migrations.Ctx(db);
            try (Connection con = db.connection(); Statement st = con.createStatement()) {
                // Exactly what 1.0.0-beta.1 left behind: migration 1 and schema version 1.
                for (String sql : Migrations.MIGRATIONS.getFirst().statements().apply(ctx)) {
                    st.executeUpdate(sql);
                }
                st.executeUpdate("CREATE TABLE " + db.table("schema") + " (version INT NOT NULL)");
                st.executeUpdate("INSERT INTO " + db.table("schema") + " (version) VALUES (1)");
                st.executeUpdate("INSERT INTO " + db.table("screens") + " (id, name, owner, owner_name, world,"
                        + " min_x, min_y, min_z, max_x, max_y, max_z, facing, locked, mode, loop_mode, shuffle,"
                        + " autoplay, audio_mode, radius, fit, queue_revision, pb_revision, pb_item, pb_index,"
                        + " pb_state, pb_anchor_time, pb_anchor_pos, pb_speed, pb_saved_at) VALUES ("
                        + "'00000000-0000-0000-0000-000000000001', 'Old', '00000000-0000-0000-0000-000000000002',"
                        + " 'Steve', 'minecraft:overworld', 0, 64, 0, 3, 64, 3, 'UP', 0, 'SHARED', 'NONE', 0, 1,"
                        + " 'SPATIAL', 24, 'LETTERBOX', 0, 0, NULL, -1, 'IDLE', 0, 0, 1, 0)");
            }

            Migrations.migrate(db, logger);

            List<ScreenDao.Stored> stored = new ScreenDao(db, logger).loadAll();
            assertEquals(1, stored.size());
            assertEquals("Old", stored.getFirst().snapshot().name());
            assertEquals(0, stored.getFirst().snapshot().rotation());
            try (Connection con = db.connection(); Statement st = con.createStatement();
                 var rs = st.executeQuery("SELECT version FROM " + db.table("schema"))) {
                rs.next();
                assertEquals(2, rs.getInt(1));
            }
        }
    }
}
