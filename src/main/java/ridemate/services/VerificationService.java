package ridemate.services;

import ridemate.database.DatabaseConnection;
import ridemate.database.Transactions;
import ridemate.utils.TimeUtil;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Duration;
import java.time.LocalDateTime;
import java.time.temporal.ChronoUnit;
import java.util.Base64;
import java.util.HexFormat;
import java.util.Locale;
import java.util.regex.Pattern;

/**
 * Six-digit one-time-password verification of an account's email address.
 *
 * <p><b>DEMO ONLY.</b> No email or SMS provider is configured, so nothing is ever sent. The code is
 * handed back to the caller of {@link #issueCode(String)} so the demo screen can display it. Only a
 * salted hash of the code is stored in the database and the code is never logged.</p>
 *
 * <p>Rules enforced here (not in the UI): codes expire after 5 minutes, at most 5 wrong attempts are
 * allowed, a new code replaces (invalidates) the previous one, resending is rate-limited to once per
 * 30 seconds, and an already verified account cannot be verified again.</p>
 */
public final class VerificationService {

    public static final int CODE_LENGTH = 6;
    public static final int MAX_ATTEMPTS = 5;
    public static final Duration CODE_LIFETIME = Duration.ofMinutes(5);
    public static final Duration RESEND_COOLDOWN = Duration.ofSeconds(30);

    private static final Pattern SIX_DIGITS = Pattern.compile("^\\d{6}$");
    private static final VerificationService INSTANCE = new VerificationService();
    private final SecureRandom random = new SecureRandom();

    private VerificationService() {
    }

    public static VerificationService getInstance() {
        return INSTANCE;
    }

    /**
     * Demo mode is on unless the environment variable RIDEMATE_DEMO_OTP is set to "false".
     * With demo mode off the code is not shown anywhere, so verification is only possible once a real
     * delivery provider is added.
     */
    public static boolean isDemoModeEnabled() {
        return !"false".equalsIgnoreCase(System.getenv("RIDEMATE_DEMO_OTP"));
    }

    /** What the demo screen needs to show after a code is generated. */
    public record IssuedCode(String code, LocalDateTime expiresAt) {
    }

    /** Live status used by the countdown timers on the verification screen. */
    public record Status(boolean hasActiveCode, long secondsUntilExpiry,
                         long secondsUntilResend, int attemptsRemaining) {
    }

    public static class VerificationException extends RuntimeException {

        private static final long serialVersionUID = 1L;

        public enum Reason {
            INVALID_FORMAT, ACCOUNT_NOT_FOUND, ACCOUNT_INACTIVE, ALREADY_VERIFIED,
            COOLDOWN, NO_CODE, EXPIRED, INCORRECT, TOO_MANY_ATTEMPTS
        }

        private final Reason reason;
        private final long seconds;
        private final int attemptsLeft;

        VerificationException(Reason reason, String message, long seconds, int attemptsLeft) {
            super(message);
            this.reason = reason;
            this.seconds = seconds;
            this.attemptsLeft = attemptsLeft;
        }

        public Reason getReason() { return reason; }
        public long getSeconds() { return seconds; }
        public int getAttemptsLeft() { return attemptsLeft; }
    }

    // ------------------------------------------------------------------
    // Issue
    // ------------------------------------------------------------------

    /**
     * Generates a new code for an unverified account, replacing any previous code.
     *
     * @throws VerificationException COOLDOWN if a code was issued less than 30 seconds ago,
     *         ALREADY_VERIFIED, ACCOUNT_INACTIVE or ACCOUNT_NOT_FOUND otherwise
     */
    public IssuedCode issueCode(String email) {
        String normalized = normalize(email);

        return Transactions.run("Could not create a verification code.", connection -> {
            requireUnverifiedAccount(connection, normalized);

            LocalDateTime now = LocalDateTime.now();

            try (PreparedStatement ps = connection.prepareStatement(
                    "SELECT created_at FROM verification_codes WHERE email = ?")) {
                ps.setString(1, normalized);
                try (ResultSet rs = ps.executeQuery()) {
                    if (rs.next()) {
                        LocalDateTime created = TimeUtil.parse(rs.getString("created_at"));
                        if (created != null && now.isBefore(created.plus(RESEND_COOLDOWN))) {
                            long wait = secondsBetweenCeil(now, created.plus(RESEND_COOLDOWN));
                            throw new VerificationException(VerificationException.Reason.COOLDOWN,
                                    "Please wait " + wait + " seconds before requesting a new code.", wait, 0);
                        }
                    }
                }
            }

            String code = String.format(Locale.ROOT, "%06d", random.nextInt(1_000_000));
            byte[] saltBytes = new byte[8];
            random.nextBytes(saltBytes);
            String salt = Base64.getEncoder().encodeToString(saltBytes);
            LocalDateTime expires = now.plus(CODE_LIFETIME);

            // REPLACE on the primary key (email) invalidates any earlier code and resets the attempt counter.
            try (PreparedStatement ps = connection.prepareStatement("""
                    INSERT OR REPLACE INTO verification_codes
                    (email, code_hash, salt, expires_at, attempts, created_at)
                    VALUES (?, ?, ?, ?, 0, ?)""")) {
                ps.setString(1, normalized);
                ps.setString(2, hash(salt, code));
                ps.setString(3, salt);
                ps.setString(4, expires.toString());
                ps.setString(5, now.toString());
                ps.executeUpdate();
            }
            return new IssuedCode(code, expires);
        });
    }

    // ------------------------------------------------------------------
    // Verify
    // ------------------------------------------------------------------

    private record Outcome(VerificationException.Reason failure, int attemptsLeft, String message) {
        static Outcome success() { return new Outcome(null, 0, null); }
    }

    /**
     * Checks a code. On success the account becomes verified and the code is consumed.
     *
     * @throws VerificationException with the exact reason for every failure
     */
    public void verify(String email, String code) {
        if (code == null || !SIX_DIGITS.matcher(code.trim()).matches()) {
            throw new VerificationException(VerificationException.Reason.INVALID_FORMAT,
                    "Enter all 6 digits of the code.", 0, 0);
        }
        String normalized = normalize(email);
        String submitted = code.trim();

        // Wrong guesses must be COMMITTED (attempt counter), so the outcome is returned, not thrown, from the transaction.
        Outcome outcome = Transactions.run("Could not verify the code.", connection -> {
            try {
                requireUnverifiedAccount(connection, normalized);
            } catch (VerificationException e) {
                return new Outcome(e.getReason(), 0, e.getMessage());
            }

            String hash = null;
            String salt = null;
            LocalDateTime expires = null;
            int attempts = 0;
            try (PreparedStatement ps = connection.prepareStatement(
                    "SELECT code_hash, salt, expires_at, attempts FROM verification_codes WHERE email = ?")) {
                ps.setString(1, normalized);
                try (ResultSet rs = ps.executeQuery()) {
                    if (rs.next()) {
                        hash = rs.getString("code_hash");
                        salt = rs.getString("salt");
                        expires = TimeUtil.parse(rs.getString("expires_at"));
                        attempts = rs.getInt("attempts");
                    }
                }
            }

            if (hash == null) {
                return new Outcome(VerificationException.Reason.NO_CODE, 0,
                        "No active code. Request a new verification code.");
            }
            if (expires == null || !LocalDateTime.now().isBefore(expires)) {
                deleteCode(connection, normalized);
                return new Outcome(VerificationException.Reason.EXPIRED, 0,
                        "This code has expired. Request a new one.");
            }
            if (attempts >= MAX_ATTEMPTS) {
                return new Outcome(VerificationException.Reason.TOO_MANY_ATTEMPTS, 0,
                        "Too many incorrect attempts. Request a new code.");
            }

            if (MessageDigest.isEqual(hash.getBytes(StandardCharsets.UTF_8),
                    hash(salt, submitted).getBytes(StandardCharsets.UTF_8))) {
                try (PreparedStatement ps = connection.prepareStatement(
                        "UPDATE users SET is_verified = 1 WHERE LOWER(email) = ?")) {
                    ps.setString(1, normalized);
                    ps.executeUpdate();
                }
                deleteCode(connection, normalized);
                return Outcome.success();
            }

            int used = attempts + 1;
            try (PreparedStatement ps = connection.prepareStatement(
                    "UPDATE verification_codes SET attempts = ? WHERE email = ?")) {
                ps.setInt(1, used);
                ps.setString(2, normalized);
                ps.executeUpdate();
            }
            int left = MAX_ATTEMPTS - used;
            if (left <= 0) {
                return new Outcome(VerificationException.Reason.TOO_MANY_ATTEMPTS, 0,
                        "Too many incorrect attempts. Request a new code.");
            }
            return new Outcome(VerificationException.Reason.INCORRECT, left,
                    "Incorrect code. " + left + (left == 1 ? " attempt" : " attempts") + " remaining.");
        });

        if (outcome.failure() != null) {
            throw new VerificationException(outcome.failure(), outcome.message(), 0, outcome.attemptsLeft());
        }
    }

    // ------------------------------------------------------------------
    // Status for the UI
    // ------------------------------------------------------------------

    public Status getStatus(String email) {
        String sql = "SELECT expires_at, attempts, created_at FROM verification_codes WHERE email = ?";
        try (Connection connection = DatabaseConnection.getConnection();
             PreparedStatement ps = connection.prepareStatement(sql)) {
            ps.setString(1, normalize(email));
            try (ResultSet rs = ps.executeQuery()) {
                if (!rs.next()) {
                    return new Status(false, 0, 0, 0);
                }
                LocalDateTime now = LocalDateTime.now();
                LocalDateTime expires = TimeUtil.parse(rs.getString("expires_at"));
                LocalDateTime created = TimeUtil.parse(rs.getString("created_at"));
                int attempts = rs.getInt("attempts");

                long untilExpiry = expires == null ? 0 : Math.max(0, secondsBetweenCeil(now, expires));
                long untilResend = created == null ? 0
                        : Math.max(0, secondsBetweenCeil(now, created.plus(RESEND_COOLDOWN)));
                boolean active = untilExpiry > 0 && attempts < MAX_ATTEMPTS;
                return new Status(active, untilExpiry, untilResend, Math.max(0, MAX_ATTEMPTS - attempts));
            }
        } catch (SQLException e) {
            throw new IllegalStateException("Could not read the verification status.", e);
        }
    }

    // ------------------------------------------------------------------

    private void requireUnverifiedAccount(Connection connection, String email) throws SQLException {
        try (PreparedStatement ps = connection.prepareStatement(
                "SELECT is_verified, is_active FROM users WHERE LOWER(email) = ? AND role IN ('PASSENGER','DRIVER')")) {
            ps.setString(1, email);
            try (ResultSet rs = ps.executeQuery()) {
                if (!rs.next()) {
                    throw new VerificationException(VerificationException.Reason.ACCOUNT_NOT_FOUND,
                            "No account was found for this email.", 0, 0);
                }
                if (rs.getInt("is_active") != 1) {
                    throw new VerificationException(VerificationException.Reason.ACCOUNT_INACTIVE,
                            "This account has been deactivated.", 0, 0);
                }
                if (rs.getInt("is_verified") == 1) {
                    throw new VerificationException(VerificationException.Reason.ALREADY_VERIFIED,
                            "This account is already verified.", 0, 0);
                }
            }
        }
    }

    private void deleteCode(Connection connection, String email) throws SQLException {
        try (PreparedStatement ps = connection.prepareStatement("DELETE FROM verification_codes WHERE email = ?")) {
            ps.setString(1, email);
            ps.executeUpdate();
        }
    }

    private static String normalize(String email) {
        return email == null ? "" : email.trim().toLowerCase(Locale.ROOT);
    }

    private static long secondsBetweenCeil(LocalDateTime from, LocalDateTime to) {
        long millis = ChronoUnit.MILLIS.between(from, to);
        return (millis + 999) / 1000;
    }

    private static String hash(String salt, String code) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            return HexFormat.of().formatHex(digest.digest((salt + ":" + code).getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 is not available.", e);
        }
    }
}
