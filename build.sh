#!/bin/bash
# Build WalkLoop without Gradle: aapt2 + javac + d8 + zipalign + apksigner.
# Usage: ./build.sh [versionCode] [versionName]
# Needs: JDK 17, Android SDK build-tools 34 and platform android-34.
# Set ANDROID_HOME (or ANDROID_SDK_ROOT) to your SDK, or put the SDK in ./toolchain/sdk.
# Signing: set KEYSTORE, KEY_ALIAS and KEYSTORE_PASSWORD in the environment.
# The keystore itself is never part of this repository.
set -euo pipefail
BASE="$(cd "$(dirname "$0")" && pwd)"
# Local toolchain fallback (used by the maintainer's build machine).
LOCAL_TOOL="$HOME/workspace/goals/finanzas-personales-2027-primer-encargo/hidden_files/android-build/toolchain"
if [ -d "$LOCAL_TOOL/jdk" ]; then
  export JAVA_HOME="$LOCAL_TOOL/jdk"; export PATH="$JAVA_HOME/bin:$PATH"
  SDK="$LOCAL_TOOL/sdk"
else
  SDK="${ANDROID_HOME:-${ANDROID_SDK_ROOT:-$BASE/toolchain/sdk}}"
fi
BT="$SDK/build-tools/34.0.0"
AJAR="$SDK/platforms/android-34/android.jar"
APP="$BASE/app"; OUT="$BASE/out"
VCODE="${1:-3}"; VNAME="${2:-1.2}"
rm -rf "$OUT"; mkdir -p "$OUT/compiled" "$OUT/classes" "$OUT/dex"
"$BT/aapt2" compile --dir "$APP/res" -o "$OUT/compiled/res.zip"
"$BT/aapt2" link -o "$OUT/unsigned.apk" -I "$AJAR" --manifest "$APP/AndroidManifest.xml" \
  --min-sdk-version 26 --target-sdk-version 34 --version-code "$VCODE" --version-name "$VNAME" \
  "$OUT/compiled/res.zip"
"$JAVA_HOME/bin/javac" -encoding UTF-8 -source 8 -target 8 -classpath "$AJAR" -d "$OUT/classes" \
  "$APP"/src/com/ernesto/walkloop/*.java
"$BT/d8" --lib "$AJAR" --min-api 26 --output "$OUT/dex" "$OUT"/classes/com/ernesto/walkloop/*.class
(cd "$OUT/dex" && zip -q "$OUT/unsigned.apk" classes.dex)
"$BT/zipalign" -f -p 4 "$OUT/unsigned.apk" "$OUT/aligned.apk"
KS="${KEYSTORE:-$BASE/walkloop.keystore}"
ALIAS="${KEY_ALIAS:-morningpodcasts}"
PASS="${KEYSTORE_PASSWORD:-}"
if [ -z "$PASS" ] && [ -f "$BASE/keystore-credentials.txt" ]; then
  PASS="$(grep '^storepass=' "$BASE/keystore-credentials.txt" | cut -d= -f2)"
fi
if [ ! -f "$KS" ] || [ -z "$PASS" ]; then
  echo "No signing keystore/password configured; unsigned APK left at $OUT/aligned.apk" >&2
  exit 1
fi
"$BT/apksigner" sign --ks "$KS" --ks-key-alias "$ALIAS" --ks-pass "pass:$PASS" --key-pass "pass:$PASS" \
  --out "$BASE/WalkLoop.apk" "$OUT/aligned.apk"
echo BUILD_OK
