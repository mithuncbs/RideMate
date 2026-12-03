package ridemate;

import ridemate.database.DatabaseConnection;
import ridemate.database.DatabaseInitializer;
import ridemate.database.Transactions;
import ridemate.models.*;
import ridemate.models.Driver;
import ridemate.services.*;
import ridemate.services.AdminService.StatusFilter;
import ridemate.services.VerificationService.IssuedCode;
import ridemate.services.VerificationService.VerificationException;

import java.sql.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Integration tests for the service layer, run against a real SQLite file.
 *
 * Run (from the project root, after compiling):
 *   java -Dridemate.db=/tmp/ridemate-test.db -cp target/classes:<sqlite-jdbc>:<slf4j-api> ridemate.ServiceIntegrationTests
 * The database file is deleted first, so use a throw-away path. If -Dridemate.legacy.db=<file> is given,
 * that database is copied and used for the migration test.
 */
public class ServiceIntegrationTests {

    static int passed = 0, failed = 0;
    static final List<String> failures = new ArrayList<>();

    static final AuthService auth = AuthService.getInstance();
    static final VerificationService otp = VerificationService.getInstance();
    static final RideService rides = RideService.getInstance();
    static final RatingService ratings = RatingService.getInstance();
    static final ChatService chat = ChatService.getInstance();
    static final AdminService admin = AdminService.getInstance();
    static final UserService users = UserService.getInstance();
    static int counter = 0;

    public static void main(String[] args) throws Exception {
        String dbPath = System.getProperty("ridemate.db");
        if (dbPath == null) throw new IllegalStateException("Pass -Dridemate.db=/tmp/x.db");
        java.nio.file.Files.deleteIfExists(java.nio.file.Path.of(dbPath));

        String legacy = System.getProperty("ridemate.legacy.db");
        if (legacy != null) {
            java.nio.file.Files.copy(java.nio.file.Path.of(legacy), java.nio.file.Path.of(dbPath));
            testMigration();
        }
        DatabaseInitializer.initialize();

        testSchemaAndAdminSeed();
        testRegistrationAndLogin();
        testOtp();
        testProfile();
        testRideLifecycle();
        testDirectBooking();
        testConcurrency();
        testTransactionRollback();
        testRatings();
        testChat();
        testAdmin();

        System.out.println();
        System.out.println("RESULT: " + passed + " passed, " + failed + " failed");
        failures.forEach(f -> System.out.println("  FAILED: " + f));
        System.exit(failed == 0 ? 0 : 1);
    }

    // ---------------------------------------------------------------- helpers

    static void check(String name, boolean ok) {
        if (ok) { passed++; System.out.println("  ok   " + name); }
        else { failed++; failures.add(name); System.out.println("  FAIL " + name); }
    }

    static void throwsA(String name, Class<? extends Throwable> type, Runnable r) {
        try { r.run(); check(name + " (expected " + type.getSimpleName() + ", nothing thrown)", false); }
        catch (Throwable t) {
            boolean ok = type.isInstance(t);
            check(name + (ok ? "" : " (got " + t.getClass().getSimpleName() + ": " + t.getMessage() + ")"), ok);
        }
    }

    static void section(String s) { System.out.println("\n== " + s); }

    static Connection db() throws SQLException { return DatabaseConnection.getConnection(); }

    static void exec(String sql, Object... params) {
        try (Connection c = db(); PreparedStatement ps = c.prepareStatement(sql)) {
            for (int i = 0; i < params.length; i++) ps.setObject(i + 1, params[i]);
            ps.executeUpdate();
        } catch (SQLException e) { throw new RuntimeException(e); }
    }

    static String scalar(String sql, Object... params) {
        try (Connection c = db(); PreparedStatement ps = c.prepareStatement(sql)) {
            for (int i = 0; i < params.length; i++) ps.setObject(i + 1, params[i]);
            try (ResultSet rs = ps.executeQuery()) { return rs.next() ? rs.getString(1) : null; }
        } catch (SQLException e) { throw new RuntimeException(e); }
    }

    static Passenger newPassenger(String tag) {
        String email = tag.toLowerCase() + (++counter) + "@test.com";
        auth.registerPassenger(UUID.randomUUID().toString(), "Pat " + tag.replaceAll("\\d", ""), email, "01700000" + String.format("%03d", counter), "password1");
        verify(email);
        return (Passenger) auth.login(email, "password1", "Passenger");
    }

    static Driver newDriver(String tag, String vehicle) {
        String email = tag.toLowerCase() + (++counter) + "@test.com";
        auth.registerDriver(UUID.randomUUID().toString(), "Dan " + tag.replaceAll("\\d", ""), email, "01800000" + String.format("%03d", counter),
                "password1", vehicle, "DHA-" + (1000 + counter));
        verify(email);
        return (Driver) auth.login(email, "password1", "Driver");
    }

    static void verify(String email) {
        IssuedCode code = otp.issueCode(email);
        otp.verify(email, code.code());
    }

    static Driver online(Driver d) { rides.setDriverAvailability(d, true); return d; }


    // ---------------------------------------------------------------- tests

    static void testMigration() throws Exception {
        section("Migration of an existing (pre-upgrade) database");
        int usersBefore = Integer.parseInt(scalar0("SELECT COUNT(*) FROM users"));
        String ridesBefore = scalar0("SELECT COUNT(*) FROM rides");
        String firstUser = scalar0("SELECT email FROM users ORDER BY email LIMIT 1");
        String hashBefore = scalar0("SELECT password_hash FROM users ORDER BY email LIMIT 1");

        DatabaseInitializer.initialize();

        check("existing users preserved", Integer.parseInt(scalar("SELECT COUNT(*) FROM users WHERE role <> 'ADMIN'")) == usersBefore);
        check("existing rides preserved", scalar("SELECT COUNT(*) FROM rides").equals(ridesBefore));
        check("existing password hash untouched", hashBefore.equals(scalar("SELECT password_hash FROM users WHERE email = ?", firstUser)));
        check("existing users are active", scalar("SELECT COUNT(*) FROM users WHERE role <> 'ADMIN' AND is_active = 0").equals("0"));
        check("existing users are NOT marked verified (no fake verification)", scalar("SELECT COUNT(*) FROM users WHERE role <> 'ADMIN' AND is_verified = 1").equals("0"));
        check("messages.read_at column added", columnExists("messages", "read_at"));
        check("users.is_active/is_verified/chat_theme added", columnExists("users", "is_active") && columnExists("users", "is_verified") && columnExists("users", "chat_theme"));
        check("ratings table exists", tableExists("ratings"));
        check("verification_codes table exists", tableExists("verification_codes"));
        check("admin_audit_log table exists", tableExists("admin_audit_log"));
        check("admin row seeded with hashed password", scalar("SELECT COUNT(*) FROM users WHERE role='ADMIN' AND password_hash LIKE '%:%' AND password_hash <> 'Admin@123'").equals("1"));
        DatabaseInitializer.initialize();
        check("initializer is idempotent (second run changes nothing)", scalar("SELECT COUNT(*) FROM users WHERE role='ADMIN'").equals("1")
                && Integer.parseInt(scalar("SELECT COUNT(*) FROM users WHERE role <> 'ADMIN'")) == usersBefore);
        check("original completed ride is intact and ratable later", "COMPLETED".equals(scalar("SELECT status FROM rides LIMIT 1")));
    }

    static String scalar0(String sql) { return scalar(sql); }

    static boolean columnExists(String table, String col) {
        try (Connection c = db(); Statement s = c.createStatement(); ResultSet rs = s.executeQuery("PRAGMA table_info(" + table + ")")) {
            while (rs.next()) if (col.equals(rs.getString("name"))) return true;
            return false;
        } catch (SQLException e) { throw new RuntimeException(e); }
    }

    static boolean tableExists(String t) { return scalar("SELECT name FROM sqlite_master WHERE type='table' AND name = ?", t) != null; }

    static void testSchemaAndAdminSeed() {
        section("Schema & admin account");
        for (String t : List.of("users", "rides", "messages", "conversations", "ratings", "verification_codes", "ride_declines", "admin_audit_log"))
            check("table " + t, tableExists(t));
        User adminUser = auth.login("admin@ridemate.com", "Admin@123", "Passenger");
        check("admin logs in from DB (role toggle irrelevant)", adminUser instanceof Admin && adminUser.isVerified());
        check("admin logs in with Driver toggle too", auth.login("ADMIN@ridemate.com", "Admin@123", "Driver") instanceof Admin);
        check("admin wrong password rejected", auth.login("admin@ridemate.com", "wrong", "Passenger") == null);
        check("User model exposes no password hash", Arrays.stream(User.class.getMethods()).noneMatch(m -> m.getName().toLowerCase().contains("password")));
    }

    static void testRegistrationAndLogin() {
        section("Registration & login");
        String email = "reg@test.com";
        auth.registerPassenger(UUID.randomUUID().toString(), "Rina Rahman", email, "01711112222", "password1");
        check("password stored hashed", !scalar("SELECT password_hash FROM users WHERE email = ?", email).equals("password1")
                && scalar("SELECT password_hash FROM users WHERE email = ?", email).contains(":"));
        check("new account starts unverified+active", "0".equals(scalar("SELECT is_verified FROM users WHERE email=?", email)) && "1".equals(scalar("SELECT is_active FROM users WHERE email=?", email)));
        throwsA("duplicate email rejected", IllegalArgumentException.class,
                () -> auth.registerPassenger(UUID.randomUUID().toString(), "Other Name", "REG@test.com", "01711112223", "password1"));
        throwsA("bad email rejected", IllegalArgumentException.class, () -> auth.registerPassenger("x1", "Good Name", "nope", "01711112224", "password1"));
        throwsA("short password rejected", IllegalArgumentException.class, () -> auth.registerPassenger("x2", "Good Name", "a@b.com", "01711112224", "short"));
        throwsA("bad phone rejected", IllegalArgumentException.class, () -> auth.registerPassenger("x3", "Good Name", "a2@b.com", "abc", "password1"));
        throwsA("bad name rejected", IllegalArgumentException.class, () -> auth.registerPassenger("x4", "1", "a3@b.com", "01711112224", "password1"));
        throwsA("driver without vehicle rejected", IllegalArgumentException.class, () -> auth.registerDriver("x5", "Good Name", "a4@b.com", "01711112224", "password1", null, "DHA-1234"));
        throwsA("driver with unknown vehicle rejected", IllegalArgumentException.class, () -> auth.registerDriver("x6", "Good Name", "a5@b.com", "01711112224", "password1", "Rocket", "DHA-1234"));

        User u = auth.login(email, "password1", "Passenger");
        check("valid login returns user, still unverified", u instanceof Passenger && !u.isVerified());
        check("wrong password -> null", auth.login(email, "bad", "Passenger") == null);
        check("wrong role -> null", auth.login(email, "password1", "Driver") == null);
        check("unknown email -> null", auth.login("nobody@x.com", "password1", "Passenger") == null);
        check("SQL-injection style email is just a non-match", auth.login("' OR '1'='1", "x", "Passenger") == null);
    }

    static void testOtp() {
        section("OTP verification");
        String email = "otp@test.com";
        auth.registerPassenger(UUID.randomUUID().toString(), "Omar Otp", email, "01722223333", "password1");

        throwsA("verify without any code -> NO_CODE", VerificationException.class, () -> otp.verify(email, "123456"));
        VerificationService.Status none = otp.getStatus(email);
        check("status: no active code before issuing", !none.hasActiveCode());

        IssuedCode c1 = otp.issueCode(email);
        check("code is six digits", c1.code().matches("\\d{6}"));
        check("expiry ~5 minutes ahead", java.time.Duration.between(java.time.LocalDateTime.now(), c1.expiresAt()).toSeconds() >= 295);
        check("plain code is NOT stored in DB", !scalar("SELECT code_hash || salt FROM verification_codes WHERE email = ?", email).contains(c1.code())
                && scalar("SELECT COUNT(*) FROM pragma_table_info('verification_codes') WHERE name='code'").equals("0"));
        VerificationService.Status st = otp.getStatus(email);
        check("status: active, 5 attempts, resend cooldown running", st.hasActiveCode() && st.attemptsRemaining() == 5 && st.secondsUntilResend() > 0);

        VerificationException cool = expect(() -> otp.issueCode(email));
        check("immediate resend blocked by cooldown", cool != null && cool.getReason() == VerificationException.Reason.COOLDOWN && cool.getSeconds() > 0);

        throwsA("5-char code is format error", VerificationException.class, () -> otp.verify(email, "12345"));
        throwsA("non-numeric code is format error", VerificationException.class, () -> otp.verify(email, "12a456"));
        check("format errors do not use attempts", otp.getStatus(email).attemptsRemaining() == 5);

        String wrong = c1.code().equals("000000") ? "111111" : "000000";
        VerificationException w1 = expect(() -> otp.verify(email, wrong));
        check("wrong code -> INCORRECT with 4 attempts left", w1 != null && w1.getReason() == VerificationException.Reason.INCORRECT && w1.getAttemptsLeft() == 4);
        check("account NOT verified after wrong code", "0".equals(scalar("SELECT is_verified FROM users WHERE email=?", email)));
        check("wrong attempt persisted", otp.getStatus(email).attemptsRemaining() == 4);

        // new OTP invalidates previous
        exec("UPDATE verification_codes SET created_at = ? WHERE email = ?", java.time.LocalDateTime.now().minusMinutes(1).toString(), email);
        IssuedCode c2 = otp.issueCode(email);
        check("new code resets attempts", otp.getStatus(email).attemptsRemaining() == 5);
        if (!c1.code().equals(c2.code())) {
            VerificationException old = expect(() -> otp.verify(email, c1.code()));
            check("OLD code no longer works after resend", old != null && old.getReason() == VerificationException.Reason.INCORRECT);
        } else check("(codes collided by chance, old-code check skipped)", true);

        // attempt limit
        exec("UPDATE verification_codes SET created_at = ? WHERE email = ?", java.time.LocalDateTime.now().minusMinutes(1).toString(), email);
        IssuedCode c3 = otp.issueCode(email);
        String bad = c3.code().equals("000000") ? "111111" : "000000";
        VerificationException last = null;
        for (int i = 0; i < 5; i++) last = expect(() -> otp.verify(email, bad));
        check("5th wrong attempt -> TOO_MANY_ATTEMPTS", last != null && last.getReason() == VerificationException.Reason.TOO_MANY_ATTEMPTS);
        VerificationException afterLock = expect(() -> otp.verify(email, c3.code()));
        check("CORRECT code rejected once attempts are exhausted", afterLock != null && afterLock.getReason() == VerificationException.Reason.TOO_MANY_ATTEMPTS
                && "0".equals(scalar("SELECT is_verified FROM users WHERE email=?", email)));

        // expiry
        exec("UPDATE verification_codes SET created_at = ? WHERE email = ?", java.time.LocalDateTime.now().minusMinutes(1).toString(), email);
        IssuedCode c4 = otp.issueCode(email);
        exec("UPDATE verification_codes SET expires_at = ? WHERE email = ?", java.time.LocalDateTime.now().minusSeconds(1).toString(), email);
        VerificationException exp = expect(() -> otp.verify(email, c4.code()));
        check("expired code rejected even if correct", exp != null && exp.getReason() == VerificationException.Reason.EXPIRED
                && "0".equals(scalar("SELECT is_verified FROM users WHERE email=?", email)));

        // success
        IssuedCode c5 = otp.issueCode(email);
        otp.verify(email, c5.code());
        check("correct code verifies the account", "1".equals(scalar("SELECT is_verified FROM users WHERE email=?", email)));
        check("code consumed after success", scalar("SELECT COUNT(*) FROM verification_codes WHERE email = ?", email).equals("0"));
        VerificationException again = expect(() -> otp.verify(email, c5.code()));
        check("cannot verify twice (ALREADY_VERIFIED)", again != null && again.getReason() == VerificationException.Reason.ALREADY_VERIFIED);
        VerificationException reissue = expect(() -> otp.issueCode(email));
        check("cannot issue a code for a verified account", reissue != null && reissue.getReason() == VerificationException.Reason.ALREADY_VERIFIED);
        VerificationException nf = expect(() -> otp.issueCode("ghost@test.com"));
        check("unknown email -> ACCOUNT_NOT_FOUND", nf != null && nf.getReason() == VerificationException.Reason.ACCOUNT_NOT_FOUND);
        check("admin cannot be OTP-verified/issued", expect(() -> otp.issueCode("admin@ridemate.com")) != null);
    }

    static VerificationException expect(Runnable r) {
        try { r.run(); return null; } catch (VerificationException e) { return e; }
    }

    static void testProfile() {
        section("Profile editing");
        Passenger p = newPassenger("Prof");
        User updated = users.updateOwnProfile(p, "New Name", "+8801712345678", null, null);
        check("name + phone persisted", updated.getName().equals("New Name") && updated.getPhone().equals("+8801712345678")
                && "New Name".equals(scalar("SELECT name FROM users WHERE user_id=?", p.getUserId())));
        check("role unchanged", updated instanceof Passenger && "PASSENGER".equals(scalar("SELECT role FROM users WHERE user_id=?", p.getUserId())));
        check("email unchanged (read-only)", updated.getEmail().equals(p.getEmail()));
        check("passenger vehicle fields ignored", scalar("SELECT vehicle_type FROM users WHERE user_id=?", p.getUserId()) == null
                && users.updateOwnProfile(p, "New Name", "01712345678", "Car", "ABC-123").getRoleCode().equals("PASSENGER")
                && scalar("SELECT vehicle_type FROM users WHERE user_id=?", p.getUserId()) == null);
        throwsA("empty name rejected", IllegalArgumentException.class, () -> users.updateOwnProfile(p, " ", "01712345678", null, null));
        throwsA("bad phone rejected", IllegalArgumentException.class, () -> users.updateOwnProfile(p, "Name Ok", "12", null, null));

        Driver d = newDriver("Prof", "Car");
        Driver nd = (Driver) users.updateOwnProfile(d, "Driver Two", "01811112222", "Motorcycle", "dhaka metro 55-1234");
        check("driver vehicle updated + registration normalised", nd.getVehicleType().equals("Motorcycle") && nd.getVehicleRegistration().equals("DHAKA METRO 55-1234"));
        throwsA("invalid vehicle type rejected", IllegalArgumentException.class, () -> users.updateOwnProfile(d, "Driver Two", "01811112222", "Spaceship", "ABC-123"));
        throwsA("invalid registration rejected", IllegalArgumentException.class, () -> users.updateOwnProfile(d, "Driver Two", "01811112222", "Car", "!"));

        // cannot edit another user: the id always comes from the actor, so a forged actor id is the only route
        Passenger victim = newPassenger("Victim");
        users.updateOwnProfile(p, "Attacker Name", "01712345678", null, null);
        check("editing own profile never touches another user", "Pat Victim".equals(scalar("SELECT name FROM users WHERE user_id=?", victim.getUserId())));
        // admin accounts cannot use the profile route
        User adm = auth.login("admin@ridemate.com", "Admin@123", "Passenger");
        throwsA("admin cannot use profile editing route", NotAuthorizedException.class, () -> users.updateOwnProfile(adm, "Hacked Admin", "01712345678", null, null));

        // refreshed session object
        SessionManager.login(p);
        User refreshed = SessionManager.refresh();
        check("SessionManager.refresh reloads from DB", refreshed.getName().equals("Attacker Name"));
        SessionManager.logout();

        // inactive blocked
        Passenger gone = newPassenger("Gone");
        exec("UPDATE users SET is_active = 0 WHERE user_id = ?", gone.getUserId());
        throwsA("inactive account cannot edit profile", NotAuthorizedException.class, () -> users.updateOwnProfile(gone, "Gone Name", "01712345678", null, null));
        throwsA("inactive account cannot sign in", NotAuthorizedException.class, () -> auth.login(gone.getEmail(), "password1", "Passenger"));
        check("inactive + wrong password does NOT reveal deactivation", auth.login(gone.getEmail(), "wrong", "Passenger") == null);
    }

    static void testRideLifecycle() {
        section("Ride lifecycle (broadcast request)");
        Passenger p = newPassenger("Life");
        Driver car = online(newDriver("CarA", "Car"));
        Driver bike = online(newDriver("BikeA", "Motorcycle"));

        Ride r = rides.createRide(p, "Savar", "Mirpur", "Car");
        double expected = FareService.getInstance().calculateFare(LocationService.getInstance().findByName("Savar"), LocationService.getInstance().findByName("Mirpur"), "Car");
        check("ride created as REQUESTED with server-calculated fare", r.getStatus().equals("REQUESTED") && Math.abs(r.getEstimatedFare() - expected) < 0.001);
        throwsA("same pickup/destination rejected", IllegalArgumentException.class, () -> rides.createRide(p, "Savar", "Savar", "Car"));
        throwsA("unknown vehicle rejected", IllegalArgumentException.class, () -> rides.createRide(p, "Savar", "Mirpur", "Hovercraft"));
        throwsA("driver cannot create a ride request", NotAuthorizedException.class, () -> rides.createRide(new Passenger(car.getUserId(), "x", "x@x.com", "1"), "Savar", "Mirpur", "Car"));

        check("car driver sees the car request", rides.getPendingRidesForDriver(car).stream().anyMatch(x -> x.getRideId().equals(r.getRideId())));
        check("a driver sees broadcast requests for ANY vehicle type (original behaviour: motorcycle driver sees a Car request)",
                rides.getPendingRidesForDriver(bike).stream().anyMatch(x -> x.getRideId().equals(r.getRideId())));

        Driver car2 = online(newDriver("CarB", "Car"));
        check("car driver 2 rejecting a broadcast only hides it for them", rides.rejectRide(r, car2)
                && rides.getPendingRidesForDriver(car2).stream().noneMatch(x -> x.getRideId().equals(r.getRideId()))
                && rides.getPendingRidesForDriver(car).stream().anyMatch(x -> x.getRideId().equals(r.getRideId()))
                && "REQUESTED".equals(scalar("SELECT status FROM rides WHERE ride_id=?", r.getRideId())));

        check("driver accepts", rides.acceptRide(r, car) && r.getStatus().equals("ACCEPTED") && r.getDriver().getUserId().equals(car.getUserId()));
        check("driver becomes unavailable", "0".equals(scalar("SELECT is_available FROM users WHERE user_id=?", car.getUserId())));
        check("conversation created exactly once for the ride", scalar("SELECT COUNT(*) FROM conversations WHERE ride_id=?", r.getRideId()).equals("1"));
        check("already-assigned ride cannot be accepted by another driver", !rides.acceptRide(r, car2));
        check("accepted ride cannot be rejected", !rides.rejectRide(r, car));
        throwsA("driver cannot change availability mid-ride", IllegalArgumentException.class, () -> rides.setDriverAvailability(car, false));
        throwsA("only the assigned driver can complete", NotAuthorizedException.class, () -> rides.completeRide(r, car2));
        Passenger other = newPassenger("Other");
        throwsA("another passenger cannot cancel my ride", NotAuthorizedException.class, () -> rides.cancelRide(r, other));
        throwsA("driver cannot cancel via passenger route", NotAuthorizedException.class, () -> rides.cancelRide(r, car));

        check("assigned driver completes", rides.completeRide(r, car) && r.getStatus().equals("COMPLETED"));
        check("driver available again", "1".equals(scalar("SELECT is_available FROM users WHERE user_id=?", car.getUserId())));
        check("completed ride cannot be completed again", !rides.completeRide(r, car));
        check("completed ride cannot be cancelled", !rides.cancelRide(r, p) && "COMPLETED".equals(scalar("SELECT status FROM rides WHERE ride_id=?", r.getRideId())));
        check("completed ride cannot be re-accepted", !rides.acceptRide(r, car));
        check("stats: driver completed count + earnings from DB", rides.getCompletedRideCount(car) == 1 && Math.abs(rides.getTotalEarnings(car) - expected) < 0.001);
        PassengerStats ps = rides.getPassengerStats(p);
        check("passenger stats from DB", ps.totalRides() == 1 && ps.completedRides() == 1 && ps.activeRides() == 0 && Math.abs(ps.totalSpent() - expected) < 0.001);

        // cancel flows
        Ride r2 = rides.createRide(p, "Uttara", "Savar", "Car");
        check("passenger cancels REQUESTED ride", rides.cancelRide(r2, p) && "CANCELLED".equals(scalar("SELECT status FROM rides WHERE ride_id=?", r2.getRideId())));
        check("cancelled ride is gone from driver queue", rides.getPendingRidesForDriver(car).stream().noneMatch(x -> x.getRideId().equals(r2.getRideId())));
        check("cancelled ride cannot be accepted", !rides.acceptRide(r2, car));

        Ride r3 = rides.createRide(p, "Uttara", "Savar", "Car");
        rides.acceptRide(r3, car);
        check("passenger cancels ACCEPTED ride", rides.cancelRide(r3, p));
        check("cancelling an accepted ride frees the driver", "1".equals(scalar("SELECT is_available FROM users WHERE user_id=?", car.getUserId())));
        check("ride history for driver excludes pending requests", rides.getRidesForDriver(car).stream().noneMatch(x -> x.getStatus().equals("REQUESTED")));

        // inactive passenger
        Passenger ghost = newPassenger("Ghost");
        Ride r4 = rides.createRide(ghost, "Savar", "Mirpur", "Car");
        exec("UPDATE users SET is_active=0 WHERE user_id=?", ghost.getUserId());
        check("requests from deactivated passengers are hidden from drivers", rides.getPendingRidesForDriver(car).stream().noneMatch(x -> x.getRideId().equals(r4.getRideId())));
        check("...and cannot be accepted", !rides.acceptRide(r4, car));
        throwsA("deactivated passenger cannot create rides", NotAuthorizedException.class, () -> rides.createRide(ghost, "Savar", "Mirpur", "Car"));

        // offline driver cannot accept
        Passenger p5 = newPassenger("Off");
        Ride r5 = rides.createRide(p5, "Savar", "Mirpur", "Car");
        rides.setDriverAvailability(car, false);
        throwsA("offline driver cannot accept", IllegalArgumentException.class, () -> rides.acceptRide(r5, car));
        rides.setDriverAvailability(car, true);
    }

    static void testDirectBooking() {
        section("Direct driver booking");
        Passenger p1 = newPassenger("D1"), p2 = newPassenger("D2");
        Driver d = newDriver("Dir", "CNG");
        Driver offline = newDriver("Off", "CNG");
        online(d);

        check("available driver list contains online driver only", rides.getAvailableDrivers().stream().anyMatch(x -> x.getUserId().equals(d.getUserId()))
                && rides.getAvailableDrivers().stream().noneMatch(x -> x.getUserId().equals(offline.getUserId())));
        check("driver with no ratings shows 'Not rated yet'", rides.getAvailableDrivers().stream().filter(x -> x.getUserId().equals(d.getUserId())).findFirst().get().getRatingText().equals("Not rated yet"));

        throwsA("cannot book an offline driver", IllegalArgumentException.class, () -> rides.createRideForDriver(p1, offline, "Savar", "Ashulia", "CNG"));
        throwsA("cannot book a driver with a different vehicle type", IllegalArgumentException.class, () -> rides.createRideForDriver(p1, d, "Savar", "Ashulia", "Car"));

        Ride a = rides.createRideForDriver(p1, d, "Savar", "Ashulia", "CNG");
        check("direct request is addressed to the driver and REQUESTED", a.getStatus().equals("REQUESTED") && a.getDriver().getUserId().equals(d.getUserId()) && a.isDirectRequest());
        throwsA("duplicate pending request to same driver blocked", IllegalArgumentException.class, () -> rides.createRideForDriver(p1, d, "Savar", "Ashulia", "CNG"));
        Ride b = rides.createRideForDriver(p2, d, "Mirpur", "Uttara", "CNG");

        Driver other = online(newDriver("Oth", "CNG"));
        check("direct request is invisible to other drivers", rides.getPendingRidesForDriver(other).stream().noneMatch(x -> x.getRideId().equals(a.getRideId())));
        check("...and cannot be accepted by them", !rides.acceptRide(a, other));
        throwsA("...nor rejected by them", NotAuthorizedException.class, () -> rides.rejectRide(a, other));
        check("addressed driver sees both requests", rides.getPendingRidesForDriver(d).stream().filter(x -> x.getRideId().equals(a.getRideId()) || x.getRideId().equals(b.getRideId())).count() == 2);

        check("driver accepts first booking", rides.acceptRide(a, d));
        check("second pending booking to the busy driver is auto-rejected (no double booking)", "REJECTED".equals(scalar("SELECT status FROM rides WHERE ride_id=?", b.getRideId())));
        check("busy driver no longer appears as available", rides.getAvailableDrivers().stream().noneMatch(x -> x.getUserId().equals(d.getUserId())));
        throwsA("busy driver cannot be booked", IllegalArgumentException.class, () -> rides.createRideForDriver(newPassenger("D3"), d, "Savar", "Ashulia", "CNG"));
        check("chat conversation exists after direct acceptance", chat.findConversationForRide(a.getRideId(), p1.getUserId()) != null);
        rides.completeRide(a, d);

        // reject path
        Ride c = rides.createRideForDriver(p1, d, "Savar", "Ashulia", "CNG");
        check("driver rejects direct booking -> REJECTED", rides.rejectRide(c, d) && "REJECTED".equals(scalar("SELECT status FROM rides WHERE ride_id=?", c.getRideId())));
        check("rejected request cannot be accepted", !rides.acceptRide(c, d));

        // offline with a pending direct request
        Ride e = rides.createRideForDriver(p1, d, "Savar", "Ashulia", "CNG");
        rides.setDriverAvailability(d, false);
        check("going offline declines requests addressed to that driver", "REJECTED".equals(scalar("SELECT status FROM rides WHERE ride_id=?", e.getRideId())));
        rides.setDriverAvailability(d, true);

        // normal broadcast still works alongside
        Ride f = rides.createRide(p2, "Savar", "Ashulia", "CNG");
        check("normal broadcast request still works after direct bookings", rides.acceptRide(f, d));
        rides.completeRide(f, d);
    }

    static void testConcurrency() throws Exception {
        section("Concurrent acceptance (race conditions)");
        int rounds = 12, bothWon = 0, noneWon = 0, driverBusyMismatch = 0;
        for (int i = 0; i < rounds; i++) {
            Passenger p = newPassenger("Race");
            Driver x = online(newDriver("RaceX", "Car")), y = online(newDriver("RaceY", "Car"));
            Ride ride = rides.createRide(p, "Savar", "Mirpur", "Car");
            Ride rx = rides.getRidesForPassenger(p).get(0), ry = rides.getRidesForPassenger(p).get(0);
            CountDownLatch go = new CountDownLatch(1);
            ExecutorService pool = Executors.newFixedThreadPool(2);
            Future<Boolean> fx = pool.submit(() -> { go.await(); return rides.acceptRide(rx, x); });
            Future<Boolean> fy = pool.submit(() -> { go.await(); return rides.acceptRide(ry, y); });
            go.countDown();
            boolean wx = fx.get(20, TimeUnit.SECONDS), wy = fy.get(20, TimeUnit.SECONDS);
            pool.shutdown();
            if (wx && wy) bothWon++;
            if (!wx && !wy) noneWon++;
            String assigned = scalar("SELECT driver_id FROM rides WHERE ride_id=?", ride.getRideId());
            String loserId = wx ? y.getUserId() : x.getUserId();
            if ((wx ^ wy) && !"1".equals(scalar("SELECT is_available FROM users WHERE user_id=?", loserId))) driverBusyMismatch++;
            if ((wx ^ wy) && !(wx ? x.getUserId() : y.getUserId()).equals(assigned)) driverBusyMismatch++;
        }
        check("exactly one driver wins every race (" + rounds + " rounds, two threads each)", bothWon == 0 && noneWon == 0);
        check("losing driver stays available; winner is the assigned driver", driverBusyMismatch == 0);

        // one driver, two passengers' direct requests accepted simultaneously
        Driver d = online(newDriver("Dbl", "Car"));
        Passenger p1 = newPassenger("Dbl1"), p2 = newPassenger("Dbl2");
        Ride a = rides.createRideForDriver(p1, d, "Savar", "Mirpur", "Car");
        Ride b = rides.createRideForDriver(p2, d, "Savar", "Uttara", "Car");
        CountDownLatch go = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(2);
        Future<Boolean> fa = pool.submit(() -> { go.await(); return rides.acceptRide(a, d); });
        Future<Boolean> fb = pool.submit(() -> { go.await(); return rides.acceptRide(b, d); });
        go.countDown();
        boolean wa = fa.get(20, TimeUnit.SECONDS), wb = fb.get(20, TimeUnit.SECONDS);
        pool.shutdown();
        check("a driver can never hold two active rides", (wa ^ wb) && scalar("SELECT COUNT(*) FROM rides WHERE driver_id=? AND status='ACCEPTED'", d.getUserId()).equals("1"));
    }

    static void testTransactionRollback() {
        section("Transactions & rollback");
        Driver d = online(newDriver("Rb", "Car"));
        try {
            Transactions.run("failed", c -> {
                try (PreparedStatement ps = c.prepareStatement("UPDATE users SET is_available = 0 WHERE user_id = ?")) { ps.setString(1, d.getUserId()); ps.executeUpdate(); }
                // second step violates a foreign key -> whole unit must roll back
                try (PreparedStatement ps = c.prepareStatement("INSERT INTO ratings (ride_id, passenger_id, driver_id, stars, created_at) VALUES ('NOPE','NOPE','NOPE',3,'x')")) { ps.executeUpdate(); }
                return null;
            });
            check("FK-violating transaction should throw", false);
        } catch (IllegalStateException e) { check("FK-violating step throws a user-safe error", e.getMessage().equals("failed") && e.getCause() instanceof SQLException); }
        check("first step was rolled back", "1".equals(scalar("SELECT is_available FROM users WHERE user_id=?", d.getUserId())));
        try {
            Transactions.run("failed", c -> { try (Statement s = c.createStatement()) { s.executeUpdate("UPDATE users SET is_available = 0 WHERE user_id = '" + d.getUserId() + "'"); } throw new IllegalArgumentException("boom"); });
        } catch (IllegalArgumentException ignored) { }
        check("runtime exception also rolls back", "1".equals(scalar("SELECT is_available FROM users WHERE user_id=?", d.getUserId())));
        try (Connection c = db(); Statement s = c.createStatement(); ResultSet rs = s.executeQuery("PRAGMA foreign_keys")) {
            check("foreign keys pragma is ON for application connections", rs.next() && rs.getInt(1) == 1);
        } catch (SQLException e) { check("pragma query", false); }
        boolean fkBlocked = false;
        try { exec("INSERT INTO rides (ride_id, passenger_id, pickup_location_id, destination_location_id, vehicle_type, estimated_fare) VALUES ('X','missing','LOC-001','LOC-002','Car',10)"); }
        catch (RuntimeException e) { fkBlocked = true; }
        check("foreign key constraint blocks orphan ride", fkBlocked);
        boolean badStatus = false;
        try { exec("UPDATE rides SET status='FLYING' WHERE 1=1"); } catch (RuntimeException e) { badStatus = true; }
        check("CHECK constraint blocks invalid ride status", badStatus);
    }

    static void testRatings() {
        section("Ratings");
        Passenger p = newPassenger("Rate");
        Driver d = online(newDriver("Rated", "Car"));
        Ride r = rides.createRide(p, "Savar", "Mirpur", "Car");

        throwsA("cannot rate a ride that is only REQUESTED", IllegalArgumentException.class, () -> ratings.submitRating(p, r.getRideId(), 5, "x"));
        rides.acceptRide(r, d);
        throwsA("cannot rate an ACCEPTED (not completed) ride", IllegalArgumentException.class, () -> ratings.submitRating(p, r.getRideId(), 5, "x"));
        rides.completeRide(r, d);

        check("no ratings yet -> summary says not rated", !ratings.getSummary(d.getUserId()).isRated() && ratings.getSummary(d.getUserId()).format().equals("Not rated yet"));
        throwsA("0 stars rejected", IllegalArgumentException.class, () -> ratings.submitRating(p, r.getRideId(), 0, null));
        throwsA("6 stars rejected", IllegalArgumentException.class, () -> ratings.submitRating(p, r.getRideId(), 6, null));
        throwsA("over-long review rejected", IllegalArgumentException.class, () -> ratings.submitRating(p, r.getRideId(), 4, "x".repeat(501)));
        Passenger stranger = newPassenger("Stranger");
        throwsA("passenger cannot rate someone else's ride", NotAuthorizedException.class, () -> ratings.submitRating(stranger, r.getRideId(), 5, null));
        throwsA("driver cannot rate (themselves / at all)", NotAuthorizedException.class, () -> ratings.submitRating(d, r.getRideId(), 5, null));
        throwsA("unknown ride rejected", IllegalArgumentException.class, () -> ratings.submitRating(p, "RIDE-nope", 5, null));

        Rating saved = ratings.submitRating(p, r.getRideId(), 4, "  Smooth ride  ");
        check("rating saved with trimmed review", saved.stars() == 4 && "Smooth ride".equals(saved.review()));
        throwsA("second rating for same ride blocked", IllegalArgumentException.class, () -> ratings.submitRating(p, r.getRideId(), 5, null));
        boolean dbBlocks = false;
        try { exec("INSERT INTO ratings (ride_id, passenger_id, driver_id, stars, created_at) VALUES (?,?,?,5,'x')", r.getRideId(), p.getUserId(), d.getUserId()); }
        catch (RuntimeException e) { dbBlocks = true; }
        check("DB UNIQUE(ride_id) also blocks duplicates", dbBlocks);
        boolean starsBlocked = false;
        try { exec("INSERT INTO ratings (ride_id, passenger_id, driver_id, stars, created_at) VALUES ('zz',?,?,9,'x')", p.getUserId(), d.getUserId()); } catch (RuntimeException e) { starsBlocked = true; }
        check("DB CHECK blocks stars outside 1..5", starsBlocked);

        // second ride, different passenger, 5 stars -> average 4.5
        Passenger p2 = newPassenger("Rate2");
        Ride r2 = rides.createRide(p2, "Savar", "Mirpur", "Car");
        rides.acceptRide(r2, d); rides.completeRide(r2, d);
        ratings.submitRating(p2, r2.getRideId(), 5, null);
        RatingSummary s = ratings.getSummary(d.getUserId());
        check("average computed from real rows (4+5)/2 = 4.5, count 2", Math.abs(s.average() - 4.5) < 1e-9 && s.count() == 2);
        Driver reloaded = users.findDriver(d.getUserId());
        check("driver object carries the same real rating", reloaded.getRatingCount() == 2 && reloaded.getRatingText().startsWith("4.5"));
        check("ride list marks rated rides", rides.getRidesForPassenger(p).get(0).isRated() && rides.getRidesForPassenger(p).get(0).getRatedStars() == 4);
        check("reviews list returns real review text", ratings.getReviewsForDriver(d.getUserId(), 10).stream().anyMatch(x -> "Smooth ride".equals(x.review())));
        check("unrated driver still reports 'Not rated yet'", users.findDriver(newDriver("Fresh", "Car").getUserId()).getRatingText().equals("Not rated yet"));
    }

    static void testChat() {
        section("Chat");
        Passenger p = newPassenger("Chat"), outsider = newPassenger("Spy");
        Driver d = online(newDriver("Chatter", "Car"));
        Driver outsiderDriver = newDriver("SpyD", "Car");
        Ride r = rides.createRide(p, "Savar", "Mirpur", "Car");
        check("no conversation before acceptance", chat.findConversationForRide(r.getRideId(), p.getUserId()) == null);
        rides.acceptRide(r, d);
        String conv = chat.findConversationForRide(r.getRideId(), p.getUserId());
        check("conversation exists after acceptance, same for both participants", conv != null && conv.equals(chat.findConversationForRide(r.getRideId(), d.getUserId())));
        check("outsiders cannot resolve the conversation from the ride id", chat.findConversationForRide(r.getRideId(), outsider.getUserId()) == null);

        throwsA("empty message rejected", IllegalArgumentException.class, () -> chat.sendMessage(conv, p.getUserId(), "   "));
        throwsA("over-long message rejected", IllegalArgumentException.class, () -> chat.sendMessage(conv, p.getUserId(), "x".repeat(1001)));
        chat.sendMessage(conv, p.getUserId(), "Hello driver");
        chat.sendMessage(conv, d.getUserId(), "On my way");
        chat.sendMessage(conv, d.getUserId(), "Line1\nLine2");
        List<ChatMessage> msgs = chat.getMessages(conv, p.getUserId());
        check("messages persisted in order", msgs.size() == 3 && msgs.get(0).body().equals("Hello driver") && msgs.get(2).body().equals("Line1\nLine2"));
        check("unread count for passenger = 2 (driver's messages)", chat.getTotalUnread(p.getUserId()) == 2);
        check("unread count for driver = 1", chat.getTotalUnread(d.getUserId()) == 1);
        ConversationSummary sum = chat.listConversations(p.getUserId()).get(0);
        check("conversation summary: other user, preview, unread", sum.otherName().equals(d.getName()) && sum.lastMessage().equals("Line1\nLine2") && sum.unreadCount() == 2);
        check("read marking only affects other person's messages", chat.markRead(conv, p.getUserId()) == 2 && chat.getTotalUnread(p.getUserId()) == 0 && chat.getTotalUnread(d.getUserId()) == 1);
        check("sender sees read receipt on their own messages", chat.getMessages(conv, d.getUserId()).stream().filter(m -> m.senderId().equals(d.getUserId())).allMatch(ChatMessage::isRead));

        throwsA("outsider passenger cannot read messages", NotAuthorizedException.class, () -> chat.getMessages(conv, outsider.getUserId()));
        throwsA("outsider driver cannot read messages", NotAuthorizedException.class, () -> chat.getMessages(conv, outsiderDriver.getUserId()));
        throwsA("outsider cannot send", NotAuthorizedException.class, () -> chat.sendMessage(conv, outsider.getUserId(), "hi"));
        check("outsider cannot mark messages read", chat.markRead(conv, outsider.getUserId()) == 0);
        check("outsider conversation list is empty", chat.listConversations(outsider.getUserId()).isEmpty());
        throwsA("guessed conversation id returns nothing", NotAuthorizedException.class, () -> chat.getMessages("not-a-real-id", p.getUserId()));
        check("outsider canSend = false", !chat.canSend(conv, outsider.getUserId()) && chat.canSend(conv, p.getUserId()));

        rides.completeRide(r, d);
        check("completed ride: history still readable", chat.getMessages(conv, p.getUserId()).size() == 3);
        check("completed ride: conversation is read-only", !chat.canSend(conv, p.getUserId()) && !chat.canSend(conv, d.getUserId()));
        throwsA("completed ride: sending refused by the service", IllegalArgumentException.class, () -> chat.sendMessage(conv, p.getUserId(), "late message"));
        check("still exactly one conversation per ride", scalar("SELECT COUNT(*) FROM conversations WHERE ride_id=?", r.getRideId()).equals("1"));

        exec("UPDATE users SET is_active = 0 WHERE user_id = ?", outsider.getUserId());
        Passenger p3 = newPassenger("Chat3"); Ride r3 = rides.createRide(p3, "Savar", "Mirpur", "Car"); rides.acceptRide(r3, d);
        String conv3 = chat.findConversationForRide(r3.getRideId(), p3.getUserId());
        exec("UPDATE users SET is_active = 0 WHERE user_id = ?", p3.getUserId());
        throwsA("deactivated user cannot send", NotAuthorizedException.class, () -> chat.sendMessage(conv3, p3.getUserId(), "hi"));
        // Migration backfill: an ACCEPTED ride created before chat existed has no conversation until the initializer runs.
        Passenger p4 = newPassenger("Legacy");
        Ride r4 = rides.createRide(p4, "Savar", "Mirpur", "Car");
        exec("UPDATE rides SET status='ACCEPTED', driver_id=? WHERE ride_id=?", d.getUserId(), r4.getRideId());
        check("(setup) legacy-style ACCEPTED ride has no conversation", chat.findConversationForRide(r4.getRideId(), p4.getUserId()) == null);
        try { DatabaseInitializer.initialize(); } catch (SQLException e) { throw new RuntimeException(e); }
        check("migration backfills a conversation for legacy ACCEPTED rides", chat.findConversationForRide(r4.getRideId(), p4.getUserId()) != null);
        check("backfill does not create duplicates on re-run", scalar("SELECT COUNT(*) FROM conversations WHERE ride_id=?", r4.getRideId()).equals("1"));
        exec("UPDATE rides SET status='CANCELLED' WHERE ride_id=?", r4.getRideId());
        exec("UPDATE users SET is_available=1 WHERE user_id=?", d.getUserId());
    }

    static void testAdmin() {
        section("Admin");
        User adm = auth.login("admin@ridemate.com", "Admin@123", "Passenger");
        String aid = adm.getUserId();
        Passenger p = newPassenger("Adm"); Driver d = newDriver("Adm", "CNG");

        throwsA("passenger cannot list users", NotAuthorizedException.class, () -> admin.listUsers(p.getUserId(), null, null, StatusFilter.ALL));
        throwsA("driver cannot list users", NotAuthorizedException.class, () -> admin.listUsers(d.getUserId(), null, null, StatusFilter.ALL));
        throwsA("null actor cannot list users", NotAuthorizedException.class, () -> admin.listUsers(null, null, null, StatusFilter.ALL));
        throwsA("passenger cannot deactivate anyone", NotAuthorizedException.class, () -> admin.setUserActive(p.getUserId(), d.getUserId(), false));
        throwsA("passenger cannot deactivate themselves via admin route", NotAuthorizedException.class, () -> admin.setUserActive(p.getUserId(), p.getUserId(), false));
        throwsA("passenger cannot read stats", NotAuthorizedException.class, () -> admin.getStats(p.getUserId()));
        throwsA("passenger cannot edit users via admin route", NotAuthorizedException.class, () -> admin.updateUserInfo(p.getUserId(), d.getUserId(), "Hacked Name", "01712345678", "CNG", "XYZ-123"));
        throwsA("passenger cannot add locations", NotAuthorizedException.class, () -> LocationService.getInstance().addLocation(p.getUserId(), "Evil Place", 3));
        throwsA("passenger cannot change fares", NotAuthorizedException.class, () -> FareService.getInstance().updateFareRule(p.getUserId(), "Car", 1, 1, 1, 1));
        throwsA("passenger cannot read audit log", NotAuthorizedException.class, () -> admin.getAuditLog(p.getUserId(), 10));
        check("none of the unauthorised attempts changed data", "Pat Adm".equals(scalar("SELECT name FROM users WHERE user_id=?", p.getUserId())) && scalar("SELECT COUNT(*) FROM locations WHERE location_name='Evil Place'").equals("0"));

        List<User> passengers = admin.listUsers(aid, "PASSENGER", null, StatusFilter.ALL);
        List<User> drivers = admin.listUsers(aid, "DRIVER", null, StatusFilter.ALL);
        check("role filter: passengers only", !passengers.isEmpty() && passengers.stream().allMatch(u -> u instanceof Passenger));
        check("role filter: drivers only", !drivers.isEmpty() && drivers.stream().allMatch(u -> u instanceof Driver));
        check("admin account never appears in user lists", admin.listUsers(aid, null, null, StatusFilter.ALL).stream().noneMatch(u -> u instanceof Admin));
        check("search by email", admin.listUsers(aid, null, p.getEmail(), StatusFilter.ALL).stream().anyMatch(u -> u.getUserId().equals(p.getUserId())));
        check("search by name (case-insensitive)", admin.listUsers(aid, null, "pat adm", StatusFilter.ALL).size() == 1);
        check("search by vehicle registration", admin.listUsers(aid, "DRIVER", ((Driver) users.findById(d.getUserId())).getVehicleRegistration().toLowerCase(), StatusFilter.ALL).size() == 1);
        check("LIKE wildcards in search are escaped", admin.listUsers(aid, null, "%", StatusFilter.ALL).isEmpty() && admin.listUsers(aid, null, "_", StatusFilter.ALL).isEmpty());
        check("SQL-injection style search is harmless", admin.listUsers(aid, null, "' OR 1=1 --", StatusFilter.ALL).isEmpty());
        check("driver details include vehicle + verification", ((Driver) admin.getUserDetails(aid, d.getUserId())).getVehicleType().equals("CNG") && admin.getUserDetails(aid, d.getUserId()).isVerified());

        admin.setUserActive(aid, p.getUserId(), false);
        check("deactivate persists", "0".equals(scalar("SELECT is_active FROM users WHERE user_id=?", p.getUserId())));
        check("status filter INACTIVE finds them, ACTIVE does not",
                admin.listUsers(aid, null, "pat adm", StatusFilter.INACTIVE).size() == 1 && admin.listUsers(aid, null, "pat adm", StatusFilter.ACTIVE).isEmpty());
        throwsA("deactivated user cannot sign in", NotAuthorizedException.class, () -> auth.login(p.getEmail(), "password1", "Passenger"));
        throwsA("deactivated user cannot request rides (service-level)", NotAuthorizedException.class, () -> rides.createRide(p, "Savar", "Mirpur", "Car"));
        admin.setUserActive(aid, p.getUserId(), true);
        check("activate persists and user can sign in again", auth.login(p.getEmail(), "password1", "Passenger") instanceof Passenger);

        throwsA("admin cannot deactivate own account", NotAuthorizedException.class, () -> admin.setUserActive(aid, aid, false));
        throwsA("admin cannot edit own account here", NotAuthorizedException.class, () -> admin.updateUserInfo(aid, aid, "Renamed Admin", "01712345678", null, null));
        throwsA("unknown user", IllegalArgumentException.class, () -> admin.setUserActive(aid, "nope", false));

        online(d);
        Passenger rp = newPassenger("AdmRide");
        Ride r = rides.createRideForDriver(rp, d, "Savar", "Ashulia", "CNG");
        admin.setUserActive(aid, d.getUserId(), false);
        check("deactivating a driver takes them offline + declines their pending requests",
                "0".equals(scalar("SELECT is_available FROM users WHERE user_id=?", d.getUserId())) && "REJECTED".equals(scalar("SELECT status FROM rides WHERE ride_id=?", r.getRideId())));
        check("deactivated driver is not listed as available", rides.getAvailableDrivers().stream().noneMatch(x -> x.getUserId().equals(d.getUserId())));
        admin.setUserActive(aid, d.getUserId(), true);
        online(d);
        Ride r2 = rides.createRide(rp, "Savar", "Ashulia", "CNG");
        rides.acceptRide(r2, d);
        throwsA("cannot deactivate a user with an active ride", IllegalArgumentException.class, () -> admin.setUserActive(aid, d.getUserId(), false));
        throwsA("...passenger side too", IllegalArgumentException.class, () -> admin.setUserActive(aid, rp.getUserId(), false));
        rides.completeRide(r2, d);

        admin.updateUserInfo(aid, d.getUserId(), "Edited Driver", "01999999999", "Car", "NEW-4321");
        Driver ed = users.findDriver(d.getUserId());
        check("admin edit persists driver fields", ed.getName().equals("Edited Driver") && ed.getVehicleType().equals("Car") && ed.getVehicleRegistration().equals("NEW-4321"));
        check("admin edit cannot change role/email", "DRIVER".equals(scalar("SELECT role FROM users WHERE user_id=?", d.getUserId())) && ed.getEmail().equals(d.getEmail()));
        throwsA("admin edit validates input", IllegalArgumentException.class, () -> admin.updateUserInfo(aid, d.getUserId(), "", "01999999999", "Car", "NEW-4321"));

        LocationService.getInstance().addLocation(aid, "Audit Test Place", 4);
        AdminStats st = admin.getStats(aid);
        check("stats: passengers/drivers match COUNT(*) in DB", st.passengers() == Integer.parseInt(scalar("SELECT COUNT(*) FROM users WHERE role='PASSENGER'"))
                && st.drivers() == Integer.parseInt(scalar("SELECT COUNT(*) FROM users WHERE role='DRIVER'")));
        check("stats: ride + rating counts match DB", st.totalRides() == Integer.parseInt(scalar("SELECT COUNT(*) FROM rides")) && st.totalRatings() == Integer.parseInt(scalar("SELECT COUNT(*) FROM ratings")));
        check("stats: completed fare total matches DB", Math.abs(st.completedFareTotal() - Double.parseDouble(scalar("SELECT COALESCE(SUM(estimated_fare),0) FROM rides WHERE status='COMPLETED'"))) < 0.001);

        List<AuditEntry> log = admin.getAuditLog(aid, 100);
        Set<String> actions = new HashSet<>(); log.forEach(e -> actions.add(e.action()));
        check("audit log recorded deactivate/activate/edit/location actions",
                actions.containsAll(Set.of("USER_DEACTIVATED", "USER_ACTIVATED", "USER_EDITED", "LOCATION_ADDED")));
        check("audit entries identify admin and target", log.stream().anyMatch(e -> e.action().equals("USER_EDITED") && e.adminName() != null && "Edited Driver".equals(e.targetName()) && e.details().contains("NEW-4321")));
        check("refused admin attempts left no audit entries", log.stream().noneMatch(e -> e.adminId().equals(p.getUserId())));
    }
}
