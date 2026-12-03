package ridemate.services;

import ridemate.database.DatabaseConnection;
import ridemate.database.Transactions;
import ridemate.models.Rating;
import ridemate.models.RatingSummary;
import ridemate.models.User;
import ridemate.utils.TimeUtil;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Ride-based driver ratings. Every number shown anywhere in the app is computed from rows in the
 * {@code ratings} table.
 */
public final class RatingService {

    public static final int MAX_REVIEW_LENGTH = 500;

    private static final RatingService INSTANCE = new RatingService();

    private RatingService() {
    }

    public static RatingService getInstance() {
        return INSTANCE;
    }

    /**
     * Stores a rating for a completed ride.
     *
     * <p>Checks (all inside one transaction, plus the UNIQUE(ride_id) and CHECK(stars) constraints in the
     * schema): the caller is an active passenger, owns the ride, the ride is COMPLETED, the ride has an
     * assigned driver who is not the caller, the stars are 1–5 and the ride was not already rated.</p>
     */
    public Rating submitRating(User passenger, String rideId, int stars, String review) {

        if (passenger == null || rideId == null) {
            throw new IllegalArgumentException("Choose a ride to rate.");
        }
        if (stars < 1 || stars > 5) {
            throw new IllegalArgumentException("Choose a rating between 1 and 5 stars.");
        }
        String cleanReview = review == null ? null : review.trim();
        if (cleanReview != null && cleanReview.length() > MAX_REVIEW_LENGTH) {
            throw new IllegalArgumentException("Reviews can be at most " + MAX_REVIEW_LENGTH + " characters.");
        }
        if (cleanReview != null && cleanReview.isEmpty()) {
            cleanReview = null;
        }
        final String finalReview = cleanReview;
        final String passengerId = passenger.getUserId();

        return Transactions.run("Could not save your rating.", connection -> {

            AccessGuard.requireActiveUser(connection, passengerId, "PASSENGER");

            String driverId;
            try (PreparedStatement ps = connection.prepareStatement(
                    "SELECT passenger_id, driver_id, status FROM rides WHERE ride_id = ?")) {
                ps.setString(1, rideId);
                try (ResultSet rs = ps.executeQuery()) {
                    if (!rs.next()) {
                        throw new IllegalArgumentException("That ride does not exist.");
                    }
                    if (!passengerId.equals(rs.getString("passenger_id"))) {
                        throw new NotAuthorizedException("You can only rate your own rides.");
                    }
                    if (!"COMPLETED".equals(rs.getString("status"))) {
                        throw new IllegalArgumentException("Only completed rides can be rated.");
                    }
                    driverId = rs.getString("driver_id");
                    if (driverId == null) {
                        throw new IllegalArgumentException("This ride has no assigned driver to rate.");
                    }
                    if (driverId.equals(passengerId)) {
                        throw new NotAuthorizedException("You cannot rate yourself.");
                    }
                }
            }

            LocalDateTime now = LocalDateTime.now();
            long id;
            try (PreparedStatement ps = connection.prepareStatement("""
                    INSERT INTO ratings (ride_id, passenger_id, driver_id, stars, review, created_at)
                    VALUES (?, ?, ?, ?, ?, ?)""")) {
                ps.setString(1, rideId);
                ps.setString(2, passengerId);
                ps.setString(3, driverId);
                ps.setInt(4, stars);
                ps.setString(5, finalReview);
                ps.setString(6, now.toString());
                try {
                    ps.executeUpdate();
                } catch (SQLException e) {
                    if (isUniqueViolation(e)) {
                        throw new IllegalArgumentException("You have already rated this ride.");
                    }
                    throw e;
                }
            }
            // SQLite JDBC does not implement getGeneratedKeys(); read the id on the same connection instead.
            try (PreparedStatement ps = connection.prepareStatement("SELECT last_insert_rowid()");
                 ResultSet keys = ps.executeQuery()) {
                id = keys.next() ? keys.getLong(1) : 0;
            }
            return new Rating(id, rideId, passengerId, passenger.getName(), driverId, stars, finalReview, now);
        });
    }

    /** Average and count over the driver's real rating rows. */
    public RatingSummary getSummary(String driverId) {
        String sql = "SELECT COUNT(*) AS cnt, AVG(stars) AS avg FROM ratings WHERE driver_id = ?";
        try (Connection connection = DatabaseConnection.getConnection();
             PreparedStatement ps = connection.prepareStatement(sql)) {
            ps.setString(1, driverId);
            try (ResultSet rs = ps.executeQuery()) {
                if (rs.next() && rs.getInt("cnt") > 0) {
                    return new RatingSummary(rs.getDouble("avg"), rs.getInt("cnt"));
                }
                return RatingSummary.NONE;
            }
        } catch (SQLException e) {
            throw new IllegalStateException("Could not load the rating.", e);
        }
    }

    public List<Rating> getReviewsForDriver(String driverId, int limit) {
        String sql = """
            SELECT rt.*, p.name AS passenger_name
            FROM ratings rt JOIN users p ON p.user_id = rt.passenger_id
            WHERE rt.driver_id = ?
            ORDER BY rt.created_at DESC, rt.rating_id DESC
            LIMIT ?
        """;
        List<Rating> list = new ArrayList<>();
        try (Connection connection = DatabaseConnection.getConnection();
             PreparedStatement ps = connection.prepareStatement(sql)) {
            ps.setString(1, driverId);
            ps.setInt(2, Math.max(1, limit));
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    list.add(new Rating(rs.getLong("rating_id"), rs.getString("ride_id"),
                            rs.getString("passenger_id"), rs.getString("passenger_name"),
                            rs.getString("driver_id"), rs.getInt("stars"), rs.getString("review"),
                            TimeUtil.parse(rs.getString("created_at"))));
                }
            }
            return list;
        } catch (SQLException e) {
            throw new IllegalStateException("Could not load reviews.", e);
        }
    }

    public static String stars(int count) {
        return "★".repeat(Math.max(0, Math.min(5, count))) + "☆".repeat(5 - Math.max(0, Math.min(5, count)));
    }

    private static boolean isUniqueViolation(SQLException e) {
        String message = e.getMessage() == null ? "" : e.getMessage().toLowerCase(Locale.ROOT);
        return message.contains("unique") || message.contains("constraint");
    }
}
