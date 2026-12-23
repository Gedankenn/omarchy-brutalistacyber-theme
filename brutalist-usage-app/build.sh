#!/usr/bin/env bash
set -euo pipefail

DIR="$(cd "$(dirname "$0")" && pwd)"
SDK="$HOME/.cache/android-build"
AAPT2="$SDK/bin/aapt2"
ZIPALIGN="$SDK/bin/zipalign"
ANDROID_JAR="$SDK/lib/android.jar"
D8_JAR="$SDK/lib/d8.jar"
APKSIGNER_JAR="$SDK/lib/apksigner.jar"
JAVA_SPEC="java@temurin-21.0.13.1+2.0.LTS"

BUILD="$DIR/build"
rm -rf "$BUILD"
mkdir -p "$BUILD/res-flat" "$BUILD/gen" "$BUILD/classes" "$BUILD/dex"

echo "[1/6] aapt2 compile..."
"$AAPT2" compile --dir "$DIR/res" -o "$BUILD/res.zip"

echo "[2/6] aapt2 link..."
"$AAPT2" link \
  -I "$ANDROID_JAR" \
  --manifest "$DIR/AndroidManifest.xml" \
  --java "$BUILD/gen" \
  -o "$BUILD/unaligned.apk" \
  "$BUILD/res.zip"

echo "[3/6] javac..."
mapfile -t JAVA_FILES < <(find "$DIR/src" "$BUILD/gen" -name "*.java")
mise x "$JAVA_SPEC" -- javac \
  --release 11 \
  -cp "$ANDROID_JAR" \
  -d "$BUILD/classes" \
  "${JAVA_FILES[@]}"

echo "[4/6] d8..."
mapfile -t CLASS_FILES < <(find "$BUILD/classes" -name "*.class")
mise x "$JAVA_SPEC" -- java -cp "$D8_JAR" com.android.tools.r8.D8 \
  --min-api 29 \
  --lib "$ANDROID_JAR" \
  --output "$BUILD/dex" \
  "${CLASS_FILES[@]}"

echo "[5/6] package + zipalign..."
python3 - "$BUILD/unaligned.apk" "$BUILD/dex/classes.dex" <<'PY'
import sys, zipfile
apk_path, dex_path = sys.argv[1], sys.argv[2]
with zipfile.ZipFile(apk_path, "a", compression=zipfile.ZIP_DEFLATED) as z:
    z.write(dex_path, "classes.dex")
PY
"$ZIPALIGN" -p -f 4 "$BUILD/unaligned.apk" "$BUILD/aligned.apk"

echo "[6/6] sign + verify..."
KEYSTORE="$DIR/brutalist-usage.jks"
KEYSTORE_PASS="${KEYSTORE_PASS:-brutalist-local-dev}"
if [ ! -f "$KEYSTORE" ]; then
  mise x "$JAVA_SPEC" -- keytool -genkeypair -v \
    -keystore "$KEYSTORE" \
    -storepass "$KEYSTORE_PASS" \
    -keypass "$KEYSTORE_PASS" \
    -alias brutalist \
    -keyalg RSA \
    -keysize 2048 \
    -validity 10000 \
    -dname "CN=BrutalistUsage, O=Brutalistacyber, C=BR"
fi

OUT_APK="$DIR/BrutalistUsage.apk"
mise x "$JAVA_SPEC" -- java -jar "$APKSIGNER_JAR" sign \
  --ks "$KEYSTORE" \
  --ks-pass "pass:$KEYSTORE_PASS" \
  --key-pass "pass:$KEYSTORE_PASS" \
  --ks-key-alias brutalist \
  --out "$OUT_APK" \
  "$BUILD/aligned.apk"

mise x "$JAVA_SPEC" -- java -jar "$APKSIGNER_JAR" verify --verbose "$OUT_APK"

mkdir -p /sdcard/Download
cp -f "$OUT_APK" /sdcard/Download/BrutalistUsage.apk
ls -lh "$OUT_APK" /sdcard/Download/BrutalistUsage.apk
