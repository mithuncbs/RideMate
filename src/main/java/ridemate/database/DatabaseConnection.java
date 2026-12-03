package ridemate.database;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.sql.Statement;

/**
 * Opens connections to the local SQLite database.
 *
 * <p>The database file defaults to {@code ridemate.db} in the working directory.
 * It can be relocated with {@code -Dridemate.db=/path/to/file.db}.</p>
 */
public final class DatabaseConnection {

    private static final String DB_PATH = System.getProperty("ridemate.db", "ridemate.db");
    private static final String URL = "jdbc:sqlite:" + DB_PATH;

    private DatabaseConnection() {
    }

    public static Connection getConnection() throws SQLException {
        Connection connection = DriverManager.getConnection(URL);
        try (Statement statement = connection.createStatement()) {
            statement.execute("PRAGMA foreign_keys = ON");
            // Wait for a competing writer instead of failing immediately with SQLITE_BUSY.
            statement.execute("PRAGMA busy_timeout = 5000");
        } catch (SQLException exception) {
            connection.close();
            throw exception;
        }
        return connection;
    }
}
