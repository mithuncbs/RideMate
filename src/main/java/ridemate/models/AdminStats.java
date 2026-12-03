package ridemate.models;

/** Real counts for the admin overview; every value comes from a database query. */
public record AdminStats(int passengers, int activePassengers, int drivers, int activeDrivers,
                         int verifiedUsers, int driversAvailable,
                         int ridesRequested, int ridesAccepted, int ridesCompleted,
                         int ridesRejected, int ridesCancelled,
                         double completedFareTotal, int totalRatings) {

    public int totalRides() {
        return ridesRequested + ridesAccepted + ridesCompleted + ridesRejected + ridesCancelled;
    }
}
