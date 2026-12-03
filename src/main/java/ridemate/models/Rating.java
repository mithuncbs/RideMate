package ridemate.models;

import java.time.LocalDateTime;

public record Rating(long ratingId, String rideId, String passengerId, String passengerName,
                     String driverId, int stars, String review, LocalDateTime createdAt) {
}
