# RideMate — Upgrade Review

## Added in this revision

- Added a persistent ride chat using SQLite `conversations` and `messages` tables.
- A conversation is created automatically when a driver accepts a ride.
- Only the passenger and assigned driver can load that conversation or send messages.
- Chat messages include sender identity and timestamp; the chat view refreshes messages periodically.
- Sending messages is enabled only while the ride is `ACCEPTED`; completed rides remain readable as archived conversations.
- Added a passenger-side online-driver selector filtered by the selected vehicle type.
- Added direct booking requests addressed to one selected available driver.
- Driver dashboard now shows both general ride requests and requests addressed to that driver.
- Driver acceptance supports both general requests and direct booking requests.
- Direct booking checks driver availability and vehicle type again in the database when the request is inserted, reducing stale availability issues.
- Added navigation to the chat screen from both passenger and driver dashboards.
- Refreshed the shared visual theme and authentication styles; retained and reused screen entrance, button hover, and list-row animations.
- Updated README documentation and migrated the included SQLite file with the new chat tables while preserving existing records.

## Validation performed

- Parsed all FXML screens as XML.
- Checked every FXML `fx:id` and `onAction` handler against its controller source; no missing references were found.
- Applied the new conversation/message schema to a copy of the supplied database and to the included database.
- Validated the direct-booking insert query and driver pending-request query against SQLite.

## Validation not performed

A full Maven/JavaFX build and GUI launch could not be run in this environment: it has OpenJDK 21, while this project targets Java 25, and Maven/JavaFX dependencies are not installed. Please run the commands below on the development machine with JDK 25 and Maven 3.9+ before submission:

```bash
mvn clean compile
mvn javafx:run
```

## Current scope and honest limitations

- The project continues to use SQLite, as the supplied project does; it does not use MySQL.
- Chat is persistent and refreshes from the local database every two seconds. It is suitable for a local desktop demonstration, not internet-scale real-time messaging or synchronization across separate computers.
- Chat becomes available after ride acceptance. Direct driver booking is initiated from the passenger dashboard; the assigned driver must accept before the chat becomes writable.
- The driver list is based on online status and the driver's registered vehicle type; no GPS distance or map routing is implemented.
- Admin login remains the original hardcoded classroom demo account.
- There is no payment gateway, email/SMS verification, or central backend.

## Before presenting

1. Back up `ridemate.db` before testing with real accounts.
2. Run `mvn clean compile` and `mvn javafx:run` with JDK 25.
3. Create one passenger and one driver account using the same local database.
4. Set the driver online, create a general ride request, and test driver acceptance.
5. Open Messages from both accounts and exchange messages; verify the sender label and timestamps.
6. Complete the ride and confirm the conversation becomes read-only.
7. Test direct booking by selecting an online driver with the matching vehicle type, then accept the request from the driver account.
8. Test stale availability by taking the driver offline before the passenger submits the direct booking.
