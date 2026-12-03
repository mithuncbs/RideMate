package ridemate.services;

import ridemate.database.DatabaseConnection;
import ridemate.models.User;
import ridemate.utils.Validation;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.LocalDateTime;
import java.util.Locale;

/** Registration and credential checking. */
public class AuthService {

    private static final AuthService instance = new AuthService();

    private AuthService() {
    }

    public static AuthService getInstance() {
        return instance;
    }

    // =========================
    // REGISTRATION
    // =========================

    public void registerPassenger(String userId, String name, String email, String phone, String password) {

        String cleanName = Validation.requireName(name);
        String cleanEmail = Validation.requireEmail(email);
        String cleanPhone = Validation.requirePhone(phone);
        Validation.requirePassword(password);

        String sql = """
            INSERT INTO users
            (user_id, name, email, phone, password_hash, role, is_active, is_verified, created_at)
            VALUES (?, ?, ?, ?, ?, 'PASSENGER', 1, 0, ?)
        """;

        insertUser(sql, "Passenger registration failed.", ps -> {
            ps.setString(1, userId);
            ps.setString(2, cleanName);
            ps.setString(3, cleanEmail);
            ps.setString(4, cleanPhone);
            ps.setString(5, PasswordHasher.hash(password));
            ps.setString(6, LocalDateTime.now().toString());
        });
    }

    public void registerDriver(String userId, String name, String email, String phone, String password,
                               String vehicleType, String vehicleRegistration) {

        String cleanName = Validation.requireName(name);
        String cleanEmail = Validation.requireEmail(email);
        String cleanPhone = Validation.requirePhone(phone);
        Validation.requirePassword(password);
        String cleanType = Validation.requireVehicleType(vehicleType);
        String cleanRegistration = Validation.requireVehicleRegistration(vehicleRegistration);

        String sql = """
            INSERT INTO users
            (user_id, name, email, phone, password_hash, role, vehicle_type, vehicle_registration,
             is_available, is_active, is_verified, created_at)
            VALUES (?, ?, ?, ?, ?, 'DRIVER', ?, ?, 0, 1, 0, ?)
        """;

        insertUser(sql, "Driver registration failed.", ps -> {
            ps.setString(1, userId);
            ps.setString(2, cleanName);
            ps.setString(3, cleanEmail);
            ps.setString(4, cleanPhone);
            ps.setString(5, PasswordHasher.hash(password));
            ps.setString(6, cleanType);
            ps.setString(7, cleanRegistration);
            ps.setString(8, LocalDateTime.now().toString());
        });
    }

    @FunctionalInterface
    private interface Binder {
        void bind(PreparedStatement ps) throws SQLException;
    }

    private void insertUser(String sql, String failureMessage, Binder binder) {
        try (Connection connection = DatabaseConnection.getConnection();
             PreparedStatement ps = connection.prepareStatement(sql)) {
            binder.bind(ps);
            ps.executeUpdate();
        } catch (SQLException e) {
            if (e.getMessage() != null && e.getMessage().toLowerCase(Locale.ROOT).contains("unique")) {
                throw new IllegalArgumentException("An account with this email already exists.");
            }
            throw new IllegalStateException(failureMessage, e);
        }
    }

    // =========================
    // LOGIN
    // =========================

    /**
     * Checks credentials.
     *
     * <p>Administrators are ordinary rows with role ADMIN and a hashed password, so their credentials
     * are accepted whichever role toggle is selected on the login screen. Passengers and drivers must
     * choose their own role.</p>
     *
     * @return the user, or {@code null} if the email/password/role combination is wrong.
     *         The returned user may still be unverified; callers must check {@link User#isVerified()}.
     * @throws NotAuthorizedException if the password is correct but the account is deactivated
     */
    public User login(String email, String password, String selectedRole) {

        if (email == null || password == null || selectedRole == null) {
            return null;
        }

        String sql = "SELECT user_id, password_hash, role, is_active FROM users WHERE LOWER(email) = LOWER(?)";

        try (Connection connection = DatabaseConnection.getConnection();
             PreparedStatement ps = connection.prepareStatement(sql)) {

            ps.setString(1, email.trim());

            String userId;
            try (ResultSet rs = ps.executeQuery()) {
                if (!rs.next()) {
                    // Still burn the same time as a real check so the response does not reveal whether the email exists.
                    PasswordHasher.verify(password, "AAAA:AAAA");
                    return null;
                }

                String role = rs.getString("role");
                boolean roleMatches = "ADMIN".equals(role) || role.equalsIgnoreCase(selectedRole);

                if (!PasswordHasher.verify(password, rs.getString("password_hash")) || !roleMatches) {
                    return null;
                }
                if (rs.getInt("is_active") != 1) {
                    throw new NotAuthorizedException(
                            "This account has been deactivated. Please contact an administrator.");
                }
                userId = rs.getString("user_id");
            }

            return UserService.findById(connection, userId);

        } catch (SQLException e) {
            throw new IllegalStateException("Login failed because of a database error.", e);
        }
    }
}
