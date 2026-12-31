#!/bin/bash
# Build WalkLoop without Gradle: aapt2 + javac + d8 + zipalign + apksigner.
# Usage: ./build.sh [versionCode] [versionName]
# Needs: JDK 17, Android SDK build-tools 34 and platform android-34.
# Set ANDROID_HOME (or ANDROID_SDK_ROOT) to your SDK, or put the SDK in ./toolchain/sdk.
# Signing: set KEYSTORE, KEY_ALIAS and KEYSTORE_PASSWORD in the environment.
# The keystore itself is never part of this repository.
set -euo pipefail
BASE="$(cd "$(dirname "$0")" && pwd)"
# Use only the local SDK and JDK specified by the builder.
SDK="${ANDROID_HOME:-${ANDROID_SDK_ROOT:-$BASE/toolchain/sdk}}"
JAVAC="${JAVA_HOME:+$JAVA_HOME/bin/}javac"
BT="$SDK/build-tools/34.0.0"
AJAR="$SDK/platforms/android-34/android.jar"
APP="$BASE/app"; OUT="$BASE/out"
VCODE="${1:-6}"; VNAME="${2:-1.51}"
rm -rf "$OUT"; mkdir -p "$OUT/compiled" "$OUT/classes" "$OUT/dex"
"$BT/aapt2" compile --dir "$APP/res" -o "$OUT/compiled/res.zip"
"$BT/aapt2" link -o "$OUT/unsigned.apk" -I "$AJAR" --manifest "$APP/AndroidManifest.xml" -A "$APP/assets" \
  --min-sdk-version 26 --target-sdk-version 34 --version-code "$VCODE" --version-name "$VNAME" \
  "$OUT/compiled/res.zip"
"$JAVAC" -encoding UTF-8 -source 8 -target 8 -classpath "$AJAR" -d "$OUT/classes" \
  "$APP"/src/com/ernesto/walkloop/*.java
"$BT/d8" --lib "$AJAR" --min-api 26 --output "$OUT/dex" "$OUT"/classes/com/ernesto/walkloop/*.class
(cd "$OUT/dex" && zip -q "$OUT/unsigned.apk" classes.dex)
"$BT/zipalign" -f -p 4 "$OUT/unsigned.apk" "$OUT/aligned.apk"
# Never commit credentials or signing keys. Use the same signing key as prior releases.
KS="${KEYSTORE:-}"
ALIAS="${KEY_ALIAS:-}"
if [ -z "$KS" ] || [ ! -f "$KS" ] || [ -z "$ALIAS" ] || [ -z "${KEYSTORE_PASSWORD:-}" ]; then
  echo "No signing keystore/alias/password configured; unsigned APK left at $OUT/aligned.apk" >&2
  exit 1
fi
export KEYSTORE_PASSWORD
"$BT/apksigner" sign --ks "$KS" --ks-key-alias "$ALIAS" --ks-pass env:KEYSTORE_PASSWORD --key-pass env:KEYSTORE_PASSWORD \
  --out "$BASE/WalkLoop.apk" "$OUT/aligned.apk"
echo BUILD_OK
