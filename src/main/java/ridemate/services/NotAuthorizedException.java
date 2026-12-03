package ridemate.services;

/** Thrown when the acting user is not allowed to perform an operation (wrong role, owner, or inactive). */
public class NotAuthorizedException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    public NotAuthorizedException(String message) {
        super(message);
    }
}
