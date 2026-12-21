#!/usr/bin/env bash
set -euo pipefail
project=$(cd -- "$(dirname -- "$0")/.." && pwd)
sdk=${ANDROID_HOME:?ANDROID_HOME is required}
bt="$sdk/build-tools/36.0.0"
android_jar=$(python3 "$project/tools/resolve_android_platform.py" "$sdk" 37)
out=${1:?Set the output APK path}
mkdir -p "$(dirname -- "$out")"
stage=$(mktemp -d)
trap 'rm -rf -- "$stage"' EXIT
mkdir "$stage/classes" "$stage/dex"
src="$project/tools/ci-ui-probe"
javac -encoding UTF-8 -source 11 -target 11 -classpath "$android_jar" \
  -d "$stage/classes" "$src/HierarchyInstrumentation.java"
(cd "$stage/classes" && zip -qr "$stage/probe.jar" .)
"$bt/d8" --release --min-api 34 --lib "$android_jar" --output "$stage/dex" "$stage/probe.jar"
"$bt/aapt2" link -I "$android_jar" --manifest "$src/AndroidManifest.xml" -o "$stage/probe.apk"
(cd "$stage/dex" && zip -q "$stage/probe.apk" classes.dex)
"$bt/zipalign" 4 "$stage/probe.apk" "$stage/aligned.apk"
keytool -genkeypair -noprompt -storetype PKCS12 -keystore "$stage/ci.p12" \
  -storepass android -keypass android -alias ci -keyalg RSA -keysize 2048 \
  -validity 10 -dname 'CN=MotionFG Disposable UI Probe'
"$bt/apksigner" sign --ks "$stage/ci.p12" --ks-key-alias ci --ks-pass pass:android \
  --out "$out" "$stage/aligned.apk"
"$bt/apksigner" verify "$out"
