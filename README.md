# RideMate — JavaFX Ride-Sharing System

RideMate is a desktop ride-sharing application built as a Java OOP lab project. Passengers request rides or book a driver directly, drivers accept and complete them, passengers rate drivers, both sides can chat, and an administrator manages accounts, locations and fares. It uses JavaFX for the UI and a local SQLite file for storage.

> **This is a demonstration project.** There is no email/SMS provider, so account verification uses a clearly-labelled **demo OTP** (see below).

## Main features

**Accounts & security**
- Registration and sign-in with PBKDF2-hashed passwords (no plain-text passwords anywhere, the administrator included).
- Six-digit demo OTP verification: 5-minute expiry, 5 attempts, 30-second resend cooldown, a new code invalidates the old one, one-time use.
- Deactivated accounts cannot sign in or perform any ride/chat/rating operation; every service re-checks the database.
- Role checks on every screen change; passengers/drivers can never open the admin dashboard.

**Passenger** — request a ride (any driver) or **book a specific online driver**; live ride list; cancel a ride; chat with the assigned driver; rate a completed ride (1–5 stars + optional review); edit own profile; real statistics (total/completed/active rides, total spent).

**Driver** — go online/offline; accept or reject requests (direct bookings are labelled); active-ride card with *Complete ride*; ride history; real earnings and **real average rating** ("Not rated yet" until someone rates); edit own profile and vehicle details; read reviews.

**Chat** — two-panel messenger (conversation list with avatars, last-message preview, time, unread badges, search; message bubbles with timestamps and read receipts), persistent history, Enter-to-send / Shift+Enter for a new line, **light and dark themes** (saved per user), completed or cancelled rides stay readable but read-only.

**Administrator** — live overview counts; passenger and driver management tables with search and active/inactive filters; view details; edit name/phone/vehicle data; activate/deactivate (with confirmation); locations and fare rules; audit log of admin actions.

**UI** — one design system (`theme.css`), screen fade/slide transitions, button hover/press feedback, card hover lift, rows that animate only when their content changes, toast notifications, confirmation and rating dialogs, loading spinner on sign-in/registration, empty states everywhere.

Every number on every screen is read from the database. When there is no data you see an empty state or a real zero — never a made-up value.

## Technology

Java 25 · JavaFX 25 (controls, FXML) · Maven · SQLite (`org.xerial:sqlite-jdbc` 3.50.3.0) · JDBC with prepared statements.

## Project structure

```
src/main/java/ridemate/
  App.java                 entry point, screen host, role-checked navigation, toast layer
  controllers/             JavaFX controllers only (no SQL): Login, Register, Verify, PassengerDashboard,
                           DriverDashboard, Profile, Admin, Chat
  services/                business rules and authorization: AuthService, VerificationService (OTP),
                           RideService, RatingService, ChatService, UserService, AdminService,
                           LocationService, FareService, AccessGuard, PasswordHasher, SessionManager
  models/                  User/Passenger/Driver/Admin, Ride, RideStatus, Rating, ChatMessage, ...
  database/                DatabaseConnection, DatabaseInitializer (schema + migration), Transactions
  utils/                   AnimationUtils, Toast, Dialogs, AsyncUi, Validation, OtpInput, Avatar, list cells
src/main/resources/ridemate/
  views/*.fxml             login, register, verify, passenger-dashboard, driver-dashboard,
                           profile, admin-dashboard, chat
  styles/*.css             theme.css (shared), chat.css (light + dark), login.css, register.css
tests/                     service integration tests + end-to-end UI test (see docs/TESTING.md)
docs/                      AUDIT.md (initial inspection), TESTING.md, screenshots/
```

## Database

SQLite file **`ridemate.db`**, created in the folder you start the app from (override with `-Dridemate.db=/path/file.db`).

On every start `DatabaseInitializer` runs an **additive, idempotent migration**: tables are created with `IF NOT EXISTS`, new columns are added only if missing, nothing is deleted or rewritten, and your existing users/rides/messages are kept. You do **not** need to delete your database.

| Table | Purpose |
|---|---|
| `users` | accounts (+ new `is_active`, `is_verified`, `chat_theme`) |
| `locations`, `fare_rules`, `rides` | unchanged |
| `conversations`, `messages` | chat (existing tables; `messages` gains `read_at`) |
| `verification_codes` | OTP: email, salted **hash** of the code, expiry, attempts |
| `ratings` | one row per rated ride (`UNIQUE(ride_id)`, `CHECK(stars BETWEEN 1 AND 5)`) |
| `ride_declines` | a driver declining a broadcast request only hides it for that driver |
| `admin_audit_log` | admin actions |

Foreign keys are enforced; multi-step changes (accept, cancel, complete, rate, OTP verify, admin actions) run in one locked transaction (`BEGIN IMMEDIATE`) and roll back on any error.

**Existing accounts:** accounts created before this version are *not* marked verified (that would be a fake badge). The first time such a user signs in they are taken to the OTP screen once, then can sign in normally.

## Run

Requirements: JDK 25 and Maven 3.9+. SQLite needs no separate install.

```bash
mvn clean javafx:run
```

Or in an IDE run `ridemate.App` (module `ridemate`).

### Administrator account
The administrator is now a normal row in `users` with a hashed password, created on first start if no admin exists. Default demo credentials (the same as before):

```
email:    admin@ridemate.com
password: Admin@123
```

Change them *before the first start* with environment variables `RIDEMATE_ADMIN_EMAIL` and `RIDEMATE_ADMIN_PASSWORD`. If the database already contains an admin, these are ignored.

### Demo OTP
1. Register (or sign in with an account that is not verified yet).
2. The verification screen shows an orange **DEMO MODE** box containing the six-digit code. *Nothing is sent by email or SMS.*
3. Type the code and press **Verify**. Wrong codes use up one of 5 attempts; the code expires after 5 minutes; **Resend** is available after 30 seconds and invalidates the previous code.
4. The code is stored only as a salted hash and is never written to logs. Set the environment variable `RIDEMATE_DEMO_OTP=false` to hide the demo box — but then no code can be obtained until a real delivery provider is added to `VerificationService`.

## Tests

Plain-Java test runners (no JUnit needed) live in `tests/`: 224 service-layer checks (including migration of an old database, concurrent acceptance, rollback, authorization) and 112 end-to-end UI checks that drive the real windows. See [`docs/TESTING.md`](docs/TESTING.md) for how to run them and for what was and was **not** verified.

## Known limitations

- Email addresses cannot be changed (it is the sign-in identity the OTP is bound to). No profile pictures — avatars are initials.
- No real OTP delivery (demo only); no password change/reset; no sign-in rate limiting.
- Chat refreshes by polling every 2 s (no push). There is no online/offline presence indicator, because accurate presence would need heartbeat tracking that does not exist.
- Broadcast requests are shown to every online driver regardless of vehicle type (as in the original app); only *direct* bookings require the chosen driver to have the selected vehicle type. A driver must be **online** to see requests.
- Direct booking requests have no timeout: they stay pending until the driver answers, the passenger cancels, or the driver goes offline (which declines them).
- Role filtering in the admin is done by the separate *Passengers* / *Drivers* tabs rather than a single combined table.
- `messages` keeps its original columns (`conversation_id`, `message_text`); the ride and receiver are derived through `conversations`. OTP storage uses `code_hash` instead of a plain `code` column.
- The ৳ symbol needs a font with the Bengali taka glyph (standard on Windows/macOS; some Linux setups fall back to a different font).
