# Initial inspection report (before any change)

Performed on the uploaded `RideMate-Redesigned-Updated.zip` by reading every Java, FXML and CSS file, inspecting the bundled `ridemate.db`, and compiling/launching the original project.

## 1. Architecture and database technology
- JavaFX 25 + FXML, Maven, module `ridemate` (`module-info.java`), Java 25 target.
- Packages: `controllers`, `services` (singletons), `models`, `database`, `utils`; static `SessionManager`.
- SQLite through `sqlite-jdbc` 3.50.3.0. One new JDBC connection per call, `PRAGMA foreign_keys=ON`; file `ridemate.db` in the working directory. Schema built by `DatabaseInitializer` (`CREATE TABLE IF NOT EXISTS`).
- Passwords: PBKDF2-HMAC-SHA256 (120,000 iterations, per-user salt).

## 2. What already worked (traced controller → service → SQL)
Passenger/driver registration and sign-in; driver online/offline persisted; broadcast ride requests; direct booking insert (availability + vehicle type re-checked in SQL); accept (transactional) and complete; location and fare administration; basic chat (conversation created on accept, participant checks in SQL); animation utilities.
The original project compiled and its login screen rendered under JDK 21 + OpenJFX (used as the baseline).

## 3. Incomplete or broken
| # | Finding |
|---|---|
| 1 | Administrator was a **hard-coded plain-text check in `LoginController`** — not in the database, no service-level authorization, no audit possible. Admin location/fare services had no authorization at all. |
| 2 | `rejectRide` let **any driver reject any request**: rejecting a broadcast request killed it for every driver; a driver could reject a booking addressed to someone else. |
| 3 | Broadcast requests are not matched to the driver's vehicle type (a motorcycle driver can see and take a Car ride). **Left unchanged on purpose**: an attempt to filter by vehicle type hid requests from drivers whose vehicle differs from the passenger's choice, so it was reverted. Direct bookings still require a driver with the selected vehicle type. |
| 4 | **No cancel** feature existed; direct requests to a driver who then went offline stayed pending forever; other direct requests to a driver who accepted a ride stayed pending. |
| 5 | The fare was taken **from the UI** (a tampered client could send any fare). |
| 6 | Models carried the **password hash** in memory (loaded into every Passenger/Driver, including every ride row). |
| 7 | No `is_active`/`is_verified`, OTP, ratings, profile editing, or admin user management. |
| 8 | Chat: UI was an old ComboBox + text list; conversation id parsed out of a display string; no read state, no unread indicators; messages list replaced every 2 s. |
| 9 | Dashboards' refresh timers were **never stopped** when navigating to chat (leak); every refresh cleared the list selection. |
| 10 | Register/Passenger controllers did not catch database errors (uncaught exceptions on the FX thread). |
| 11 | Password hashing (~0.2 s) ran on the UI thread. |
| 12 | No fake statistics were found in the original screens (only marketing copy such as "trusted drivers", which was toned down). |

## 4. Database changes required (all additive)
`users` + `is_active`, `is_verified`, `chat_theme`; `messages` + `read_at`; new tables `verification_codes`, `ratings`, `ride_declines`, `admin_audit_log`; indexes on ride status/passenger/driver, messages (conversation, unread), ratings(driver), users(role, is_active), audit(created_at); an ADMIN row seeded (hashed) if none exists; conversations back-filled for rides already in `ACCEPTED`. The bundled data (1 passenger, 1 driver, 1 completed ride) is preserved.

## 5. Risks of breaking existing behaviour (and how they were handled)
- *Admin sign-in moved to the database*: same default credentials, so nothing changes for the user.
- *Existing accounts become "not verified"*: they pass through the OTP screen once instead of being locked out.
- *Business-rule fixes change behaviour* (all intentional, listed in `CHANGELOG.md`): reject semantics, fare recalculated server-side, passenger can only cancel own rides.
- *Stricter validation*: phone numbers must have 7–15 digits. The bundled test accounts have phone `123`, so those users must enter a valid number the next time they save their profile (sign-in is unaffected).
- *Service method signatures changed* (`createRide`, `rejectRide`, `cancelRide`, Location/Fare mutators now take the acting user/admin id). All callers were updated.
