#!/usr/bin/env bash
set -euo pipefail
project=$(cd -- "$(dirname -- "$0")/.." && pwd)
sdk=${ANDROID_HOME:-${ANDROID_SDK_ROOT:-}}
if [[ -z "$sdk" ]]; then
    echo "ANDROID_HOME or ANDROID_SDK_ROOT must point to the Android SDK." >&2
    exit 2
fi
export ANDROID_API_LEVEL=37
export ANDROID_BUILD_TOOLS_VERSION=36.0.0
export ANDROID_BUILD_TOOLS=${ANDROID_BUILD_TOOLS:-"$sdk/build-tools/36.0.0"}

legacy_apk="$project/out/MotionFG-legacy.apk"
gradle_apk="$project/app/build/outputs/apk/debug/app-debug.apk"

bash "$project/build.sh" "$legacy_apk"
python3 "$project/tools/compare_build_parity.py" \
    --legacy-apk "$legacy_apk" \
    --gradle-apk "$gradle_apk" \
    --legacy-classes "$project/out/build/classes" \
    --gradle-classes "$project/app/build/intermediates/javac/debug/compileDebugJavaWithJavac/classes" \
    --java-sources "$project/app/java/dev/lsiwo/motionfg"
