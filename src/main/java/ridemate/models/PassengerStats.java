package ridemate.models;

/** Real counts for the passenger dashboard. */
public record PassengerStats(int totalRides, int completedRides, int activeRides, double totalSpent) {
}
