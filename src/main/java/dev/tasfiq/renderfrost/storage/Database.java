package dev.tasfiq.renderfrost.storage;

import dev.tasfiq.renderfrost.RenderfrostCore;
import org.bukkit.configuration.file.FileConfiguration;

import java.io.File;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.Locale;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

/**
 * Small JDBC wrapper. SQLite (default) and MySQL/MariaDB are supported using the drivers that ship with Paper.
 * All access goes through one serialized connection, so callers never have to think about locking.
 */
public final class Database {

    @FunctionalInterface
    public interface SqlFunction<T> {
        T apply(Connection connection) throws SQLException;
    }

    @FunctionalInterface
    public interface SqlConsumer {
        void accept(Connection connection) throws SQLException;
    }

    private final RenderfrostCore plugin;
    private final Object lock = new Object();
    private ExecutorService executor;
    private Connection connection;
    private boolean mysql;
    private String url;
    private String user;
    private String password;

    public Database(RenderfrostCore plugin) {
        this.plugin = plugin;
    }

    public boolean isMysql() {
        return mysql;
    }

    public String typeName() {
        return mysql ? "MySQL" : "SQLite";
    }

    public void connect() throws SQLException {
        FileConfiguration cfg = plugin.getConfig();
        String type = cfg.getString("storage.type", "SQLITE").toUpperCase(Locale.ROOT);
        mysql = type.equals("MYSQL") || type.equals("MARIADB");

        try {
            if (mysql) {
                Class.forName("com.mysql.cj.jdbc.Driver");
                String host = cfg.getString("storage.mysql.host", "localhost");
                int port = cfg.getInt("storage.mysql.port", 3306);
                String db = cfg.getString("storage.mysql.database", "renderfrost");
                String params = cfg.getString("storage.mysql.params", "useSSL=false&characterEncoding=utf8&autoReconnect=true");
                url = "jdbc:mysql://" + host + ":" + port + "/" + db + "?" + params;
                user = cfg.getString("storage.mysql.username", "root");
                password = cfg.getString("storage.mysql.password", "");
            } else {
                Class.forName("org.sqlite.JDBC");
                if (!plugin.getDataFolder().exists() && !plugin.getDataFolder().mkdirs()) {
                    throw new SQLException("Could not create plugin data folder");
                }
                File file = new File(plugin.getDataFolder(), cfg.getString("storage.sqlite-file", "renderfrost.db"));
                url = "jdbc:sqlite:" + file.getAbsolutePath();
                user = null;
                password = null;
            }
        } catch (ClassNotFoundException ex) {
            throw new SQLException("JDBC driver for " + type + " is not available on this server", ex);
        }

        executor = Executors.newSingleThreadExecutor(runnable -> {
            Thread thread = new Thread(runnable, "RenderfrostCore-DB");
            thread.setDaemon(true);
            return thread;
        });

        synchronized (lock) {
            open();
            createSchema();
        }
    }

    private void open() throws SQLException {
        if (connection != null) {
            try {
                connection.close();
            } catch (SQLException ignored) {
                // replacing a dead connection
            }
        }
        connection = mysql && user != null
                ? DriverManager.getConnection(url, user, password)
                : DriverManager.getConnection(url);
        if (!mysql) {
            try (Statement st = connection.createStatement()) {
                st.execute("PRAGMA journal_mode=WAL");
                st.execute("PRAGMA synchronous=NORMAL");
                st.execute("PRAGMA busy_timeout=5000");
            }
        }
    }

    private Connection conn() throws SQLException {
        if (connection == null || connection.isClosed() || (mysql && !connection.isValid(2))) {
            open();
        }
        return connection;
    }

    private void createSchema() throws SQLException {
        String ai = mysql ? "BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY" : "INTEGER PRIMARY KEY AUTOINCREMENT";
        String tail = mysql ? " DEFAULT CHARSET=utf8mb4" : "";
        try (Statement st = connection.createStatement()) {
            st.execute("CREATE TABLE IF NOT EXISTS rf_players ("
                    + "uuid VARCHAR(36) NOT NULL PRIMARY KEY,"
                    + "name VARCHAR(32) NOT NULL,"
                    + "name_lower VARCHAR(32) NOT NULL,"
                    + "last_ip VARCHAR(64),"
                    + "first_seen BIGINT NOT NULL,"
                    + "last_seen BIGINT NOT NULL)" + tail);
            st.execute("CREATE TABLE IF NOT EXISTS rf_punishments ("
                    + "id " + ai + ","
                    + "type VARCHAR(8) NOT NULL,"
                    + "uuid VARCHAR(36) NOT NULL,"
                    + "name VARCHAR(32) NOT NULL,"
                    + "reason TEXT NOT NULL,"
                    + "actor_name VARCHAR(64) NOT NULL,"
                    + "actor_uuid VARCHAR(36),"
                    + "actor_source VARCHAR(16) NOT NULL,"
                    + "created BIGINT NOT NULL,"
                    + "expires BIGINT NOT NULL,"
                    + "active INT NOT NULL,"
                    + "removed_by VARCHAR(64),"
                    + "removed_at BIGINT NOT NULL DEFAULT 0,"
                    + "removed_reason TEXT,"
                    + "silent INT NOT NULL DEFAULT 0)" + tail);
            st.execute("CREATE TABLE IF NOT EXISTS rf_groups ("
                    + "name VARCHAR(64) NOT NULL PRIMARY KEY,"
                    + "weight INT NOT NULL,"
                    + "prefix TEXT,"
                    + "suffix TEXT)" + tail);
            st.execute("CREATE TABLE IF NOT EXISTS rf_group_parents ("
                    + "group_name VARCHAR(64) NOT NULL,"
                    + "parent VARCHAR(64) NOT NULL,"
                    + "PRIMARY KEY (group_name, parent))" + tail);
            st.execute("CREATE TABLE IF NOT EXISTS rf_group_nodes ("
                    + "group_name VARCHAR(64) NOT NULL,"
                    + "node VARCHAR(190) NOT NULL,"
                    + "allowed INT NOT NULL,"
                    + "expiry BIGINT NOT NULL,"
                    + "PRIMARY KEY (group_name, node))" + tail);
            st.execute("CREATE TABLE IF NOT EXISTS rf_user_groups ("
                    + "uuid VARCHAR(36) NOT NULL,"
                    + "group_name VARCHAR(64) NOT NULL,"
                    + "expiry BIGINT NOT NULL,"
                    + "PRIMARY KEY (uuid, group_name))" + tail);
            st.execute("CREATE TABLE IF NOT EXISTS rf_user_nodes ("
                    + "uuid VARCHAR(36) NOT NULL,"
                    + "node VARCHAR(190) NOT NULL,"
                    + "allowed INT NOT NULL,"
                    + "expiry BIGINT NOT NULL,"
                    + "PRIMARY KEY (uuid, node))" + tail);
            st.execute("CREATE TABLE IF NOT EXISTS rf_ignores ("
                    + "uuid VARCHAR(36) NOT NULL,"
                    + "target_uuid VARCHAR(36) NOT NULL,"
                    + "target_name VARCHAR(32) NOT NULL,"
                    + "PRIMARY KEY (uuid, target_uuid))" + tail);
            st.execute("CREATE TABLE IF NOT EXISTS rf_flags ("
                    + "uuid VARCHAR(36) NOT NULL,"
                    + "flag VARCHAR(32) NOT NULL,"
                    + "PRIMARY KEY (uuid, flag))" + tail);
        }
        // CREATE INDEX IF NOT EXISTS is not portable to MySQL, so failures (index already exists) are ignored.
        for (String index : new String[]{
                "CREATE INDEX idx_rf_players_name ON rf_players (name_lower)",
                "CREATE INDEX idx_rf_punish_uuid ON rf_punishments (uuid)",
                "CREATE INDEX idx_rf_punish_active ON rf_punishments (active, type)"}) {
            try (Statement st = connection.createStatement()) {
                st.execute(index);
            } catch (SQLException ignored) {
                // already exists
            }
        }
    }

    /** Runs a query on the calling thread. Use only during startup/shutdown. */
    public <T> T query(SqlFunction<T> function) throws SQLException {
        synchronized (lock) {
            return function.apply(conn());
        }
    }

    public <T> CompletableFuture<T> async(SqlFunction<T> function) {
        return CompletableFuture.supplyAsync(() -> {
            try {
                return query(function);
            } catch (SQLException ex) {
                throw new CompletionException(ex);
            }
        }, executor);
    }

    public CompletableFuture<Void> asyncRun(SqlConsumer consumer) {
        return async(connection -> {
            consumer.accept(connection);
            return null;
        });
    }

    public void close() {
        if (executor != null) {
            executor.shutdown();
            try {
                if (!executor.awaitTermination(5, TimeUnit.SECONDS)) {
                    executor.shutdownNow();
                }
            } catch (InterruptedException ex) {
                executor.shutdownNow();
                Thread.currentThread().interrupt();
            }
        }
        synchronized (lock) {
            if (connection != null) {
                try {
                    connection.close();
                } catch (SQLException ignored) {
                    // shutting down
                }
                connection = null;
            }
        }
    }
}
