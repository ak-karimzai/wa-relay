#!/usr/bin/env bash
# Builds dist/wa-relay.apk: the Go relay (as lib/arm64-v8a/libwarelay.so) plus the Java app.
#
# Usage: app/build.sh <keystore.jks> <key alias> <password file> [version code] [version name]
#
# Needs: Go, a JDK (javac), zip, and an Android SDK with build-tools and one platform.
#   ANDROID_HOME  SDK folder (default: $HOME/Android/Sdk)
#   BUILD_TOOLS   build-tools version (default: 35.0.0)
#   PLATFORM      platform to compile against (default: android-36)
set -euo pipefail

if [ $# -lt 3 ]; then
  sed -n '2,9p' "$0"
  exit 1
fi
KS=$1 ALIAS=$2 PWFILE=$3 VCODE=${4:-3} VNAME=${5:-1.2}
APP=$(cd "$(dirname "$0")" && pwd)
ROOT=$(cd "$APP/.." && pwd)
SDK=${ANDROID_HOME:-$HOME/Android/Sdk}
BT=$SDK/build-tools/${BUILD_TOOLS:-35.0.0}
JAR=$SDK/platforms/${PLATFORM:-android-36}/android.jar
OUT=$APP/build
APK=$ROOT/dist/wa-relay.apk
rm -rf "$OUT" && mkdir -p "$OUT"/{res,gen,classes,dex,lib/arm64-v8a} "$ROOT/dist"

echo "== relay (Go, arm64)"
(cd "$ROOT/relay" && CGO_ENABLED=0 GOOS=linux GOARCH=arm64 \
  go build -trimpath -ldflags="-s -w" -o "$OUT/lib/arm64-v8a/libwarelay.so" .)

echo "== resources"
"$BT/aapt2" compile --dir "$APP/res" -o "$OUT/res/compiled.zip"
"$BT/aapt2" link -I "$JAR" --manifest "$APP/AndroidManifest.xml" \
  --min-sdk-version 26 --target-sdk-version 31 --version-code "$VCODE" --version-name "$VNAME" \
  --java "$OUT/gen" -o "$OUT/app-unsigned.apk" "$OUT/res/compiled.zip"

echo "== java"
javac -encoding UTF-8 -source 8 -target 8 -bootclasspath "$JAR:$BT/core-lambda-stubs.jar" -Xlint:-options \
  -d "$OUT/classes" "$OUT/gen/app/warelay/R.java" "$APP"/src/app/warelay/*.java
"$BT/d8" --release --min-api 26 --lib "$JAR" --output "$OUT/dex" $(find "$OUT/classes" -name '*.class')

echo "== package and sign"
(cd "$OUT/dex" && zip -q "$OUT/app-unsigned.apk" classes.dex)
(cd "$OUT" && zip -q "$OUT/app-unsigned.apk" lib/arm64-v8a/libwarelay.so)
"$BT/zipalign" -f -p 4 "$OUT/app-unsigned.apk" "$OUT/app-aligned.apk"
"$BT/apksigner" sign --ks "$KS" --ks-key-alias "$ALIAS" --ks-pass "file:$PWFILE" \
  --out "$APK" "$OUT/app-aligned.apk"
"$BT/apksigner" verify "$APK"
ls -la "$APK"
