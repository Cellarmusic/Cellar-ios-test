#!/usr/bin/env bash
# One-time setup: creates the Android project and drops in the Cellar plugin.
set -euo pipefail
cd "$(dirname "$0")/.."
npm install
[ -d android ] || npx cap add android
JAVA_DIR=android/app/src/main/java/app/cellar/player
mkdir -p "$JAVA_DIR"
cp android-src/*.java "$JAVA_DIR/"
MANIFEST=android/app/src/main/AndroidManifest.xml
grep -q usesCleartextTraffic "$MANIFEST" || sed -i 's/<application/<application android:usesCleartextTraffic="true"/' "$MANIFEST"
npx cap sync android
echo
echo "Done. Next:  npx cap open android   (then press Run), or  npx cap run android"
