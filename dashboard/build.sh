#!/usr/bin/env bash
# Builds PS5-Dashboard.apk with the plain Android SDK tools (no Gradle).
# Needs: ANDROID_HOME with platforms;android-$API and build-tools;$BT, plus a JDK.
set -euo pipefail
cd "$(dirname "$0")"

API="${API:-34}"
BT="${BT:-34.0.0}"
VERSION_CODE="${VERSION_CODE:-1}"
VERSION_NAME="${VERSION_NAME:-1.0.$VERSION_CODE}"
KS_PASS="${KS_PASS:-ps5dashboard}"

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
"$TOOLS/zipalign" -f -p 4 build/unsigned.apk build/aligned.apk
"$TOOLS/apksigner" sign --ks signing.keystore --ks-key-alias dash \
  --ks-pass "pass:$KS_PASS" --key-pass "pass:$KS_PASS" \
  --out build/PS5-Dashboard.apk build/aligned.apk
"$TOOLS/apksigner" verify --print-certs build/PS5-Dashboard.apk | head -3
"$TOOLS/aapt2" dump badging build/PS5-Dashboard.apk | head -4
ls -l build/PS5-Dashboard.apk
