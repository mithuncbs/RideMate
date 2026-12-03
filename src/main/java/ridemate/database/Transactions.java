package ridemate.database;

import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Statement;

/**
 * Runs several SQL statements as one atomic unit.
 *
 * <p>A write lock is taken up-front ({@code BEGIN IMMEDIATE}) so that two users
 * changing the same ride at the same time are serialized instead of racing.
 * Any exception rolls everything back.</p>
 */
public final class Transactions {

    @FunctionalInterface
    public interface Work<T> {
        T run(Connection connection) throws SQLException;
    }

    private Transactions() {
    }

    /**
     * @param failureMessage user-safe message used if a database error occurs
     *                       (the original SQLException is kept as the cause)
     */
    public static <T> T run(String failureMessage, Work<T> work) {
        try (Connection connection = DatabaseConnection.getConnection()) {
            execute(connection, "BEGIN IMMEDIATE");
            try {
                T result = work.run(connection);
                execute(connection, "COMMIT");
                return result;
            } catch (Throwable failure) {
                rollbackQuietly(connection, failure);
                throw failure;
            }
        } catch (SQLException e) {
            throw new IllegalStateException(failureMessage, e);
        }
    }

    private static void execute(Connection connection, String sql) throws SQLException {
        try (Statement statement = connection.createStatement()) {
            statement.execute(sql);
        }
    }

    private static void rollbackQuietly(Connection connection, Throwable original) {
        try {
            execute(connection, "ROLLBACK");
        } catch (SQLException rollbackFailure) {
            // Keep the original failure as the primary error and attach this one.
            original.addSuppressed(rollbackFailure);
        }
    }
}
