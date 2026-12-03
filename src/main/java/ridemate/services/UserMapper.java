package ridemate.services;

import ridemate.models.Admin;
import ridemate.models.Driver;
import ridemate.models.Passenger;
import ridemate.models.User;

import java.sql.ResultSet;
import java.sql.SQLException;

/** Turns a {@code users} row into the right User subclass. Never reads the password hash. */
final class UserMapper {

    /** Base query; the two sub-selects compute the driver's real rating from the ratings table. */
    static final String SELECT_USER = """
        SELECT u.user_id, u.name, u.email, u.phone, u.role, u.vehicle_type, u.vehicle_registration,
               u.is_available, u.is_active, u.is_verified, u.created_at, u.chat_theme,
               (SELECT AVG(rt.stars) FROM ratings rt WHERE rt.driver_id = u.user_id) AS avg_rating,
               (SELECT COUNT(*) FROM ratings rt WHERE rt.driver_id = u.user_id) AS rating_count
        FROM users u
    """;

    private UserMapper() {
    }

    static User map(ResultSet rs) throws SQLException {
        String role = rs.getString("role");
        String id = rs.getString("user_id");
        String name = rs.getString("name");
        String email = rs.getString("email");
        String phone = rs.getString("phone");

        User user;
        switch (role) {
            case "DRIVER" -> {
                Driver driver = new Driver(id, name, email, phone,
                        rs.getString("vehicle_type"), rs.getString("vehicle_registration"));
                driver.setAvailable(rs.getInt("is_available") == 1);
                int count = rs.getInt("rating_count");
                driver.setRatingSummary(count > 0 ? rs.getDouble("avg_rating") : null, count);
                user = driver;
            }
            case "ADMIN" -> user = new Admin(id, name, email, phone);
            default -> user = new Passenger(id, name, email, phone);
        }
        user.setActive(rs.getInt("is_active") == 1);
        user.setVerified(rs.getInt("is_verified") == 1);
        user.setCreatedAt(rs.getString("created_at"));
        user.setChatTheme(rs.getString("chat_theme"));
        return user;
    }
}
