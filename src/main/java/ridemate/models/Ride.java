package ridemate.models;

import java.time.LocalDateTime;
import java.util.Locale;

public class Ride {

    private final String rideId;
    private final Passenger passenger;
    private Driver driver;

    private final String pickupLocation;
    private final String destination;
    private final String vehicleType;

    private final double estimatedFare;
    private String status;
    private LocalDateTime requestTime;

    /** Stars the passenger gave for this ride, or null if not rated. */
    private Integer ratedStars;

    public Ride(String rideId, Passenger passenger, String pickupLocation,
                String destination, String vehicleType, double estimatedFare) {
        this.rideId = rideId;
        this.passenger = passenger;
        this.pickupLocation = pickupLocation;
        this.destination = destination;
        this.vehicleType = vehicleType;
        this.estimatedFare = estimatedFare;
    }

    public Ride(String rideId, Passenger passenger, String pickupLocation,
                String destination, String vehicleType, double estimatedFare,
                String status, LocalDateTime requestTime) {
        this(rideId, passenger, pickupLocation, destination, vehicleType, estimatedFare);
        this.status = status;
        this.requestTime = requestTime;
    }

    public String getRideId() { return rideId; }
    public Passenger getPassenger() { return passenger; }
    public Driver getDriver() { return driver; }
    public String getPickupLocation() { return pickupLocation; }
    public String getDestination() { return destination; }
    public String getVehicleType() { return vehicleType; }
    public double getEstimatedFare() { return estimatedFare; }
    public String getStatus() { return status; }
    public LocalDateTime getRequestTime() { return requestTime; }
    public Integer getRatedStars() { return ratedStars; }

    public void setDriver(Driver driver) { this.driver = driver; }
    public void setStatus(String status) { this.status = status; }
    public void setRatedStars(Integer ratedStars) { this.ratedStars = ratedStars; }

    public boolean isRated() { return ratedStars != null; }

    /** True for a booking that a passenger addressed to one specific driver and that is still pending. */
    public boolean isDirectRequest() {
        return driver != null && "REQUESTED".equals(status);
    }

    /** Changes whenever anything shown for this ride changes; used to skip needless list refreshes. */
    public String signature() {
        return rideId + '|' + status + '|' + (driver == null ? "-" : driver.getUserId()) + '|' + ratedStars;
    }

    @Override
    public String toString() {
        String driverName = driver == null ? "Not assigned" : driver.getName();
        return "Ride " + rideId.substring(Math.min(5, rideId.length()))
                + " | " + pickupLocation + " → " + destination
                + " | Passenger: " + passenger.getName()
                + " | Vehicle: " + vehicleType
                + " | Fare: ৳" + String.format(Locale.ROOT, "%.2f", estimatedFare)
                + " | Status: " + status
                + " | Driver: " + driverName;
    }
}
