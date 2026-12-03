#!/usr/bin/env bash
# Service-layer integration tests (no GUI needed).
#
# Required environment variables (paths to jars you already have, e.g. from ~/.m2):
#   JAVAFX_LIB   directory containing javafx.base/controls/fxml/graphics jars (the JavaFX "lib" folder)
#   SQLITE_JAR   sqlite-jdbc jar
#   SLF4J_JAR    slf4j-api jar (sqlite-jdbc depends on it)
# Optional:
#   LEGACY_DB    an old (pre-upgrade) ridemate.db to run the migration test against
#
# Example:  JAVAFX_LIB=/opt/javafx-sdk-25/lib SQLITE_JAR=~/.m2/.../sqlite-jdbc-3.50.3.0.jar \
#           SLF4J_JAR=~/.m2/.../slf4j-api-2.0.17.jar tests/run-service-tests.sh
set -euo pipefail
: "${JAVAFX_LIB:?set JAVAFX_LIB}" "${SQLITE_JAR:?set SQLITE_JAR}" "${SLF4J_JAR:?set SLF4J_JAR}"
cd "$(dirname "$0")/.."
OUT="$(mktemp -d)"; DB="$OUT/test.db"
CP="$(ls "$JAVAFX_LIB"/javafx*.jar | tr '\n' ':')$SQLITE_JAR:$SLF4J_JAR"
javac -d "$OUT/classes" -cp "$CP" $(find src/main/java -name '*.java' ! -name module-info.java) tests/java/ridemate/ServiceIntegrationTests.java
LEGACY_ARG=()
[ -n "${LEGACY_DB:-}" ] && LEGACY_ARG=("-Dridemate.legacy.db=$LEGACY_DB")
java -Dridemate.db="$DB" "${LEGACY_ARG[@]}" -cp "$OUT/classes:$CP" ridemate.ServiceIntegrationTests
