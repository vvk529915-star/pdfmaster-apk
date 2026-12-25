#!/usr/bin/env bash
set -euo pipefail

PROJECT_DIR="${PROJECT_DIR:-$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)}"
SDK="${ANDROID_HOME:-${ANDROID_SDK_ROOT:-/opt/android-sdk}}"
BUILD_TOOLS="$SDK/build-tools/35.0.0"
PLATFORM="$SDK/platforms/android-35/android.jar"

BUILD_DIR="$PROJECT_DIR/build"
rm -rf "$BUILD_DIR"
mkdir -p "$BUILD_DIR/gen" "$BUILD_DIR/classes" "$BUILD_DIR/dex"

echo "1) Compiling resources with aapt2..."
"$BUILD_TOOLS/aapt2" compile --dir "$PROJECT_DIR/res" -o "$BUILD_DIR/res.zip"

echo "2) Linking resources and assets into unsigned APK..."
"$BUILD_TOOLS/aapt2" link \
  -o "$BUILD_DIR/unsigned.apk" \
  -I "$PLATFORM" \
  --manifest "$PROJECT_DIR/AndroidManifest.xml" \
  -A "$PROJECT_DIR/assets" \
  --java "$BUILD_DIR/gen" \
  --auto-add-overlay \
  "$BUILD_DIR/res.zip"

echo "3) Compiling Java sources..."
javac -source 1.8 -target 1.8 \
  -bootclasspath "$PLATFORM:$BUILD_TOOLS/core-lambda-stubs.jar" \
  -classpath "$PLATFORM" \
  -d "$BUILD_DIR/classes" \
  $(find "$PROJECT_DIR/src" "$BUILD_DIR/gen" -name "*.java")

echo "4) Converting bytecode to DEX with d8..."
"$BUILD_TOOLS/d8" \
  --lib "$PLATFORM" \
  --min-api 24 \
  --release \
  --output "$BUILD_DIR/dex" \
  $(find "$BUILD_DIR/classes" -name "*.class")

echo "5) Packaging classes.dex into APK..."
cp "$BUILD_DIR/unsigned.apk" "$BUILD_DIR/with_dex.apk"
(cd "$BUILD_DIR/dex" && zip -q -j "$BUILD_DIR/with_dex.apk" classes.dex)

echo "6) Aligning APK with zipalign..."
"$BUILD_TOOLS/zipalign" -f -p 4 "$BUILD_DIR/with_dex.apk" "$BUILD_DIR/aligned.apk"

KEYSTORE="${KEYSTORE_PATH:-$PROJECT_DIR/pdfmaster.jks}"
KEY_ALIAS="${KEY_ALIAS:-pdfmaster}"
STORE_PASS="${STORE_PASS:-pdfmaster123}"
KEY_PASS="${KEY_PASS:-pdfmaster123}"

if [ ! -f "$KEYSTORE" ]; then
  echo "7) Generating signing keystore..."
  keytool -genkeypair -v \
    -keystore "$KEYSTORE" \
    -alias "$KEY_ALIAS" \
    -keyalg RSA \
    -keysize 2048 \
    -validity 10000 \
    -storepass "$STORE_PASS" \
    -keypass "$KEY_PASS" \
    -dname "CN=PDFMaster, OU=App, O=PDFMaster, L=India, S=IN, C=IN"
fi

echo "8) Signing APK (v2 + v3)..."
"$BUILD_TOOLS/apksigner" sign \
  --ks "$KEYSTORE" \
  --ks-key-alias "$KEY_ALIAS" \
  --ks-pass "pass:$STORE_PASS" \
  --key-pass "pass:$KEY_PASS" \
  --v1-signing-enabled true \
  --v2-signing-enabled true \
  --v3-signing-enabled true \
  --out "$PROJECT_DIR/PDFMaster.apk" \
  "$BUILD_DIR/aligned.apk"

echo "9) Verifying APK..."
"$BUILD_TOOLS/apksigner" verify --verbose "$PROJECT_DIR/PDFMaster.apk"
"$BUILD_TOOLS/zipalign" -c 4 "$PROJECT_DIR/PDFMaster.apk"

echo "Build complete: $PROJECT_DIR/PDFMaster.apk"
ls -lh "$PROJECT_DIR/PDFMaster.apk"
