#!/usr/bin/env bash
set -euo pipefail

# Auto-detect Android SDK
SDK="${ANDROID_HOME:-${ANDROID_SDK_ROOT:-/usr/lib/android-sdk}}"
PLATFORM_DIR="$SDK/platforms/android-34"
if [ ! -f "$PLATFORM_DIR/android.jar" ]; then
  PLATFORM_DIR="$(ls -d "$SDK"/platforms/android-* 2>/dev/null | sort -V | tail -n 1 || true)"
fi
ANDROID_JAR="$PLATFORM_DIR/android.jar"
[ -f "$ANDROID_JAR" ] || { echo "Error: android.jar not found under $SDK/platforms"; exit 1; }

BUILD_TOOLS_DIR="$(ls -d "$SDK"/build-tools/* 2>/dev/null | sort -V | tail -n 1 || true)"
AAPT2="${BUILD_TOOLS_DIR:+$BUILD_TOOLS_DIR/aapt2}"
[ -x "${AAPT2:-}" ] || AAPT2="$(command -v aapt2)"
D8="${BUILD_TOOLS_DIR:+$BUILD_TOOLS_DIR/d8}"
[ -x "${D8:-}" ] || D8="$(command -v d8)"
ZIPALIGN="${BUILD_TOOLS_DIR:+$BUILD_TOOLS_DIR/zipalign}"
[ -x "${ZIPALIGN:-}" ] || ZIPALIGN="$(command -v zipalign)"
APKSIGNER="${BUILD_TOOLS_DIR:+$BUILD_TOOLS_DIR/apksigner}"
[ -x "${APKSIGNER:-}" ] || APKSIGNER="$(command -v apksigner)"

echo "Using ANDROID_JAR=$ANDROID_JAR"
echo "Using AAPT2=$AAPT2"

rm -rf build
mkdir -p build/gen build/obj build/dex build/res-compiled

# 1. Compile & link resources + generate R.java
"$AAPT2" compile --dir res -o build/res-compiled/
"$AAPT2" link \
  -I "$ANDROID_JAR" \
  --manifest AndroidManifest.xml \
  --java build/gen \
  -o build/raw.apk \
  build/res-compiled/*.flat

# 2. Compile Java sources
find src build/gen -name '*.java' > build/sources.txt
javac --release 8 -Xlint:deprecation -cp "$ANDROID_JAR" -d build/obj @build/sources.txt

# 3. Convert bytecode to DEX with d8 (via JAR to avoid arg length limits)
rm -f build/classes.jar
(cd build/obj && zip -q -r ../classes.jar .)
"$D8" --min-api 24 --lib "$ANDROID_JAR" --output build/dex build/classes.jar

# 4. Package classes.dex into APK
cp build/raw.apk build/with-dex.apk
(cd build/dex && zip -q -u ../with-dex.apk classes.dex)

# 5. Zipalign
"$ZIPALIGN" -f 4 build/with-dex.apk build/aligned.apk

# 6. Sign (supports CI secrets via env vars or falls back to local key.jks)
KS_PATH="${KEYSTORE_PATH:-key.jks}"
KS_PASS="${KEYSTORE_PASS:-android}"
KEY_ALIAS="${KEY_ALIAS:-k}"
KEY_PASS="${KEY_PASS:-$KS_PASS}"

if [ ! -f "$KS_PATH" ]; then
  keytool -genkeypair -keystore "$KS_PATH" -storepass "$KS_PASS" -keypass "$KEY_PASS" \
    -alias "$KEY_ALIAS" -keyalg RSA -keysize 2048 -validity 10000 -dname "CN=Shiva"
fi

"$APKSIGNER" sign \
  --v1-signing-enabled true \
  --v2-signing-enabled true \
  --v3-signing-enabled true \
  --ks "$KS_PATH" \
  --ks-pass "pass:$KS_PASS" \
  --ks-key-alias "$KEY_ALIAS" \
  --key-pass "pass:$KEY_PASS" \
  --min-sdk-version 24 \
  --out DataDiary.apk \
  build/aligned.apk

"$APKSIGNER" verify -v --min-sdk-version 24 DataDiary.apk | head -n 6
ls -lh DataDiary.apk
