package ridemate.models;

import java.util.Locale;

public class Driver extends User {

    private String vehicleType;
    private String vehicleRegistration;
    private boolean available;

    /** Average of real ratings, or null if the driver has not been rated. */
    private Double averageRating;
    private int ratingCount;

    public Driver(String userId, String name, String email, String phone,
                  String vehicleType, String vehicleRegistration) {
        super(userId, name, email, phone);
        this.vehicleType = vehicleType;
        this.vehicleRegistration = vehicleRegistration;
        this.available = false;
    }

    public String getVehicleType() { return vehicleType; }
    public String getVehicleRegistration() { return vehicleRegistration; }
    public boolean isAvailable() { return available; }
    public Double getAverageRating() { return averageRating; }
    public int getRatingCount() { return ratingCount; }

    public void setVehicleType(String vehicleType) { this.vehicleType = vehicleType; }
    public void setVehicleRegistration(String vehicleRegistration) { this.vehicleRegistration = vehicleRegistration; }
    public void setAvailable(boolean available) { this.available = available; }

    public void setRatingSummary(Double averageRating, int ratingCount) {
        this.averageRating = ratingCount > 0 ? averageRating : null;
        this.ratingCount = ratingCount;
    }

    /** "Not rated yet" when there are no ratings, otherwise e.g. "4.5 ★ (12 ratings)". */
    public String getRatingText() {
        if (averageRating == null || ratingCount == 0) {
            return "Not rated yet";
        }
        return String.format(Locale.ROOT, "%.1f ★ (%d %s)", averageRating, ratingCount,
                ratingCount == 1 ? "rating" : "ratings");
    }

    @Override
    public String getRole() {
        return "Driver";
    }
}
