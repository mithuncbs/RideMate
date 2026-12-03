package ridemate.utils;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.Locale;

/** Parsing and formatting of the timestamps stored in SQLite. */
public final class TimeUtil {

    private static final DateTimeFormatter SQLITE_DEFAULT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");
    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("HH:mm", Locale.ENGLISH);
    private static final DateTimeFormatter DATE_TIME = DateTimeFormatter.ofPattern("dd MMM yyyy, HH:mm", Locale.ENGLISH);
    private static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("dd MMM yyyy", Locale.ENGLISH);
    private static final DateTimeFormatter SHORT_DAY = DateTimeFormatter.ofPattern("dd MMM", Locale.ENGLISH);

    private TimeUtil() {
    }

    /** Reads both ISO values written by the application and SQLite's CURRENT_TIMESTAMP format. */
    public static LocalDateTime parse(String value) {
        if (value == null || value.isBlank()) {
            return null;
        }
        String text = value.trim();
        try {
            return text.indexOf('T') >= 0 ? LocalDateTime.parse(text) : LocalDateTime.parse(text, SQLITE_DEFAULT);
        } catch (RuntimeException e) {
            return null;
        }
    }

    public static String time(LocalDateTime value) {
        return value == null ? "" : value.format(TIME);
    }

    public static String dateTime(LocalDateTime value) {
        return value == null ? "" : value.format(DATE_TIME);
    }

    public static String day(LocalDateTime value) {
        return value == null ? "" : value.format(DAY);
    }

    /** "14:05" for today, "Yesterday", otherwise "27 Nov". Used in conversation lists. */
    public static String relative(LocalDateTime value) {
        if (value == null) {
            return "";
        }
        LocalDate today = LocalDate.now();
        LocalDate date = value.toLocalDate();
        if (date.equals(today)) {
            return value.format(TIME);
        }
        if (date.equals(today.minusDays(1))) {
            return "Yesterday";
        }
        return value.format(SHORT_DAY);
    }

    public static String dayHeading(LocalDate date) {
        LocalDate today = LocalDate.now();
        if (date.equals(today)) {
            return "Today";
        }
        if (date.equals(today.minusDays(1))) {
            return "Yesterday";
        }
        return date.format(DAY);
    }
}
