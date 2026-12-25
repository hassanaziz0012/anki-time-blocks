#!/usr/bin/env bash
# Saves a PNG of every screen and state, on made-up data, with no phone or emulator.
#   scripts/screenshots.sh [FOLDER]    default: build/screenshots
set -euo pipefail
cd "$(dirname "$(realpath "$0")")/.."
export SHOTS; SHOTS=$(realpath -m "${1:-build/screenshots}")
mkdir -p "$SHOTS"
[ -d /usr/lib/jvm/java-21-openjdk ] && export JAVA_HOME=${JAVA_HOME:-/usr/lib/jvm/java-21-openjdk}
flock "$HOME/.cache/phantom-android-gradle.lock" ./gradlew :app:testDebugUnitTest --tests '*.Screenshots' --rerun -q 2>&1 | { grep -v '^w: ' || true; }
ls "$SHOTS"/*.png
