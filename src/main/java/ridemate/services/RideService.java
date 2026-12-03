package ridemate.services;

import ridemate.database.DatabaseConnection;
import ridemate.database.Transactions;
import ridemate.models.Driver;
import ridemate.models.Location;
import ridemate.models.Passenger;
import ridemate.models.PassengerStats;
import ridemate.models.Ride;
import ridemate.models.RideStatus;
import ridemate.models.User;
import ridemate.utils.TimeUtil;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * Ride lifecycle: request, direct booking, accept, reject, cancel and complete.
 *
 * <p>Each state change runs in one locked transaction that re-reads the ride, checks the transition
 * with {@link RideStatus}, checks who is allowed to do it, and only then writes. Driver availability
 * is changed in the same transaction as the ride, so the two can never disagree.</p>
 */
public class RideService {

    private static final RideService instance = new RideService();

    private static final String RIDE_SELECT = """
        SELECT r.ride_id, r.passenger_id, r.driver_id, r.vehicle_type, r.estimated_fare,
               r.status, r.request_time,
               p.location_name AS pickup_name, d.location_name AS destination_name,
               rt.stars AS rated_stars
        FROM rides r
        JOIN locations p ON r.pickup_location_id = p.location_id
        JOIN locations d ON r.destination_location_id = d.location_id
        LEFT JOIN ratings rt ON rt.ride_id = r.ride_id
    """;

    private final ChatService chat = ChatService.getInstance();

    private RideService() {
    }

    public static RideService getInstance() {
        return instance;
    }

    // ==========================================
    // CREATE RIDE REQUESTS
    // ==========================================

    /** Broadcast request: any online driver can see and accept it. */
    public Ride createRide(Passenger passenger, String pickupName, String destinationName, String vehicleType) {
        return insertRide(passenger, null, pickupName, destinationName, vehicleType);
    }

    /** Direct booking: the request is addressed to one specific, currently available driver. */
    public Ride createRideForDriver(Passenger passenger, Driver driver, String pickupName,
                                    String destinationName, String vehicleType) {
        if (driver == null) {
            throw new IllegalArgumentException("Choose an available driver.");
        }
        return insertRide(passenger, driver.getUserId(), pickupName, destinationName, vehicleType);
    }

    private Ride insertRide(Passenger passenger, String driverId, String pickupName,
                            String destinationName, String vehicleType) {

        if (passenger == null || pickupName == null || destinationName == null || vehicleType == null) {
            throw new IllegalArgumentException("Invalid ride details.");
        }

        LocationService locations = LocationService.getInstance();
        Location pickup = locations.findByName(pickupName);
        Location destination = locations.findByName(destinationName);
        if (pickup == null || destination == null || !pickup.isActive() || !destination.isActive()) {
            throw new IllegalArgumentException("Pickup or destination is unavailable.");
        }
        if (pickup.getLocationId().equals(destination.getLocationId())) {
            throw new IllegalArgumentException("Pickup and destination cannot be the same.");
        }

        // The fare is always recalculated here from the current fare rules; a value from the UI is never trusted.
        double fare = FareService.getInstance().calculateFare(pickup, destination, vehicleType);
        if (!Double.isFinite(fare) || fare <= 0) {
            throw new IllegalArgumentException("Could not calculate a valid fare.");
        }

        String rideId = "RIDE-" + UUID.randomUUID().toString().substring(0, 8);

        Transactions.run("Could not create the ride request.", connection -> {
            AccessGuard.requireActiveUser(connection, passenger.getUserId(), "PASSENGER");

            if (driverId != null) {
                requireBookableDriver(connection, driverId, vehicleType);
                try (PreparedStatement ps = connection.prepareStatement("""
                        SELECT 1 FROM rides WHERE passenger_id = ? AND driver_id = ? AND status = 'REQUESTED'""")) {
                    ps.setString(1, passenger.getUserId());
                    ps.setString(2, driverId);
                    try (ResultSet rs = ps.executeQuery()) {
                        if (rs.next()) {
                            throw new IllegalArgumentException(
                                    "You already have a pending request with this driver.");
                        }
                    }
                }
            }

            try (PreparedStatement ps = connection.prepareStatement("""
                    INSERT INTO rides
                    (ride_id, passenger_id, driver_id, pickup_location_id, destination_location_id,
                     vehicle_type, estimated_fare, status, request_time)
                    VALUES (?, ?, ?, ?, ?, ?, ?, 'REQUESTED', ?)""")) {
                ps.setString(1, rideId);
                ps.setString(2, passenger.getUserId());
                ps.setString(3, driverId);
                ps.setString(4, pickup.getLocationId());
                ps.setString(5, destination.getLocationId());
                ps.setString(6, vehicleType);
                ps.setDouble(7, fare);
                ps.setString(8, LocalDateTime.now().toString());
                ps.executeUpdate();
            }
            return null;
        });

        return findRideById(rideId);
    }

    private void requireBookableDriver(Connection connection, String driverId, String vehicleType) throws SQLException {
        String message = "That driver is no longer available. Refresh the driver list and try again.";
        try (PreparedStatement ps = connection.prepareStatement("""
                SELECT is_available, is_active, vehicle_type FROM users WHERE user_id = ? AND role = 'DRIVER'""")) {
            ps.setString(1, driverId);
            try (ResultSet rs = ps.executeQuery()) {
                if (!rs.next() || rs.getInt("is_available") != 1 || rs.getInt("is_active") != 1) {
                    throw new IllegalArgumentException(message);
                }
                String driverType = rs.getString("vehicle_type");
                if (driverType == null || !driverType.equalsIgnoreCase(vehicleType)) {
                    throw new IllegalArgumentException("Choose a driver with the selected vehicle type.");
                }
            }
        }
    }

    // ==========================================
    // LOOKUPS
    // ==========================================

    /** Drivers who are online, not on a ride, and active. Ratings come from the ratings table. */
    public List<Driver> getAvailableDrivers() {
        List<Driver> drivers = new ArrayList<>();
        String sql = UserMapper.SELECT_USER
                + " WHERE u.role = 'DRIVER' AND u.is_available = 1 AND u.is_active = 1 ORDER BY u.name";
        try (Connection connection = DatabaseConnection.getConnection();
             PreparedStatement ps = connection.prepareStatement(sql);
             ResultSet rs = ps.executeQuery()) {
            while (rs.next()) {
                drivers.add((Driver) UserMapper.map(rs));
            }
            return drivers;
        } catch (SQLException e) {
            throw new IllegalStateException("Could not load available drivers.", e);
        }
    }

    /**
     * Requests this driver can act on: every broadcast request the driver has not declined (whatever
     * vehicle type the passenger chose, as in the original application) and requests addressed directly
     * to this driver. Requests from deactivated passengers are hidden.
     */
    public List<Ride> getPendingRidesForDriver(Driver driver) {
        String sql = RIDE_SELECT + """
            JOIN users pu ON pu.user_id = r.passenger_id
            WHERE r.status = 'REQUESTED' AND pu.is_active = 1
              AND (r.driver_id IS NULL OR r.driver_id = ?)
              AND NOT EXISTS (SELECT 1 FROM ride_declines x WHERE x.ride_id = r.ride_id AND x.driver_id = ?)
            ORDER BY r.request_time
        """;
        return queryRides(sql, "Could not load your ride requests.", driver.getUserId(), driver.getUserId());
    }

    public List<Ride> getRidesForPassenger(Passenger passenger) {
        return queryRides(RIDE_SELECT + " WHERE r.passenger_id = ? ORDER BY r.request_time DESC",
                "Could not load passenger ride history.", passenger.getUserId());
    }

    /** Rides this driver has handled (accepted, completed, rejected direct bookings, cancelled). */
    public List<Ride> getRidesForDriver(Driver driver) {
        return queryRides(RIDE_SELECT
                        + " WHERE r.driver_id = ? AND r.status <> 'REQUESTED' ORDER BY r.request_time DESC",
                "Could not load driver ride history.", driver.getUserId());
    }

    public Ride getActiveRide(Driver driver) {
        List<Ride> rides = queryRides(RIDE_SELECT
                        + " WHERE r.driver_id = ? AND r.status = 'ACCEPTED' ORDER BY r.request_time DESC LIMIT 1",
                "Could not retrieve active ride.", driver.getUserId());
        return rides.isEmpty() ? null : rides.get(0);
    }

    private Ride findRideById(String rideId) {
        List<Ride> rides = queryRides(RIDE_SELECT + " WHERE r.ride_id = ?", "Could not retrieve ride.", rideId);
        return rides.isEmpty() ? null : rides.get(0);
    }

    private List<Ride> queryRides(String sql, String failureMessage, String... params) {
        List<Ride> rides = new ArrayList<>();
        try (Connection connection = DatabaseConnection.getConnection();
             PreparedStatement ps = connection.prepareStatement(sql)) {
            for (int i = 0; i < params.length; i++) {
                ps.setString(i + 1, params[i]);
            }
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    rides.add(mapRide(connection, rs));
                }
            }
            return rides;
        } catch (SQLException e) {
            throw new IllegalStateException(failureMessage, e);
        }
    }

    private Ride mapRide(Connection connection, ResultSet rs) throws SQLException {
        Passenger passenger = (Passenger) UserService.findById(connection, rs.getString("passenger_id"));
        String driverId = rs.getString("driver_id");
        Driver driver = driverId == null ? null : (Driver) UserService.findById(connection, driverId);

        Ride ride = new Ride(
                rs.getString("ride_id"), passenger,
                rs.getString("pickup_name"), rs.getString("destination_name"),
                rs.getString("vehicle_type"), rs.getDouble("estimated_fare"),
                rs.getString("status"), TimeUtil.parse(rs.getString("request_time")));
        if (driver != null) {
            ride.setDriver(driver);
        }
        int stars = rs.getInt("rated_stars");
        ride.setRatedStars(rs.wasNull() ? null : stars);
        return ride;
    }

    // ==========================================
    // STATE CHANGES
    // ==========================================

    private record RideRow(String passengerId, String driverId, RideStatus status, String vehicleType) {
    }

    private RideRow readRide(Connection connection, String rideId) throws SQLException {
        try (PreparedStatement ps = connection.prepareStatement(
                "SELECT passenger_id, driver_id, status, vehicle_type FROM rides WHERE ride_id = ?")) {
            ps.setString(1, rideId);
            try (ResultSet rs = ps.executeQuery()) {
                if (!rs.next()) {
                    throw new IllegalArgumentException("That ride no longer exists.");
                }
                return new RideRow(rs.getString("passenger_id"), rs.getString("driver_id"),
                        RideStatus.of(rs.getString("status")), rs.getString("vehicle_type"));
            }
        }
    }

    /**
     * Driver accepts a request.
     *
     * @return false if the request is no longer available (already taken, cancelled, or addressed to
     *         someone else); the database is unchanged in that case
     * @throws IllegalArgumentException if the driver breaks a rule (offline or already on a ride)
     */
    public boolean acceptRide(Ride ride, Driver driver) {
        if (ride == null || driver == null) {
            return false;
        }
        String driverId = driver.getUserId();

        boolean accepted = Transactions.run("Could not accept the ride.", connection -> {
            AccessGuard.requireActiveUser(connection, driverId, "DRIVER");
            RideRow row = readRide(connection, ride.getRideId());

            if (!row.status().canTransitionTo(RideStatus.ACCEPTED)) {
                return false;
            }
            if (row.driverId() != null && !row.driverId().equals(driverId)) {
                return false;
            }
            if (!AccessGuard.isActiveInTransaction(connection, row.passengerId())) {
                return false;
            }

            if (UserService.hasActiveRide(connection, driverId)) {
                throw new IllegalArgumentException("You already have an active ride. Complete it first.");
            }

            // Becoming busy: only succeeds if the driver is online right now.
            try (PreparedStatement ps = connection.prepareStatement(
                    "UPDATE users SET is_available = 0 WHERE user_id = ? AND role = 'DRIVER' AND is_available = 1")) {
                ps.setString(1, driverId);
                if (ps.executeUpdate() == 0) {
                    throw new IllegalArgumentException("You must be online to accept a ride.");
                }
            }

            try (PreparedStatement ps = connection.prepareStatement("""
                    UPDATE rides SET driver_id = ?, status = 'ACCEPTED'
                    WHERE ride_id = ? AND status = 'REQUESTED' AND (driver_id IS NULL OR driver_id = ?)""")) {
                ps.setString(1, driverId);
                ps.setString(2, ride.getRideId());
                ps.setString(3, driverId);
                if (ps.executeUpdate() != 1) {
                    throw new IllegalStateException("The ride changed while it was being accepted.");
                }
            }

            // A busy driver cannot take other bookings: decline any other pending direct requests to them.
            try (PreparedStatement ps = connection.prepareStatement("""
                    UPDATE rides SET status = 'REJECTED'
                    WHERE driver_id = ? AND status = 'REQUESTED' AND ride_id <> ?""")) {
                ps.setString(1, driverId);
                ps.setString(2, ride.getRideId());
                ps.executeUpdate();
            }

            chat.ensureConversation(connection, ride.getRideId());
            return true;
        });

        if (accepted) {
            driver.setAvailable(false);
            ride.setDriver(driver);
            ride.setStatus("ACCEPTED");
        }
        return accepted;
    }

    /**
     * Driver declines a request.
     * <ul>
     *   <li>A request addressed to this driver becomes REJECTED.</li>
     *   <li>A broadcast request is only hidden for this driver; other drivers can still accept it.</li>
     *   <li>A request addressed to a different driver cannot be touched.</li>
     * </ul>
     */
    public boolean rejectRide(Ride ride, Driver driver) {
        if (ride == null || driver == null) {
            return false;
        }
        String driverId = driver.getUserId();

        Boolean rejectedForEveryone = Transactions.run("Could not reject the ride.", connection -> {
            AccessGuard.requireActiveUser(connection, driverId, "DRIVER");
            RideRow row = readRide(connection, ride.getRideId());

            if (row.status() != RideStatus.REQUESTED) {
                return null;
            }
            if (row.driverId() == null) {
                try (PreparedStatement ps = connection.prepareStatement("""
                        INSERT OR IGNORE INTO ride_declines (ride_id, driver_id, declined_at) VALUES (?, ?, ?)""")) {
                    ps.setString(1, ride.getRideId());
                    ps.setString(2, driverId);
                    ps.setString(3, LocalDateTime.now().toString());
                    ps.executeUpdate();
                }
                return Boolean.FALSE;
            }
            if (!row.driverId().equals(driverId)) {
                throw new NotAuthorizedException("This request is not addressed to you.");
            }
            try (PreparedStatement ps = connection.prepareStatement("""
                    UPDATE rides SET status = 'REJECTED'
                    WHERE ride_id = ? AND driver_id = ? AND status = 'REQUESTED'""")) {
                ps.setString(1, ride.getRideId());
                ps.setString(2, driverId);
                if (ps.executeUpdate() != 1) {
                    return null;
                }
            }
            return Boolean.TRUE;
        });

        if (rejectedForEveryone == null) {
            return false;
        }
        if (rejectedForEveryone) {
            ride.setStatus("REJECTED");
        }
        return true;
    }

    /** Passenger cancels their own REQUESTED or ACCEPTED ride; an assigned driver becomes available again. */
    public boolean cancelRide(Ride ride, User passenger) {
        if (ride == null || passenger == null) {
            return false;
        }
        String passengerId = passenger.getUserId();

        boolean cancelled = Transactions.run("Could not cancel the ride.", connection -> {
            AccessGuard.requireActiveUser(connection, passengerId, "PASSENGER");
            RideRow row = readRide(connection, ride.getRideId());

            if (!row.passengerId().equals(passengerId)) {
                throw new NotAuthorizedException("You can only cancel your own rides.");
            }
            if (!row.status().canTransitionTo(RideStatus.CANCELLED)) {
                return false;
            }

            try (PreparedStatement ps = connection.prepareStatement("""
                    UPDATE rides SET status = 'CANCELLED'
                    WHERE ride_id = ? AND passenger_id = ? AND status IN ('REQUESTED', 'ACCEPTED')""")) {
                ps.setString(1, ride.getRideId());
                ps.setString(2, passengerId);
                if (ps.executeUpdate() != 1) {
                    throw new IllegalStateException("The ride changed while it was being cancelled.");
                }
            }

            if (row.status() == RideStatus.ACCEPTED && row.driverId() != null) {
                setAvailability(connection, row.driverId(), true);
            }
            return true;
        });

        if (cancelled) {
            ride.setStatus("CANCELLED");
        }
        return cancelled;
    }

    /** Only the driver assigned to an ACCEPTED ride can complete it. */
    public boolean completeRide(Ride ride, Driver driver) {
        if (ride == null || driver == null) {
            return false;
        }
        String driverId = driver.getUserId();

        boolean completed = Transactions.run("Could not complete the ride.", connection -> {
            AccessGuard.requireActiveUser(connection, driverId, "DRIVER");
            RideRow row = readRide(connection, ride.getRideId());

            if (row.driverId() == null || !row.driverId().equals(driverId)) {
                throw new NotAuthorizedException("Only the assigned driver can complete this ride.");
            }
            if (!row.status().canTransitionTo(RideStatus.COMPLETED)) {
                return false;
            }

            try (PreparedStatement ps = connection.prepareStatement("""
                    UPDATE rides SET status = 'COMPLETED'
                    WHERE ride_id = ? AND driver_id = ? AND status = 'ACCEPTED'""")) {
                ps.setString(1, ride.getRideId());
                ps.setString(2, driverId);
                if (ps.executeUpdate() != 1) {
                    throw new IllegalStateException("The ride changed while it was being completed.");
                }
            }
            setAvailability(connection, driverId, true);
            return true;
        });

        if (completed) {
            driver.setAvailable(true);
            ride.setStatus("COMPLETED");
        }
        return completed;
    }

    // ==========================================
    // DRIVER AVAILABILITY
    // ==========================================

    public boolean getDriverAvailability(Driver driver) {
        String sql = "SELECT is_available FROM users WHERE user_id = ? AND role = 'DRIVER'";
        try (Connection connection = DatabaseConnection.getConnection();
             PreparedStatement ps = connection.prepareStatement(sql)) {
            ps.setString(1, driver.getUserId());
            try (ResultSet rs = ps.executeQuery()) {
                if (rs.next()) {
                    boolean available = rs.getInt("is_available") == 1;
                    driver.setAvailable(available);
                    return available;
                }
            }
            throw new IllegalArgumentException("Driver account was not found in the database.");
        } catch (SQLException e) {
            throw new IllegalStateException("Could not retrieve driver availability.", e);
        }
    }

    /**
     * Goes online or offline. Not allowed during an active ride. Going offline also declines requests
     * that were addressed directly to this driver, so passengers are never left waiting on someone
     * who cannot see their request.
     */
    public boolean setDriverAvailability(Driver driver, boolean available) {
        String driverId = driver.getUserId();

        Transactions.run("Could not update driver availability.", connection -> {
            AccessGuard.requireActiveUser(connection, driverId, "DRIVER");
            if (UserService.hasActiveRide(connection, driverId)) {
                throw new IllegalArgumentException("Complete your current ride before changing availability.");
            }
            setAvailability(connection, driverId, available);
            if (!available) {
                try (PreparedStatement ps = connection.prepareStatement("""
                        UPDATE rides SET status = 'REJECTED' WHERE driver_id = ? AND status = 'REQUESTED'""")) {
                    ps.setString(1, driverId);
                    ps.executeUpdate();
                }
            }
            return null;
        });

        driver.setAvailable(available);
        return true;
    }

    private void setAvailability(Connection connection, String driverId, boolean available) throws SQLException {
        // A deactivated driver never becomes available again through this path.
        String sql = "UPDATE users SET is_available = ? WHERE user_id = ? AND role = 'DRIVER' AND is_active = 1";
        try (PreparedStatement ps = connection.prepareStatement(sql)) {
            ps.setInt(1, available ? 1 : 0);
            ps.setString(2, driverId);
            ps.executeUpdate();
        }
    }

    // ==========================================
    // STATISTICS (all computed from rides)
    // ==========================================

    public int getCompletedRideCount(Driver driver) {
        return scalarInt("SELECT COUNT(*) FROM rides WHERE driver_id = ? AND status = 'COMPLETED'",
                driver.getUserId());
    }

    public double getTotalEarnings(Driver driver) {
        String sql = "SELECT COALESCE(SUM(estimated_fare), 0) FROM rides WHERE driver_id = ? AND status = 'COMPLETED'";
        try (Connection connection = DatabaseConnection.getConnection();
             PreparedStatement ps = connection.prepareStatement(sql)) {
            ps.setString(1, driver.getUserId());
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next() ? rs.getDouble(1) : 0;
            }
        } catch (SQLException e) {
            throw new IllegalStateException("Could not calculate driver earnings.", e);
        }
    }

    public PassengerStats getPassengerStats(Passenger passenger) {
        String sql = """
            SELECT COUNT(*) AS total,
                   COALESCE(SUM(CASE WHEN status = 'COMPLETED' THEN 1 ELSE 0 END), 0) AS completed,
                   COALESCE(SUM(CASE WHEN status IN ('REQUESTED','ACCEPTED') THEN 1 ELSE 0 END), 0) AS active,
                   COALESCE(SUM(CASE WHEN status = 'COMPLETED' THEN estimated_fare ELSE 0 END), 0) AS spent
            FROM rides WHERE passenger_id = ?
        """;
        try (Connection connection = DatabaseConnection.getConnection();
             PreparedStatement ps = connection.prepareStatement(sql)) {
            ps.setString(1, passenger.getUserId());
            try (ResultSet rs = ps.executeQuery()) {
                rs.next();
                return new PassengerStats(rs.getInt("total"), rs.getInt("completed"),
                        rs.getInt("active"), rs.getDouble("spent"));
            }
        } catch (SQLException e) {
            throw new IllegalStateException("Could not load your ride statistics.", e);
        }
    }

    private int scalarInt(String sql, String param) {
        try (Connection connection = DatabaseConnection.getConnection();
             PreparedStatement ps = connection.prepareStatement(sql)) {
            ps.setString(1, param);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next() ? rs.getInt(1) : 0;
            }
        } catch (SQLException e) {
            throw new IllegalStateException("Could not read ride statistics.", e);
        }
    }
}
