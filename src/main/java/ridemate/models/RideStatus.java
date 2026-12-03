package ridemate.models;

/** Ride lifecycle: REQUESTED → ACCEPTED → COMPLETED, with REJECTED / CANCELLED as other endings. */
public enum RideStatus {
    REQUESTED, ACCEPTED, REJECTED, CANCELLED, COMPLETED;

    public boolean canTransitionTo(RideStatus next) {
        return switch (this) {
            case REQUESTED -> next == ACCEPTED || next == REJECTED || next == CANCELLED;
            case ACCEPTED -> next == COMPLETED || next == CANCELLED;
            case REJECTED, CANCELLED, COMPLETED -> false;
        };
    }

    public static RideStatus of(String value) {
        return RideStatus.valueOf(value);
    }
}
