package ridemate.models;

import java.util.Locale;

/** Average and count computed from real rating rows. */
public record RatingSummary(double average, int count) {

    public static final RatingSummary NONE = new RatingSummary(0, 0);

    public boolean isRated() {
        return count > 0;
    }

    public String format() {
        if (count == 0) {
            return "Not rated yet";
        }
        return String.format(Locale.ROOT, "%.1f ★ (%d %s)", average, count, count == 1 ? "rating" : "ratings");
    }
}
