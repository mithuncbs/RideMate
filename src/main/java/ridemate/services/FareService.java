
package ridemate.services;

import ridemate.database.DatabaseConnection;
import ridemate.models.Location;
import ridemate.models.FareRule;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;

import java.util.ArrayList;
import java.util.List;

public class FareService {

    private static final FareService instance =
            new FareService();

    private FareService() {
    }

    public static FareService getInstance() {
        return instance;
    }

    // =========================
    // UPDATE FARE RULE
    // =========================

    public void updateFareRule(
            String adminId,
            String vehicleType,
            double baseFare,
            double perKmRate,
            double minimumFare,
            double multiplier) {

        AccessGuard.requireAdmin(adminId);

        if (vehicleType == null || vehicleType.isBlank()
                || !Double.isFinite(baseFare)
                || !Double.isFinite(perKmRate)
                || !Double.isFinite(minimumFare)
                || !Double.isFinite(multiplier)
                || baseFare < 0
                || perKmRate < 0
                || minimumFare < 0
                || multiplier <= 0) {

            throw new IllegalArgumentException(
                    "Invalid fare rule details."
            );
        }

        String sql = """
            INSERT INTO fare_rules
            (vehicle_type, base_fare, per_km_rate,
             minimum_fare, multiplier)
            VALUES (?, ?, ?, ?, ?)

            ON CONFLICT(vehicle_type)
            DO UPDATE SET
                base_fare = excluded.base_fare,
                per_km_rate = excluded.per_km_rate,
                minimum_fare = excluded.minimum_fare,
                multiplier = excluded.multiplier
        """;

        try (Connection connection = DatabaseConnection.getConnection();
             PreparedStatement ps = connection.prepareStatement(sql)) {

            ps.setString(1, vehicleType.trim());
            ps.setDouble(2, baseFare);
            ps.setDouble(3, perKmRate);
            ps.setDouble(4, minimumFare);
            ps.setDouble(5, multiplier);

            ps.executeUpdate();

        } catch (SQLException e) {
            throw new IllegalStateException(
                    "Could not update fare rule.", e
            );
        }
        AuditLog.record(adminId, "FARE_RULE_UPDATED", null, vehicleType.trim());
    }

    // =========================
    // GET FARE RULE
    // =========================

    public FareRule getFareRule(String vehicleType) {

        if (vehicleType == null || vehicleType.isBlank()) {
            return null;
        }

        String sql = """
            SELECT * FROM fare_rules
            WHERE vehicle_type = ?
        """;

        try (Connection connection = DatabaseConnection.getConnection();
             PreparedStatement ps = connection.prepareStatement(sql)) {

            ps.setString(1, vehicleType.trim());

            try (ResultSet rs = ps.executeQuery()) {

                if (rs.next()) {

                    return new FareRule(
                            rs.getString("vehicle_type"),
                            rs.getDouble("base_fare"),
                            rs.getDouble("per_km_rate"),
                            rs.getDouble("minimum_fare"),
                            rs.getDouble("multiplier")
                    );
                }
            }

            return null;

        } catch (SQLException e) {
            throw new IllegalStateException(
                    "Could not retrieve fare rule.", e
            );
        }
    }

    // =========================
    // CALCULATE DISTANCE
    // =========================

    public double calculateDistance(
            Location pickup,
            Location destination) {

        if (pickup == null || destination == null) {
            throw new IllegalArgumentException(
                    "Invalid location."
            );
        }

        return Math.abs(
                pickup.getDistanceFromBase()
                - destination.getDistanceFromBase()
        );
    }

    // =========================
    // CALCULATE FARE
    // =========================

    public double calculateFare(
            Location pickup,
            Location destination,
            String vehicleType) {

        if (pickup == null || destination == null
                || !pickup.isActive()
                || !destination.isActive()) {

            throw new IllegalArgumentException(
                    "Invalid or inactive location."
            );
        }

        if (pickup.getLocationId().equals(
                destination.getLocationId())) {

            throw new IllegalArgumentException(
                    "Pickup and destination cannot be the same."
            );
        }

        FareRule rule = getFareRule(vehicleType);

        if (rule == null) {
            throw new IllegalArgumentException(
                    "Vehicle type not supported."
            );
        }

        double distance = calculateDistance(
                pickup, destination
        );

        double fare = (
                rule.getBaseFare()
                + distance * rule.getPerKmRate()
        ) * rule.getMultiplier();

        return Math.max(fare, rule.getMinimumFare());
    }

    // =========================
    // GET ALL FARE RULES
    // =========================

    public List<FareRule> getAllFareRules() {

        List<FareRule> rules = new ArrayList<>();

        String sql = """
            SELECT * FROM fare_rules
            ORDER BY vehicle_type
        """;

        try (Connection connection = DatabaseConnection.getConnection();
             PreparedStatement ps = connection.prepareStatement(sql);
             ResultSet rs = ps.executeQuery()) {

            while (rs.next()) {

                rules.add(new FareRule(
                        rs.getString("vehicle_type"),
                        rs.getDouble("base_fare"),
                        rs.getDouble("per_km_rate"),
                        rs.getDouble("minimum_fare"),
                        rs.getDouble("multiplier")
                ));
            }

            return rules;

        } catch (SQLException e) {
            throw new IllegalStateException(
                    "Could not load fare rules.", e
            );
        }
    }
}
