package ridemate.utils;

import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;

/** Input validation shared by registration, profile editing and admin editing. */
public final class Validation {

    public static final List<String> VEHICLE_TYPES = List.of("Motorcycle", "Car", "CNG");

    private static final Pattern NAME = Pattern.compile("^[\\p{L}][\\p{L}\\p{M}\\s.'-]{1,59}$");
    private static final Pattern EMAIL = Pattern.compile("^[A-Za-z0-9+_.-]+@[A-Za-z0-9-]+(\\.[A-Za-z0-9-]+)+$");
    private static final Pattern PHONE = Pattern.compile("^\\+?[0-9]{7,15}$");
    private static final Pattern VEHICLE_REGISTRATION = Pattern.compile("^[\\p{L}\\p{N}][\\p{L}\\p{N}\\s-]{1,18}[\\p{L}\\p{N}]$");

    private Validation() {
    }

    public static String requireName(String name) {
        String value = name == null ? "" : name.trim().replaceAll("\\s+", " ");
        if (!NAME.matcher(value).matches()) {
            throw new IllegalArgumentException(
                    "Enter a valid name (2–60 letters; spaces, . ' - are allowed).");
        }
        return value;
    }

    public static String requireEmail(String email) {
        String value = email == null ? "" : email.trim().toLowerCase(Locale.ROOT);
        if (value.length() > 120 || !EMAIL.matcher(value).matches()) {
            throw new IllegalArgumentException("Please enter a valid email address.");
        }
        return value;
    }

    /** Accepts spaces and dashes while typing; stores digits with an optional leading +. */
    public static String requirePhone(String phone) {
        String value = phone == null ? "" : phone.trim().replaceAll("[\\s-]", "");
        if (!PHONE.matcher(value).matches()) {
            throw new IllegalArgumentException("Enter a valid phone number (7–15 digits, optional leading +).");
        }
        return value;
    }

    public static String requireVehicleType(String type) {
        if (type != null) {
            for (String allowed : VEHICLE_TYPES) {
                if (allowed.equalsIgnoreCase(type.trim())) {
                    return allowed;
                }
            }
        }
        throw new IllegalArgumentException("Please select a valid vehicle type.");
    }

    public static String requireVehicleRegistration(String registration) {
        String value = registration == null ? "" : registration.trim().replaceAll("\\s+", " ");
        if (!VEHICLE_REGISTRATION.matcher(value).matches()) {
            throw new IllegalArgumentException(
                    "Enter a valid vehicle registration number (3–20 letters, digits, spaces or dashes).");
        }
        return value.toUpperCase(Locale.ROOT);
    }

    public static String requirePassword(String password) {
        if (password == null || password.length() < 8) {
            throw new IllegalArgumentException("Password must contain at least 8 characters.");
        }
        if (password.length() > 128) {
            throw new IllegalArgumentException("Password is too long.");
        }
        return password;
    }
}
