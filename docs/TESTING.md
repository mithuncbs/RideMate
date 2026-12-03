# Testing report

All numbers below come from actual runs. Nothing in this file is claimed without having been executed.

## Environment used
The sandbox had **JDK 21, OpenJFX 11.0.11, sqlite-jdbc 3.44.1, no Maven and no access to Maven Central**, so the project could **not** be built with `mvn` or run on JDK 25 / JavaFX 25 here. Instead:
- all sources were compiled with `javac --release 21` against OpenJFX 11 and sqlite-jdbc;
- `module-info.java` was compiled and the app was launched in **named-module mode** (`-m ridemate/ridemate.App`);
- the GUI was run under a virtual X display (Xvfb) with real windows and real screenshots (`docs/screenshots/`).

## Suites (re-runnable, see `tests/`)
| Suite | Result |
|---|---|
| `tests/run-service-tests.sh` — service layer against real SQLite files | **224 passed, 0 failed** |
| `tests/run-ui-tests.sh` — real JavaFX windows driven end-to-end | **112 passed, 0 failed** |
| Explicit restart check (new JVM on the existing DB: counts, ratings, driver + admin login) | passed |

```bash
export JAVAFX_LIB=/path/to/javafx-sdk/lib SQLITE_JAR=/path/sqlite-jdbc.jar SLF4J_JAR=/path/slf4j-api.jar
LEGACY_DB=/path/to/old/ridemate.db tests/run-service-tests.sh      # LEGACY_DB optional (migration test)
xvfb-run -a tests/run-ui-tests.sh                                  # or just tests/run-ui-tests.sh on a desktop
```

## What was tested (spec section 14)
**Authentication** — passenger and driver registration; duplicate email; invalid name/email/phone/password/vehicle; valid and invalid login; wrong role; admin login from the DB (either role toggle); SQL-injection-style input; deactivated login message (not leaked on wrong password); OTP success, wrong code, 5-attempt lock-out (correct code refused afterwards), expiry (correct code refused), new code invalidates old, resend cooldown, format errors don't consume attempts, no double verification, admin not OTP-able, plain code not stored; unverified (legacy-style) account routed to OTP screen; logout.

**Passenger** — profile edit (valid/invalid, role/email unchanged, other users untouched); broadcast request with server-side fare; direct booking (offline/busy/wrong-type driver blocked, duplicates blocked); cancel own `REQUESTED` and `ACCEPTED` rides (driver freed), cancelling someone else's ride refused, completed ride not cancellable; chat with the assigned driver; rating (see below); statistics real zeros → real values.

**Driver** — profile edit incl. vehicle; go online/offline (blocked mid-ride); incoming requests incl. direct-booking badge; accept; reject (direct vs broadcast semantics); complete (only assigned driver); history; earnings and rating update from the DB.

**Ratings** — only completed rides, owner only, driver cannot rate, 0/6 stars and over-long reviews refused, duplicate refused at service level *and* by the `UNIQUE` constraint, `CHECK` constraint on stars, average of (4,5) = 4.5 with count 2, "Not rated yet" with none.

**Admin** — passenger/driver/null actors refused for every admin operation (list, stats, edit, deactivate, audit, locations, fares) with no data changed; role filter, search (name, email, registration, wildcards escaped, injection-safe), status filter; deactivate/activate with effect on sign-in, ride creation and driver visibility; cannot deactivate/edit self or admins; cannot deactivate a user on an active ride; edit validation; statistics equal `COUNT(*)` queries; audit entries written (and none for refused attempts); UI: overview, both tables, search, confirmation dialog, deactivation, audit tab.

**Chat** — send/persist/order, Enter vs Shift+Enter, empty/over-long refused, unread counts (dashboard badge, sidebar), read receipts, outsiders (passenger and driver) cannot read, send, mark read, or resolve a conversation by guessing ids, completed ride = readable but read-only (service and UI), one conversation per ride, light and dark theme toggle persisted, deactivated user cannot send.

**Database** — migration of a copy of **your original database** (users, rides, password hashes preserved; new columns/tables added; existing users *not* marked verified; admin seeded hashed; idempotent on second run; back-fill of conversations for legacy `ACCEPTED` rides); foreign keys enforced; `CHECK` on ride status; rollback of a multi-step transaction on FK violation and on runtime exception; **12 rounds × 2 threads racing to accept the same ride** (exactly one winner each time, loser stays available) and two simultaneous accepts of one driver's two bookings (never two active rides); data survives a restart.

**UI** — all 8 screens loaded in the real app, navigation between them, role-guarded navigation (passenger → admin dashboard and driver → passenger dashboard both bounced to sign-in, session cleared), form validation messages, empty states, error states, dialogs (confirm, rating), toasts, light and dark chat (screenshots reviewed).

## Regression reported after delivery
A driver reported that *requested rides do not appear on the driver dashboard*. Cause: my own vehicle-type filter hid broadcast requests from drivers whose vehicle differed from the passenger's choice (the bundled driver is a Motorcycle driver). The filter was removed, a regression test was added to both suites (a Car driver sees a Motorcycle broadcast request, and it disappears when cancelled) and reproduced on a copy of the bundled database. **Lesson: I should have flagged that rule change as a behaviour change and not shipped it unrequested.** The other common reason for an empty list is that the driver is *offline*: press **Go online** first.

## Defects found by these tests and fixed
- `getGeneratedKeys()` is unsupported by SQLite JDBC → every rating submission would have failed (fixed with `last_insert_rowid()`).
- Selection in *My rides* was lost whenever a ride's status changed (fixed: selection tracked by ride id).
- Toasts leaked from one signed-in session to the next; toast overlapped top-bar buttons; unread badge lagged 2 s; wide admin table truncated text (all fixed).
- Two weak assertions in my own tests (a placeholder `true` and an `|| true`) were replaced with real checks.

## NOT verified — please check on your machine
1. **`mvn clean javafx:run` on JDK 25 / JavaFX 25 / sqlite-jdbc 3.50.3.0.** Sources use nothing newer than Java 21 and only long-standing JavaFX APIs, but I could not run your exact toolchain.
2. **Look and feel on Windows/macOS and HiDPI screens.** Screenshots are from Linux with a fallback font (the Inter font and the ৳ glyph rendered differently there).
3. **Animation smoothness.** Animations run without errors and the final states are verified, but I cannot judge motion quality from still screenshots.
4. Window sizes other than the default 1100×720 (minimum is 900×620) were not screenshotted.
5. Two *separate* app processes sharing one database file (concurrency was tested with competing threads/connections, which uses the same SQLite locking).
6. Signing in with the *bundled* test accounts through the GUI (their passwords are unknown to me). The migration and the unverified-account → OTP path were tested instead.
7. Keyboard-only/accessibility behaviour beyond Enter/Shift+Enter, and screen-reader support.
8. Not implemented (see README → Known limitations): profile pictures, email change, real OTP delivery, chat presence indicators, password reset.
