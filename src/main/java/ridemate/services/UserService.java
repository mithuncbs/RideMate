package ridemate.services;

import ridemate.database.DatabaseConnection;
import ridemate.database.Transactions;
import ridemate.models.Driver;
import ridemate.models.User;
import ridemate.utils.Validation;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;

/** Loading and updating a user's own account details. */
public final class UserService {

    private static final UserService INSTANCE = new UserService();

    private UserService() {
    }

    public static UserService getInstance() {
        return INSTANCE;
    }

    public User findById(String userId) {
        if (userId == null) {
            return null;
        }
        try (Connection connection = DatabaseConnection.getConnection()) {
            return findById(connection, userId);
        } catch (SQLException e) {
            throw new IllegalStateException("Could not load the account.", e);
        }
    }

    static User findById(Connection connection, String userId) throws SQLException {
        try (PreparedStatement ps = connection.prepareStatement(UserMapper.SELECT_USER + " WHERE u.user_id = ?")) {
            ps.setString(1, userId);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next() ? UserMapper.map(rs) : null;
            }
        }
    }

    /**
     * Updates the signed-in user's own name and phone (and, for drivers, vehicle details).
     *
     * <p>Only the caller's own row can be changed: the id comes from {@code actor}, the role is
     * re-read from the database and can never be changed here, and the email is read-only
     * because it is the login identifier that the OTP verification is bound to.</p>
     *
     * @return the freshly loaded user, which the caller should put back in the session
     */
    public User updateOwnProfile(User actor, String name, String phone,
                                 String vehicleType, String vehicleRegistration) {
        if (actor == null) {
            throw new NotAuthorizedException("You must be signed in.");
        }
        String cleanName = Validation.requireName(name);
        String cleanPhone = Validation.requirePhone(phone);
        String userId = actor.getUserId();

        Transactions.run("Could not save your profile.", connection -> {
            String role;
            String currentVehicleType;
            try (PreparedStatement ps = connection.prepareStatement(
                    "SELECT role, is_active, vehicle_type FROM users WHERE user_id = ?")) {
                ps.setString(1, userId);
                try (ResultSet rs = ps.executeQuery()) {
                    if (!rs.next()) {
                        throw new NotAuthorizedException("Account not found.");
                    }
                    if (rs.getInt("is_active") != 1) {
                        throw new NotAuthorizedException("This account has been deactivated.");
                    }
                    role = rs.getString("role");
                    currentVehicleType = rs.getString("vehicle_type");
                }
            }

            if ("DRIVER".equals(role)) {
                String type = Validation.requireVehicleType(vehicleType);
                String registration = Validation.requireVehicleRegistration(vehicleRegistration);
                if (!type.equalsIgnoreCase(currentVehicleType) && hasActiveRide(connection, userId)) {
                    throw new IllegalArgumentException(
                            "You cannot change your vehicle type while you have an active ride.");
                }
                try (PreparedStatement ps = connection.prepareStatement("""
                        UPDATE users SET name = ?, phone = ?, vehicle_type = ?, vehicle_registration = ?
                        WHERE user_id = ? AND role = 'DRIVER'""")) {
                    ps.setString(1, cleanName);
                    ps.setString(2, cleanPhone);
                    ps.setString(3, type);
                    ps.setString(4, registration);
                    ps.setString(5, userId);
                    requireOneRow(ps.executeUpdate());
                }
            } else if ("PASSENGER".equals(role)) {
                try (PreparedStatement ps = connection.prepareStatement(
                        "UPDATE users SET name = ?, phone = ? WHERE user_id = ? AND role = 'PASSENGER'")) {
                    ps.setString(1, cleanName);
                    ps.setString(2, cleanPhone);
                    ps.setString(3, userId);
                    requireOneRow(ps.executeUpdate());
                }
            } else {
                throw new NotAuthorizedException("This account type cannot edit a profile here.");
            }
            return null;
        });

        return findById(userId);
    }

    public void setChatTheme(String userId, String theme) {
        String value = "DARK".equalsIgnoreCase(theme) ? "DARK" : "LIGHT";
        String sql = "UPDATE users SET chat_theme = ? WHERE user_id = ?";
        try (Connection connection = DatabaseConnection.getConnection();
             PreparedStatement ps = connection.prepareStatement(sql)) {
            ps.setString(1, value);
            ps.setString(2, userId);
            ps.executeUpdate();
        } catch (SQLException e) {
            throw new IllegalStateException("Could not save your theme preference.", e);
        }
    }

    // ------------------------------------------------------------------

    static boolean hasActiveRide(Connection connection, String userId) throws SQLException {
        String sql = "SELECT 1 FROM rides WHERE status = 'ACCEPTED' AND (driver_id = ? OR passenger_id = ?) LIMIT 1";
        try (PreparedStatement ps = connection.prepareStatement(sql)) {
            ps.setString(1, userId);
            ps.setString(2, userId);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next();
            }
        }
    }

    private static void requireOneRow(int rows) {
        if (rows != 1) {
            throw new IllegalStateException("Could not save your profile.");
        }
    }

    /** Convenience for controllers. */
    public Driver findDriver(String userId) {
        User user = findById(userId);
        return user instanceof Driver driver ? driver : null;
    }
}
