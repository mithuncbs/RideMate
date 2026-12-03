#!/usr/bin/env bash
# End-to-end UI test: launches the real JavaFX window and drives the real screens.
# Needs a display. On a headless Linux box:  xvfb-run -a tests/run-ui-tests.sh
# Screenshots are written to ./test-screenshots (needs `scrot`; set SHOTS_CMD=true to skip them).
#
# Same environment variables as run-service-tests.sh (JAVAFX_LIB, SQLITE_JAR, SLF4J_JAR).
set -euo pipefail
: "${JAVAFX_LIB:?set JAVAFX_LIB}" "${SQLITE_JAR:?set SQLITE_JAR}" "${SLF4J_JAR:?set SLF4J_JAR}"
cd "$(dirname "$0")/.."
OUT="$(mktemp -d)"
CP="$(ls "$JAVAFX_LIB"/javafx*.jar | tr '\n' ':')$SQLITE_JAR:$SLF4J_JAR"
javac -d "$OUT/classes" -cp "$CP" $(find src/main/java -name '*.java' ! -name module-info.java) tests/java/ridemate/UiFlowTest.java
cp -r src/main/resources/* "$OUT/classes/"
mkdir -p test-screenshots
java -Dprism.order=sw -Dridemate.db="$OUT/ui.db" -Dshots=test-screenshots \
     --module-path "$JAVAFX_LIB" --add-modules javafx.controls,javafx.fxml \
     -cp "$OUT/classes:$SQLITE_JAR:$SLF4J_JAR" ridemate.UiFlowTest
