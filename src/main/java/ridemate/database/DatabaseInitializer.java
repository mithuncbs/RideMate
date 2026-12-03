package ridemate.database;

import ridemate.services.PasswordHasher;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.LocalDateTime;
import java.util.UUID;

/**
 * Creates the schema on a fresh database and upgrades an existing one.
 *
 * <p>Everything here is additive and idempotent: tables are created with
 * {@code IF NOT EXISTS}, new columns are added only when missing, and no existing
 * row is deleted or rewritten. It is safe to run on every start-up.</p>
 */
public class DatabaseInitializer {

    /** Informational schema marker stored in PRAGMA user_version. */
    private static final int SCHEMA_VERSION = 2;

    public static void initialize() throws SQLException {

        try (Connection connection = DatabaseConnection.getConnection();
             Statement statement = connection.createStatement()) {

            createBaseTables(statement);
            migrateUsers(connection);
            createFeatureTables(statement);
            migrateMessages(connection);
            createIndexes(statement);

            insertDefaultLocations(connection);
            insertDefaultFareRules(connection);
            backfillConversationsForActiveRides(statement);
            seedAdministrator(connection);

            statement.execute("PRAGMA user_version = " + SCHEMA_VERSION);
        }
    }

    // ------------------------------------------------------------------
    // Original tables (unchanged definitions)
    // ------------------------------------------------------------------

    private static void createBaseTables(Statement statement) throws SQLException {

        statement.execute("""
            CREATE TABLE IF NOT EXISTS users (
                user_id TEXT PRIMARY KEY,
                name TEXT NOT NULL,
                email TEXT NOT NULL UNIQUE,
                phone TEXT NOT NULL,
                password_hash TEXT NOT NULL,
                role TEXT NOT NULL CHECK (role IN ('PASSENGER', 'DRIVER', 'ADMIN')),
                vehicle_type TEXT,
                vehicle_registration TEXT,
                is_available INTEGER DEFAULT 0,
                created_at TEXT DEFAULT CURRENT_TIMESTAMP
            )
        """);

        statement.execute("""
            CREATE TABLE IF NOT EXISTS locations (
                location_id TEXT PRIMARY KEY,
                location_name TEXT NOT NULL UNIQUE,
                distance_from_base REAL NOT NULL,
                is_active INTEGER DEFAULT 1,
                created_at TEXT DEFAULT CURRENT_TIMESTAMP
            )
        """);

        statement.execute("""
            CREATE TABLE IF NOT EXISTS fare_rules (
                vehicle_type TEXT PRIMARY KEY,
                base_fare REAL NOT NULL,
                per_km_rate REAL NOT NULL,
                minimum_fare REAL NOT NULL,
                multiplier REAL NOT NULL DEFAULT 1.0
            )
        """);

        statement.execute("""
            CREATE TABLE IF NOT EXISTS rides (
                ride_id TEXT PRIMARY KEY,
                passenger_id TEXT NOT NULL,
                driver_id TEXT,
                pickup_location_id TEXT NOT NULL,
                destination_location_id TEXT NOT NULL,
                vehicle_type TEXT NOT NULL,
                estimated_fare REAL NOT NULL,
                status TEXT NOT NULL DEFAULT 'REQUESTED'
                    CHECK (status IN ('REQUESTED','ACCEPTED','REJECTED','CANCELLED','COMPLETED')),
                request_time TEXT DEFAULT CURRENT_TIMESTAMP,
                FOREIGN KEY (passenger_id) REFERENCES users(user_id),
                FOREIGN KEY (driver_id) REFERENCES users(user_id),
                FOREIGN KEY (pickup_location_id) REFERENCES locations(location_id),
                FOREIGN KEY (destination_location_id) REFERENCES locations(location_id)
            )
        """);

        statement.execute("""
            CREATE TABLE IF NOT EXISTS conversations (
                conversation_id TEXT PRIMARY KEY,
                ride_id TEXT NOT NULL UNIQUE,
                passenger_id TEXT NOT NULL,
                driver_id TEXT NOT NULL,
                created_at TEXT DEFAULT CURRENT_TIMESTAMP,
                FOREIGN KEY (ride_id) REFERENCES rides(ride_id),
                FOREIGN KEY (passenger_id) REFERENCES users(user_id),
                FOREIGN KEY (driver_id) REFERENCES users(user_id)
            )
        """);

        statement.execute("""
            CREATE TABLE IF NOT EXISTS messages (
                message_id TEXT PRIMARY KEY,
                conversation_id TEXT NOT NULL,
                sender_id TEXT NOT NULL,
                message_text TEXT NOT NULL,
                sent_at TEXT NOT NULL,
                read_at TEXT,
                FOREIGN KEY (conversation_id) REFERENCES conversations(conversation_id),
                FOREIGN KEY (sender_id) REFERENCES users(user_id)
            )
        """);
    }

    // ------------------------------------------------------------------
    // New columns on existing tables (safe ALTERs for databases created
    // by the previous version)
    // ------------------------------------------------------------------

    private static void migrateUsers(Connection connection) throws SQLException {
        addColumnIfMissing(connection, "users", "is_active",
                "INTEGER NOT NULL DEFAULT 1 CHECK (is_active IN (0, 1))");
        // Existing accounts have never been verified; they verify with a demo OTP at next sign-in.
        addColumnIfMissing(connection, "users", "is_verified",
                "INTEGER NOT NULL DEFAULT 0 CHECK (is_verified IN (0, 1))");
        addColumnIfMissing(connection, "users", "chat_theme",
                "TEXT NOT NULL DEFAULT 'LIGHT' CHECK (chat_theme IN ('LIGHT', 'DARK'))");
    }

    private static void migrateMessages(Connection connection) throws SQLException {
        addColumnIfMissing(connection, "messages", "read_at", "TEXT");
    }

    // ------------------------------------------------------------------
    // New tables
    // ------------------------------------------------------------------

    private static void createFeatureTables(Statement statement) throws SQLException {

        // OTP storage. Only a salted hash of the code is stored, never the code itself.
        statement.execute("""
            CREATE TABLE IF NOT EXISTS verification_codes (
                email TEXT PRIMARY KEY,
                code_hash TEXT NOT NULL,
                salt TEXT NOT NULL,
                expires_at TEXT NOT NULL,
                attempts INTEGER NOT NULL DEFAULT 0,
                created_at TEXT NOT NULL
            )
        """);

        // One rating per ride (UNIQUE ride_id), stars restricted to 1..5.
        statement.execute("""
            CREATE TABLE IF NOT EXISTS ratings (
                rating_id INTEGER PRIMARY KEY AUTOINCREMENT,
                ride_id TEXT NOT NULL UNIQUE,
                passenger_id TEXT NOT NULL,
                driver_id TEXT NOT NULL,
                stars INTEGER NOT NULL CHECK (stars BETWEEN 1 AND 5),
                review TEXT,
                created_at TEXT NOT NULL,
                FOREIGN KEY (ride_id) REFERENCES rides(ride_id),
                FOREIGN KEY (passenger_id) REFERENCES users(user_id),
                FOREIGN KEY (driver_id) REFERENCES users(user_id)
            )
        """);

        // A driver declining a broadcast request only hides it for that driver.
        statement.execute("""
            CREATE TABLE IF NOT EXISTS ride_declines (
                ride_id TEXT NOT NULL,
                driver_id TEXT NOT NULL,
                declined_at TEXT NOT NULL,
                PRIMARY KEY (ride_id, driver_id),
                FOREIGN KEY (ride_id) REFERENCES rides(ride_id),
                FOREIGN KEY (driver_id) REFERENCES users(user_id)
            )
        """);

        statement.execute("""
            CREATE TABLE IF NOT EXISTS admin_audit_log (
                log_id INTEGER PRIMARY KEY AUTOINCREMENT,
                admin_id TEXT NOT NULL,
                action TEXT NOT NULL,
                target_user_id TEXT,
                details TEXT,
                created_at TEXT NOT NULL,
                FOREIGN KEY (admin_id) REFERENCES users(user_id),
                FOREIGN KEY (target_user_id) REFERENCES users(user_id)
            )
        """);
    }

    private static void createIndexes(Statement statement) throws SQLException {
        statement.execute("CREATE INDEX IF NOT EXISTS idx_ride_status ON rides(status)");
        statement.execute("CREATE INDEX IF NOT EXISTS idx_ride_passenger ON rides(passenger_id)");
        statement.execute("CREATE INDEX IF NOT EXISTS idx_ride_driver ON rides(driver_id)");
        statement.execute("CREATE INDEX IF NOT EXISTS idx_messages_conversation ON messages(conversation_id, sent_at)");
        statement.execute("CREATE INDEX IF NOT EXISTS idx_messages_unread ON messages(conversation_id, sender_id, read_at)");
        statement.execute("CREATE INDEX IF NOT EXISTS idx_ratings_driver ON ratings(driver_id)");
        statement.execute("CREATE INDEX IF NOT EXISTS idx_users_role_active ON users(role, is_active)");
        statement.execute("CREATE INDEX IF NOT EXISTS idx_audit_created ON admin_audit_log(created_at)");
    }

    // ------------------------------------------------------------------
    // Data that the application itself needs (not demo content)
    // ------------------------------------------------------------------

    /** Rides accepted before chat existed would otherwise have no conversation. */
    private static void backfillConversationsForActiveRides(Statement statement) throws SQLException {
        statement.execute("""
            INSERT OR IGNORE INTO conversations (conversation_id, ride_id, passenger_id, driver_id)
            SELECT lower(hex(randomblob(16))), r.ride_id, r.passenger_id, r.driver_id
            FROM rides r
            WHERE r.status = 'ACCEPTED' AND r.driver_id IS NOT NULL
              AND NOT EXISTS (SELECT 1 FROM conversations c WHERE c.ride_id = r.ride_id)
        """);
    }

    /**
     * The administrator used to be a hard-coded plain-text check in the login screen.
     * It is now a normal ADMIN row with a hashed password, created once if no admin exists.
     * Credentials default to the documented demo values and can be overridden with the
     * environment variables RIDEMATE_ADMIN_EMAIL and RIDEMATE_ADMIN_PASSWORD.
     */
    private static void seedAdministrator(Connection connection) throws SQLException {

        try (Statement count = connection.createStatement();
             ResultSet rs = count.executeQuery("SELECT COUNT(*) FROM users WHERE role = 'ADMIN'")) {
            if (rs.next() && rs.getInt(1) > 0) {
                return;
            }
        }

        String email = envOrDefault("RIDEMATE_ADMIN_EMAIL", "admin@ridemate.com").toLowerCase();
        String password = envOrDefault("RIDEMATE_ADMIN_PASSWORD", "Admin@123");

        String sql = """
            INSERT OR IGNORE INTO users
            (user_id, name, email, phone, password_hash, role, is_active, is_verified, created_at)
            VALUES (?, 'RideMate Administrator', ?, '00000000000', ?, 'ADMIN', 1, 1, ?)
        """;
        try (PreparedStatement ps = connection.prepareStatement(sql)) {
            ps.setString(1, "ADMIN-" + UUID.randomUUID().toString().substring(0, 8));
            ps.setString(2, email);
            ps.setString(3, PasswordHasher.hash(password));
            ps.setString(4, LocalDateTime.now().toString());
            ps.executeUpdate();
        }
    }

    private static String envOrDefault(String name, String fallback) {
        String value = System.getenv(name);
        return (value == null || value.isBlank()) ? fallback : value.trim();
    }

    private static void insertDefaultLocations(Connection connection) throws SQLException {

        String sql = """
            INSERT OR IGNORE INTO locations
            (location_id, location_name, distance_from_base, is_active)
            VALUES (?, ?, ?, 1)
        """;

        try (PreparedStatement ps = connection.prepareStatement(sql)) {

            Object[][] locations = {
                {"LOC-001", "Daffodil Smart City", 0.0},
                {"LOC-002", "Savar", 5.0},
                {"LOC-003", "Ashulia", 8.0},
                {"LOC-004", "Mirpur", 18.0},
                {"LOC-005", "Uttara", 22.0},
                {"LOC-006", "Mohammadpur", 20.0}
            };

            for (Object[] location : locations) {
                ps.setString(1, (String) location[0]);
                ps.setString(2, (String) location[1]);
                ps.setDouble(3, (double) location[2]);
                ps.executeUpdate();
            }
        }
    }

    private static void insertDefaultFareRules(Connection connection) throws SQLException {

        String sql = """
            INSERT OR IGNORE INTO fare_rules
            (vehicle_type, base_fare, per_km_rate, minimum_fare, multiplier)
            VALUES (?, ?, ?, ?, ?)
        """;

        try (PreparedStatement ps = connection.prepareStatement(sql)) {

            Object[][] rules = {
                {"Motorcycle", 30.0, 12.0, 50.0, 1.0},
                {"Car", 70.0, 20.0, 100.0, 1.0},
                {"CNG", 40.0, 15.0, 70.0, 1.0}
            };

            for (Object[] rule : rules) {
                ps.setString(1, (String) rule[0]);
                ps.setDouble(2, (double) rule[1]);
                ps.setDouble(3, (double) rule[2]);
                ps.setDouble(4, (double) rule[3]);
                ps.setDouble(5, (double) rule[4]);
                ps.executeUpdate();
            }
        }
    }

    // ------------------------------------------------------------------

    private static void addColumnIfMissing(Connection connection, String table,
                                           String column, String definition) throws SQLException {
        try (Statement statement = connection.createStatement();
             ResultSet rs = statement.executeQuery("PRAGMA table_info(" + table + ")")) {
            while (rs.next()) {
                if (column.equalsIgnoreCase(rs.getString("name"))) {
                    return;
                }
            }
        }
        try (Statement statement = connection.createStatement()) {
            statement.execute("ALTER TABLE " + table + " ADD COLUMN " + column + " " + definition);
        }
    }
}
