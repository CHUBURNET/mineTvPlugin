package org.chubur.mineTV.storage;

import com.zaxxer.hikari.HikariConfig;
import com.zaxxer.hikari.HikariDataSource;
import java.io.File;
import java.sql.Connection;
import java.sql.SQLException;
import org.chubur.mineTV.config.PluginConfig;
import org.sqlite.SQLiteConfig;
import org.sqlite.SQLiteDataSource;

/** Connection pool for SQLite (bundled driver) or MySQL/MariaDB (MariaDB Connector/J via plugin libraries). */
public final class Database implements AutoCloseable {

    /** SQL dialect differences that matter for the schema. */
    public enum Dialect {
        /** SQLite. */
        SQLITE,
        /** MySQL / MariaDB. */
        MYSQL
    }

    private final HikariDataSource dataSource;
    private final Dialect dialect;
    private final String prefix;

    /**
     * Opens the pool.
     *
     * @param settings   database settings
     * @param dataFolder plugin folder (SQLite file location)
     */
    public Database(PluginConfig.Database settings, File dataFolder) {
        HikariConfig hikari = new HikariConfig();
        hikari.setPoolName("MineTV");
        if (settings.isMysql()) {
            dialect = Dialect.MYSQL;
            String props = settings.properties() == null || settings.properties().isBlank() ? ""
                    : "?" + settings.properties();
            hikari.setDriverClassName("org.mariadb.jdbc.Driver");
            hikari.setJdbcUrl("jdbc:mariadb://" + settings.host() + ":" + settings.port() + "/" + settings.name()
                    + props);
            hikari.setUsername(settings.user());
            hikari.setPassword(settings.password());
            hikari.setMaximumPoolSize(settings.poolSize());
        } else {
            dialect = Dialect.SQLITE;
            File file = new File(dataFolder, settings.sqliteFile());
            File parent = file.getAbsoluteFile().getParentFile();
            if (parent != null && !parent.exists() && !parent.mkdirs()) {
                throw new IllegalStateException("Cannot create " + parent);
            }
            SQLiteConfig sqlite = new SQLiteConfig();
            sqlite.setJournalMode(SQLiteConfig.JournalMode.WAL);
            sqlite.setSynchronous(SQLiteConfig.SynchronousMode.NORMAL);
            sqlite.setBusyTimeout(10_000);
            SQLiteDataSource ds = new SQLiteDataSource(sqlite);
            ds.setUrl("jdbc:sqlite:" + file.getAbsolutePath());
            hikari.setDataSource(ds);
            // SQLite allows one writer; a single connection serialises all access.
            hikari.setMaximumPoolSize(1);
        }
        hikari.setConnectionTimeout(15_000);
        // Do not connect in the constructor (it runs on the main thread); the first use is async.
        hikari.setInitializationFailTimeout(-1);
        this.dataSource = new HikariDataSource(hikari);
        this.prefix = settings.tablePrefix();
    }

    /** @return a pooled connection (close it after use) */
    public Connection connection() throws SQLException {
        return dataSource.getConnection();
    }

    /** @return dialect */
    public Dialect dialect() {
        return dialect;
    }

    /** @return full table name with prefix */
    public String table(String name) {
        return prefix + name;
    }

    @Override
    public void close() {
        dataSource.close();
    }
}
