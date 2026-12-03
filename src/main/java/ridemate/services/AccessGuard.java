package ridemate.services;

import ridemate.database.DatabaseConnection;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;

/**
 * Authorization checks that read the <em>database</em>, not the in-memory session object,
 * so a deactivated or demoted account is stopped immediately and hiding a UI button is never
 * the only protection.
 */
public final class AccessGuard {

    private AccessGuard() {
    }

    /** Requires an existing, active account; if {@code role} is non-null the role must match. */
    public static void requireActiveUser(Connection connection, String userId, String role) throws SQLException {
        String sql = "SELECT role, is_active FROM users WHERE user_id = ?";
        try (PreparedStatement ps = connection.prepareStatement(sql)) {
            ps.setString(1, userId);
            try (ResultSet rs = ps.executeQuery()) {
                if (!rs.next()) {
                    throw new NotAuthorizedException("Account not found.");
                }
                if (role != null && !role.equals(rs.getString("role"))) {
                    throw new NotAuthorizedException("You are not allowed to perform this action.");
                }
                if (rs.getInt("is_active") != 1) {
                    throw new NotAuthorizedException("This account has been deactivated.");
                }
            }
        }
    }

    public static void requireAdmin(Connection connection, String adminId) throws SQLException {
        if (adminId == null) {
            throw new NotAuthorizedException("Administrator access is required.");
        }
        requireActiveUser(connection, adminId, "ADMIN");
    }

    public static void requireAdmin(String adminId) {
        try (Connection connection = DatabaseConnection.getConnection()) {
            requireAdmin(connection, adminId);
        } catch (SQLException e) {
            throw new IllegalStateException("Could not verify administrator access.", e);
        }
    }

    /** Non-throwing variant for use inside a transaction. */
    public static boolean isActiveInTransaction(Connection connection, String userId) throws SQLException {
        try (PreparedStatement ps = connection.prepareStatement("SELECT is_active FROM users WHERE user_id = ?")) {
            ps.setString(1, userId);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next() && rs.getInt(1) == 1;
            }
        }
    }

    public static boolean isActive(String userId) {
        if (userId == null) {
            return false;
        }
        try (Connection connection = DatabaseConnection.getConnection()) {
            requireActiveUser(connection, userId, null);
            return true;
        } catch (NotAuthorizedException e) {
            return false;
        } catch (SQLException e) {
            throw new IllegalStateException("Could not verify the account.", e);
        }
    }
}
