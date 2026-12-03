package ridemate.services;

import ridemate.database.DatabaseConnection;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.time.LocalDateTime;

/** Writes rows of admin_audit_log. */
final class AuditLog {

    private AuditLog() {
    }

    /** Inside the caller's transaction, so the log entry and the change succeed or fail together. */
    static void record(Connection connection, String adminId, String action,
                       String targetUserId, String details) throws SQLException {
        String sql = """
            INSERT INTO admin_audit_log (admin_id, action, target_user_id, details, created_at)
            VALUES (?, ?, ?, ?, ?)
        """;
        try (PreparedStatement ps = connection.prepareStatement(sql)) {
            ps.setString(1, adminId);
            ps.setString(2, action);
            ps.setString(3, targetUserId);
            ps.setString(4, details);
            ps.setString(5, LocalDateTime.now().toString());
            ps.executeUpdate();
        }
    }

    /** For changes that do not run in a transaction of their own (locations, fare rules). */
    static void record(String adminId, String action, String targetUserId, String details) {
        try (Connection connection = DatabaseConnection.getConnection()) {
            record(connection, adminId, action, targetUserId, details);
        } catch (SQLException e) {
            throw new IllegalStateException("Could not write the audit log.", e);
        }
    }
}
