
package ridemate.services;

import ridemate.database.DatabaseConnection;
import ridemate.models.Location;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

public class LocationService {

    private static final LocationService instance =
            new LocationService();

    private LocationService() {
    }

    public static LocationService getInstance() {
        return instance;
    }

    // =========================
    // ADD LOCATION
    // =========================

    public void addLocation(String adminId, String name, double distance) {

        AccessGuard.requireAdmin(adminId);

        validateLocation(name, distance);
        name = name.trim();

        if (findByName(name) != null) {
            throw new IllegalArgumentException(
                    "Location already exists."
            );
        }

        String sql = """
            INSERT INTO locations
            (location_id, location_name, distance_from_base, is_active)
            VALUES (?, ?, ?, 1)
        """;

        try (Connection connection = DatabaseConnection.getConnection();
             PreparedStatement ps = connection.prepareStatement(sql)) {

            ps.setString(1, UUID.randomUUID().toString());
            ps.setString(2, name);
            ps.setDouble(3, distance);

            ps.executeUpdate();

        } catch (SQLException e) {
            throw new IllegalStateException(
                    "Could not add location.", e
            );
        }
        AuditLog.record(adminId, "LOCATION_ADDED", null, name);
    }

    // =========================
    // UPDATE LOCATION
    // =========================

    public void updateLocation(
            String adminId,
            String locationId,
            String name,
            double distance) {

        AccessGuard.requireAdmin(adminId);
        validateLocation(name, distance);

        Location existing = findById(locationId);

        if (existing == null) {
            throw new IllegalArgumentException(
                    "Location not found."
            );
        }

        name = name.trim();

        Location duplicate = findByName(name);

        if (duplicate != null &&
                !duplicate.getLocationId().equals(locationId)) {

            throw new IllegalArgumentException(
                    "Location already exists."
            );
        }

        String sql = """
            UPDATE locations
            SET location_name = ?,
                distance_from_base = ?
            WHERE location_id = ?
        """;

        try (Connection connection = DatabaseConnection.getConnection();
             PreparedStatement ps = connection.prepareStatement(sql)) {

            ps.setString(1, name);
            ps.setDouble(2, distance);
            ps.setString(3, locationId);

            ps.executeUpdate();

        } catch (SQLException e) {
            throw new IllegalStateException(
                    "Could not update location.", e
            );
        }
        AuditLog.record(adminId, "LOCATION_UPDATED", null, name + " (" + distance + " km)");
    }

    // =========================
    // DEACTIVATE LOCATION
    // =========================

    public void deactivateLocation(String adminId, String locationId) {

        AccessGuard.requireAdmin(adminId);
        updateActiveStatus(locationId, false);
        AuditLog.record(adminId, "LOCATION_DEACTIVATED", null, locationId);
    }

    // =========================
    // ACTIVATE LOCATION
    // =========================

    public void activateLocation(String adminId, String locationId) {

        AccessGuard.requireAdmin(adminId);
        updateActiveStatus(locationId, true);
        AuditLog.record(adminId, "LOCATION_ACTIVATED", null, locationId);
    }

    private void updateActiveStatus(
            String locationId,
            boolean active) {

        String sql = """
            UPDATE locations
            SET is_active = ?
            WHERE location_id = ?
        """;

        try (Connection connection = DatabaseConnection.getConnection();
             PreparedStatement ps = connection.prepareStatement(sql)) {

            ps.setInt(1, active ? 1 : 0);
            ps.setString(2, locationId);

            ps.executeUpdate();

        } catch (SQLException e) {
            throw new IllegalStateException(
                    "Could not change location status.", e
            );
        }
    }

    // =========================
    // FIND LOCATION BY ID
    // =========================

    public Location findById(String locationId) {

        String sql = """
            SELECT * FROM locations
            WHERE location_id = ?
        """;

        try (Connection connection = DatabaseConnection.getConnection();
             PreparedStatement ps = connection.prepareStatement(sql)) {

            ps.setString(1, locationId);

            try (ResultSet rs = ps.executeQuery()) {

                if (rs.next()) {
                    return mapLocation(rs);
                }
            }

            return null;

        } catch (SQLException e) {
            throw new IllegalStateException(
                    "Could not find location.", e
            );
        }
    }

    // =========================
    // FIND LOCATION BY NAME
    // =========================

    public Location findByName(String name) {

        if (name == null || name.isBlank()) {
            return null;
        }

        String sql = """
            SELECT * FROM locations
            WHERE LOWER(TRIM(location_name)) = LOWER(TRIM(?))
        """;

        try (Connection connection = DatabaseConnection.getConnection();
             PreparedStatement ps = connection.prepareStatement(sql)) {

            ps.setString(1, name);

            try (ResultSet rs = ps.executeQuery()) {

                if (rs.next()) {
                    return mapLocation(rs);
                }
            }

            return null;

        } catch (SQLException e) {
            throw new IllegalStateException(
                    "Could not find location.", e
            );
        }
    }

    // =========================
    // GET ALL LOCATIONS
    // =========================

    public List<Location> getAllLocations() {

        List<Location> locations = new ArrayList<>();

        String sql = """
            SELECT * FROM locations
            ORDER BY rowid
        """;

        try (Connection connection = DatabaseConnection.getConnection();
             PreparedStatement ps = connection.prepareStatement(sql);
             ResultSet rs = ps.executeQuery()) {

            while (rs.next()) {
                locations.add(mapLocation(rs));
            }

            return locations;

        } catch (SQLException e) {
            throw new IllegalStateException(
                    "Could not load locations.", e
            );
        }
    }

    // =========================
    // GET ACTIVE LOCATIONS
    // =========================

    public List<Location> getActiveLocations() {

        List<Location> locations = new ArrayList<>();

        String sql = """
            SELECT * FROM locations
            WHERE is_active = 1
            ORDER BY rowid
        """;

        try (Connection connection = DatabaseConnection.getConnection();
             PreparedStatement ps = connection.prepareStatement(sql);
             ResultSet rs = ps.executeQuery()) {

            while (rs.next()) {
                locations.add(mapLocation(rs));
            }

            return locations;

        } catch (SQLException e) {
            throw new IllegalStateException(
                    "Could not load active locations.", e
            );
        }
    }

    // =========================
    // MAP DATABASE ROW TO MODEL
    // =========================

    private Location mapLocation(ResultSet rs)
            throws SQLException {

        Location location = new Location(
                rs.getString("location_id"),
                rs.getString("location_name"),
                rs.getDouble("distance_from_base")
        );

        location.setActive(rs.getInt("is_active") == 1);

        return location;
    }

    // =========================
    // VALIDATION
    // =========================

    private void validateLocation(
            String name,
            double distance) {

        if (name == null || name.isBlank()
                || !Double.isFinite(distance)
                || distance < 0) {

            throw new IllegalArgumentException(
                    "Invalid location details."
            );
        }
    }
}
