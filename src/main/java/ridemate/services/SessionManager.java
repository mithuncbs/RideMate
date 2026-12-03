package ridemate.services;

import ridemate.models.User;

/** Holds the signed-in user for the running application. */
public class SessionManager {

    private static User currentUser;

    public static void login(User user) {
        currentUser = user;
    }

    public static User getCurrentUser() {
        return currentUser;
    }

    public static boolean isLoggedIn() {
        return currentUser != null;
    }

    public static void logout() {
        currentUser = null;
    }

    /**
     * Reloads the signed-in user from the database so the session never shows stale data after
     * a profile edit or an administrator change.
     *
     * @return the refreshed user, or null if nobody is signed in
     */
    public static User refresh() {
        if (currentUser == null) {
            return null;
        }
        User fresh = UserService.getInstance().findById(currentUser.getUserId());
        currentUser = fresh;
        return fresh;
    }
}
