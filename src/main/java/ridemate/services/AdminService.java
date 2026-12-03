package ridemate.services;

import ridemate.database.DatabaseConnection;
import ridemate.database.Transactions;
import ridemate.models.AdminStats;
import ridemate.models.AuditEntry;
import ridemate.models.Driver;
import ridemate.models.User;
import ridemate.utils.TimeUtil;
import ridemate.utils.Validation;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Administrator operations on passenger and driver accounts.
 *
 * <p>Every method takes the acting administrator's id and re-checks in the database that this
 * account exists, is active and has the ADMIN role. Hiding a button is therefore never the only
 * protection. An administrator can not modify or deactivate their own account (or any other
 * administrator) through these methods.</p>
 */
public final class AdminService {

    public enum StatusFilter { ALL, ACTIVE, INACTIVE }

    private static final AdminService INSTANCE = new AdminService();

    private AdminService() {
    }

    public static AdminService getInstance() {
        return INSTANCE;
    }

    // ------------------------------------------------------------------
    // Overview statistics
    // ------------------------------------------------------------------

    public AdminStats getStats(String adminId) {
        AccessGuard.requireAdmin(adminId);
        try (Connection connection = DatabaseConnection.getConnection()) {

            int passengers = count(connection, "SELECT COUNT(*) FROM users WHERE role = 'PASSENGER'");
            int activePassengers = count(connection, "SELECT COUNT(*) FROM users WHERE role = 'PASSENGER' AND is_active = 1");
            int drivers = count(connection, "SELECT COUNT(*) FROM users WHERE role = 'DRIVER'");
            int activeDrivers = count(connection, "SELECT COUNT(*) FROM users WHERE role = 'DRIVER' AND is_active = 1");
            int verified = count(connection, "SELECT COUNT(*) FROM users WHERE role IN ('PASSENGER','DRIVER') AND is_verified = 1");
            int available = count(connection, "SELECT COUNT(*) FROM users WHERE role = 'DRIVER' AND is_active = 1 AND is_available = 1");
            int ratings = count(connection, "SELECT COUNT(*) FROM ratings");

            int requested = count(connection, "SELECT COUNT(*) FROM rides WHERE status = 'REQUESTED'");
            int accepted = count(connection, "SELECT COUNT(*) FROM rides WHERE status = 'ACCEPTED'");
            int completed = count(connection, "SELECT COUNT(*) FROM rides WHERE status = 'COMPLETED'");
            int rejected = count(connection, "SELECT COUNT(*) FROM rides WHERE status = 'REJECTED'");
            int cancelled = count(connection, "SELECT COUNT(*) FROM rides WHERE status = 'CANCELLED'");

            double fareTotal;
            try (PreparedStatement ps = connection.prepareStatement(
                    "SELECT COALESCE(SUM(estimated_fare), 0) FROM rides WHERE status = 'COMPLETED'");
                 ResultSet rs = ps.executeQuery()) {
                fareTotal = rs.next() ? rs.getDouble(1) : 0;
            }

            return new AdminStats(passengers, activePassengers, drivers, activeDrivers, verified, available,
                    requested, accepted, completed, rejected, cancelled, fareTotal, ratings);
        } catch (SQLException e) {
            throw new IllegalStateException("Could not load the statistics.", e);
        }
    }

    private int count(Connection connection, String sql) throws SQLException {
        try (PreparedStatement ps = connection.prepareStatement(sql); ResultSet rs = ps.executeQuery()) {
            return rs.next() ? rs.getInt(1) : 0;
        }
    }

    // ------------------------------------------------------------------
    // Listing, searching, filtering
    // ------------------------------------------------------------------

    /**
     * @param role   "PASSENGER", "DRIVER", or null for both
     * @param search matched against name, email, phone, user id and vehicle registration; may be blank
     */
    public List<User> listUsers(String adminId, String role, String search, StatusFilter status) {
        AccessGuard.requireAdmin(adminId);

        StringBuilder sql = new StringBuilder(UserMapper.SELECT_USER);
        List<String> params = new ArrayList<>();
        sql.append(" WHERE u.role IN ('PASSENGER', 'DRIVER')");

        if (role != null) {
            if (!"PASSENGER".equals(role) && !"DRIVER".equals(role)) {
                throw new IllegalArgumentException("Unknown role filter.");
            }
            sql.append(" AND u.role = ?");
            params.add(role);
        }
        if (status == StatusFilter.ACTIVE) {
            sql.append(" AND u.is_active = 1");
        } else if (status == StatusFilter.INACTIVE) {
            sql.append(" AND u.is_active = 0");
        }
        if (search != null && !search.isBlank()) {
            String pattern = "%" + escapeLike(search.trim().toLowerCase(Locale.ROOT)) + "%";
            sql.append(" AND (LOWER(u.name) LIKE ? ESCAPE '\\' OR LOWER(u.email) LIKE ? ESCAPE '\\'"
                    + " OR u.phone LIKE ? ESCAPE '\\' OR LOWER(u.user_id) LIKE ? ESCAPE '\\'"
                    + " OR LOWER(COALESCE(u.vehicle_registration, '')) LIKE ? ESCAPE '\\')");
            for (int i = 0; i < 5; i++) {
                params.add(pattern);
            }
        }
        sql.append(" ORDER BY u.created_at DESC, u.name");

        List<User> users = new ArrayList<>();
        try (Connection connection = DatabaseConnection.getConnection();
             PreparedStatement ps = connection.prepareStatement(sql.toString())) {
            for (int i = 0; i < params.size(); i++) {
                ps.setString(i + 1, params.get(i));
            }
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    users.add(UserMapper.map(rs));
                }
            }
            return users;
        } catch (SQLException e) {
            throw new IllegalStateException("Could not load users.", e);
        }
    }

    public User getUserDetails(String adminId, String userId) {
        AccessGuard.requireAdmin(adminId);
        User user = UserService.getInstance().findById(userId);
        if (user == null || "ADMIN".equals(user.getRoleCode())) {
            throw new IllegalArgumentException("User not found.");
        }
        return user;
    }

    private static String escapeLike(String text) {
        return text.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_");
    }

    // ------------------------------------------------------------------
    // Activate / deactivate
    // ------------------------------------------------------------------

    public void setUserActive(String adminId, String targetUserId, boolean active) {
        Transactions.run("Could not change the account status.", connection -> {
            AccessGuard.requireAdmin(connection, adminId);

            if (adminId.equals(targetUserId)) {
                throw new NotAuthorizedException("You cannot change your own account.");
            }

            String role;
            boolean currentlyActive;
            try (PreparedStatement ps = connection.prepareStatement(
                    "SELECT role, is_active FROM users WHERE user_id = ?")) {
                ps.setString(1, targetUserId);
                try (ResultSet rs = ps.executeQuery()) {
                    if (!rs.next()) {
                        throw new IllegalArgumentException("User not found.");
                    }
                    role = rs.getString("role");
                    currentlyActive = rs.getInt("is_active") == 1;
                }
            }
            if (!"PASSENGER".equals(role) && !"DRIVER".equals(role)) {
                throw new NotAuthorizedException("Administrator accounts cannot be changed here.");
            }
            if (currentlyActive == active) {
                return null;
            }

            if (!active) {
                if (UserService.hasActiveRide(connection, targetUserId)) {
                    throw new IllegalArgumentException(
                            "This user has an active ride. Deactivate them after it is completed or cancelled.");
                }
                if ("DRIVER".equals(role)) {
                    try (PreparedStatement ps = connection.prepareStatement(
                            "UPDATE users SET is_available = 0 WHERE user_id = ?")) {
                        ps.setString(1, targetUserId);
                        ps.executeUpdate();
                    }
                    try (PreparedStatement ps = connection.prepareStatement(
                            "UPDATE rides SET status = 'REJECTED' WHERE driver_id = ? AND status = 'REQUESTED'")) {
                        ps.setString(1, targetUserId);
                        ps.executeUpdate();
                    }
                }
            }

            try (PreparedStatement ps = connection.prepareStatement(
                    "UPDATE users SET is_active = ? WHERE user_id = ? AND role IN ('PASSENGER','DRIVER')")) {
                ps.setInt(1, active ? 1 : 0);
                ps.setString(2, targetUserId);
                if (ps.executeUpdate() != 1) {
                    throw new IllegalStateException("The account changed while it was being updated.");
                }
            }
            AuditLog.record(connection, adminId, active ? "USER_ACTIVATED" : "USER_DEACTIVATED",
                    targetUserId, role + " account " + (active ? "activated" : "deactivated"));
            return null;
        });
    }

    // ------------------------------------------------------------------
    // Edit permitted information
    // ------------------------------------------------------------------

    /**
     * Admins may correct name, phone and (for drivers) vehicle details. Email, role, password and
     * verification status are deliberately not editable here.
     */
    public void updateUserInfo(String adminId, String targetUserId, String name, String phone,
                               String vehicleType, String vehicleRegistration) {

        String cleanName = Validation.requireName(name);
        String cleanPhone = Validation.requirePhone(phone);

        Transactions.run("Could not update the user.", connection -> {
            AccessGuard.requireAdmin(connection, adminId);
            if (adminId.equals(targetUserId)) {
                throw new NotAuthorizedException("You cannot change your own account.");
            }

            User before = UserService.findById(connection, targetUserId);
            if (before == null || "ADMIN".equals(before.getRoleCode())) {
                throw new IllegalArgumentException("User not found.");
            }

            StringBuilder changes = new StringBuilder();
            appendChange(changes, "name", before.getName(), cleanName);
            appendChange(changes, "phone", before.getPhone(), cleanPhone);

            if (before instanceof Driver driver) {
                String type = Validation.requireVehicleType(vehicleType);
                String registration = Validation.requireVehicleRegistration(vehicleRegistration);
                if (!type.equalsIgnoreCase(driver.getVehicleType()) && UserService.hasActiveRide(connection, targetUserId)) {
                    throw new IllegalArgumentException(
                            "The vehicle type cannot be changed while the driver has an active ride.");
                }
                appendChange(changes, "vehicle type", driver.getVehicleType(), type);
                appendChange(changes, "registration", driver.getVehicleRegistration(), registration);
                try (PreparedStatement ps = connection.prepareStatement("""
                        UPDATE users SET name = ?, phone = ?, vehicle_type = ?, vehicle_registration = ?
                        WHERE user_id = ? AND role = 'DRIVER'""")) {
                    ps.setString(1, cleanName);
                    ps.setString(2, cleanPhone);
                    ps.setString(3, type);
                    ps.setString(4, registration);
                    ps.setString(5, targetUserId);
                    ps.executeUpdate();
                }
            } else {
                try (PreparedStatement ps = connection.prepareStatement(
                        "UPDATE users SET name = ?, phone = ? WHERE user_id = ? AND role = 'PASSENGER'")) {
                    ps.setString(1, cleanName);
                    ps.setString(2, cleanPhone);
                    ps.setString(3, targetUserId);
                    ps.executeUpdate();
                }
            }

            AuditLog.record(connection, adminId, "USER_EDITED", targetUserId,
                    changes.length() == 0 ? "No fields changed" : changes.toString());
            return null;
        });
    }

    private static void appendChange(StringBuilder out, String field, String before, String after) {
        if (before == null ? after != null : !before.equals(after)) {
            if (out.length() > 0) {
                out.append("; ");
            }
            out.append(field).append(": ").append(before == null ? "-" : before).append(" → ").append(after);
        }
    }

    // ------------------------------------------------------------------
    // Audit log
    // ------------------------------------------------------------------

    public List<AuditEntry> getAuditLog(String adminId, int limit) {
        AccessGuard.requireAdmin(adminId);
        String sql = """
            SELECT l.log_id, l.admin_id, a.name AS admin_name, l.action, l.target_user_id,
                   t.name AS target_name, l.details, l.created_at
            FROM admin_audit_log l
            JOIN users a ON a.user_id = l.admin_id
            LEFT JOIN users t ON t.user_id = l.target_user_id
            ORDER BY l.log_id DESC LIMIT ?
        """;
        List<AuditEntry> entries = new ArrayList<>();
        try (Connection connection = DatabaseConnection.getConnection();
             PreparedStatement ps = connection.prepareStatement(sql)) {
            ps.setInt(1, Math.max(1, limit));
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    entries.add(new AuditEntry(rs.getLong("log_id"), rs.getString("admin_id"),
                            rs.getString("admin_name"), rs.getString("action"), rs.getString("target_user_id"),
                            rs.getString("target_name"), rs.getString("details"),
                            TimeUtil.parse(rs.getString("created_at"))));
                }
            }
            return entries;
        } catch (SQLException e) {
            throw new IllegalStateException("Could not load the audit log.", e);
        }
    }
}
