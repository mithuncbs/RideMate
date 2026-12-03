# Changelog — final upgrade

## Added
- **Demo OTP verification** (`VerificationService`, `verify.fxml`): 6 digits, 5-min expiry, 5 attempts, 30-s resend cooldown, new code invalidates old, one-time use, salted-hash storage, countdown, DEMO banner.
- **Profile editing** for passengers and drivers (name, phone; drivers also vehicle type and registration); validation, own-record-only updates, role cannot change, session refreshed, header updates instantly. Email intentionally read-only.
- **Admin management**: Overview (live counts), Passengers and Drivers tables, search, active/inactive filter, details dialog, edit dialog, activate/deactivate with confirmation, audit log; `AdminService` re-checks the ADMIN role in the database for every call and blocks self-modification and any change to admin accounts.
- **Ratings**: `ratings` table, `RatingService` (completed rides only, one per ride, owner only, 1–5 stars, optional review ≤ 500 chars), real averages and counts everywhere, "Not rated yet" when empty, star-rating dialog.
- **Chat redesign**: two-panel layout, avatars with initials, previews, times, unread badges, search, bubbles, day separators, read receipts, Enter / Shift+Enter, character counter, empty states, read-only banner for finished rides, **light/dark themes** persisted per user, change-detecting refresh (no flicker).
- **Direct booking UI**: available-driver cards with real ratings; duplicate pending request to the same driver blocked.
- **Cancel ride** (passenger, own rides, `REQUESTED`/`ACCEPTED`); active-ride card for drivers.
- Passenger/driver/admin **statistics from the database**; toast notifications; confirmation dialogs; rating dialog; spinner on sign-in/registration; consistent design system; button hover/press, card lift, screen transitions.
- Test suites in `tests/` and documentation in `docs/`.

## Changed / fixed
- Administrator is now a hashed database account (no hard-coded password in code); default credentials unchanged; configurable via environment.
- `RideStatus` enum defines legal transitions; all state changes run in locked transactions (`Transactions`), driver availability changes in the same transaction.
- Reject: a direct booking becomes `REJECTED`; a broadcast request is only hidden for the rejecting driver (`ride_declines`); other drivers' bookings cannot be touched.
- Accept: deactivated-passenger check, other pending direct bookings to the same driver are auto-declined; chat conversation created in the same transaction. Broadcast requests are visible to **every online driver whatever vehicle type the passenger chose** (the original behaviour; an earlier draft of this upgrade filtered by vehicle type, which hid requests from drivers such as the bundled Motorcycle driver, and was removed).
- Going offline declines pending direct bookings addressed to that driver.
- Fare is always recalculated in the service.
- Models no longer contain password hashes.
- Deactivated accounts are refused at sign-in and by every service; unverified accounts cannot enter the app.
- Admin-only location/fare services require an admin id and write audit entries.
- Navigation (`App.showView`) enforces role/active/verified checks against the database on every screen change.
- Refresh timers are stopped when leaving a screen; lists keep the selection across refreshes.
- Database errors are surfaced as user-friendly messages instead of uncaught exceptions.
- Removed dead code (`installListAnimations`, plain-text list cells, `getPendingRides`), debug output; marketing copy no longer claims "trusted drivers".

## Database (additive migration, existing data preserved)
See README → *Database*.

## Fix after delivery — "requested rides don't appear on the driver dashboard"
- Removed my vehicle-type filter: broadcast requests are again shown to every online driver (original behaviour).
- An offline driver now sees "N ride request(s) are waiting — press Go online" instead of an unexplained empty list.
- Regression tests added to both suites; reproduced and verified on a copy of the bundled database.
