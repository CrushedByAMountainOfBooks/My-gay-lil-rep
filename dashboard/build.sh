#!/usr/bin/env bash
# Builds PS5-elfs.apk with the plain Android SDK tools (no Gradle).
# Needs: ANDROID_HOME with platforms;android-$API and build-tools;$BT, plus a JDK.
# Signing: KEYSTORE_B64 + KEYSTORE_PASS (GitHub secrets) for releases. Without them a throwaway
# key is made, which is fine for test builds but can't update a release install.
set -euo pipefail
cd "$(dirname "$0")"

API="${API:-34}"
BT="${BT:-34.0.0}"
VERSION_CODE="${VERSION_CODE:-1}"
VERSION_NAME="${VERSION_NAME:-0.0.$VERSION_CODE-dev}"

JAR="$ANDROID_HOME/platforms/android-$API/android.jar"
TOOLS="$ANDROID_HOME/build-tools/$BT"
for f in "$JAR" "$TOOLS/aapt2" "$TOOLS/d8" "$TOOLS/zipalign" "$TOOLS/apksigner"; do
  [ -e "$f" ] || { echo "missing: $f" >&2; exit 1; }
done

rm -rf build && mkdir -p build/classes build/dex

echo "== resources"
"$TOOLS/aapt2" compile --dir res -o build/res.zip
"$TOOLS/aapt2" link -o build/unsigned.apk -I "$JAR" \
  --manifest AndroidManifest.xml -A assets \
  --version-code "$VERSION_CODE" --version-name "$VERSION_NAME" \
  build/res.zip

echo "== java"
javac -source 8 -target 8 -encoding UTF-8 \
  -bootclasspath "$JAR" -classpath "$JAR" -Xlint:-options \
  -d build/classes $(find src -name '*.java')

echo "== dex"
"$TOOLS/d8" --release --min-api 26 --lib "$JAR" --output build/dex $(find build/classes -name '*.class')
(cd build/dex && zip -q -X ../unsigned.apk classes.dex)

echo "== sign"
KS=build/signing.keystore
if [ -n "${KEYSTORE_B64:-}" ] && [ -n "${KEYSTORE_PASS:-}" ]; then
  echo "$KEYSTORE_B64" | base64 -d > "$KS"
  PASS="$KEYSTORE_PASS"
  echo "signing with the release key"
else
  [ "${REQUIRE_RELEASE_KEY:-}" = "1" ] && { echo "Release builds need the KEYSTORE_B64 and KEYSTORE_PASS secrets (see README)." >&2; exit 1; }
  PASS=throwaway
  keytool -genkeypair -keystore "$KS" -storetype PKCS12 -alias ps5elfs -keyalg RSA -keysize 2048 -validity 30 \
    -storepass "$PASS" -keypass "$PASS" -dname "CN=PS5 elfs test build" > /dev/null 2>&1
  echo "signing with a throwaway test key"
fi
ALIAS=$(keytool -list -keystore "$KS" -storepass "$PASS" 2>/dev/null | awk -F, '/PrivateKeyEntry/{print $1; exit}')
"$TOOLS/zipalign" -f -p 4 build/unsigned.apk build/aligned.apk
"$TOOLS/apksigner" sign --ks "$KS" --ks-key-alias "$ALIAS" \
  --ks-pass "pass:$PASS" --key-pass "pass:$PASS" \
  --out build/PS5-elfs.apk build/aligned.apk
rm -f "$KS"
"$TOOLS/apksigner" verify --print-certs build/PS5-elfs.apk | head -2
"$TOOLS/aapt2" dump badging build/PS5-elfs.apk | head -1
ls -l build/PS5-elfs.apk
