#!/usr/bin/env bash
set -euo pipefail

project=$(cd -- "$(dirname -- "$0")" && pwd)
absolute_path() {
    case "$1" in
        /*) printf '%s\n' "$1" ;;
        *) printf '%s/%s\n' "$PWD" "$1" ;;
    esac
}

sdk=${ANDROID_HOME:-${ANDROID_SDK_ROOT:-}}
android_api=${ANDROID_API_LEVEL:-37}
if [[ -z "$sdk" ]]; then
    printf '%s\n' 'ANDROID_HOME or ANDROID_SDK_ROOT must point to the Android SDK.' >&2
    exit 1
fi
build_tools_version=${ANDROID_BUILD_TOOLS_VERSION:-36.0.0}
if [[ -n ${ANDROID_JAR:-} ]]; then
    android_jar=$ANDROID_JAR
else
    if ! command -v python3 >/dev/null; then
        printf '%s\n' 'Python 3 is required to resolve the installed Android SDK platform.' >&2
        exit 1
    fi
    android_jar=$(python3 "$project/tools/resolve_android_platform.py" "$sdk" "$android_api")
fi
tools=${ANDROID_BUILD_TOOLS:-"${sdk}/build-tools/${build_tools_version}"}
output=${1:-"$project/out/MotionFG-Android.apk"}
build="$project/out/build"
log="$project/out/build.log"
mkdir -p "$project/out"
# Keep the full compiler output and intermediate files so failures can be diagnosed.
exec 3>&1 4>&2
exec >"$log" 2>&1
signed=
cleanup() {
    local status=$1
    if [[ -n "$signed" ]]; then rm -f -- "$signed"; fi
    printf 'Build log: %s\n' "$log" >&3
    cat "$log" >&3
    if (( status != 0 )); then
        printf 'Build failed (exit %s). Intermediate files, if created, are in %s\n' "$status" "$build" >&4
    fi
}
trap 'cleanup $?' EXIT

system_modules_jar="$(dirname -- "$android_jar")/core-for-system-modules.jar"
if [[ ! -f "$android_jar" || ! -f "$system_modules_jar" || ! -x "$tools/aapt2" || ! -x "$tools/d8" ||
      ! -x "$tools/zipalign" || ! -x "$tools/apksigner" ]]; then
    printf '%s\n' 'Install Android SDK Platform 37 (including core-for-system-modules.jar) and Build Tools 36.0.0, then set ANDROID_HOME.' >&2
    exit 1
fi
for command in java zip; do
    if ! command -v "$command" >/dev/null; then
        printf 'Missing build command: %s\n' "$command" >&2
        exit 1
    fi
done
if [[ -n ${ECJ_JAR:-} && ! -f "$ECJ_JAR" ]]; then
    printf '%s\n' 'ECJ_JAR does not point to a compiler JAR.' >&2
    exit 1
fi
# javac, jmod, and jlink from a full JDK are required to prepare the Android
# --system image even when ECJ is selected for the application-source compile.
if ! command -v javac >/dev/null; then
    printf '%s\n' 'Install a full JDK 17 or newer and add javac, jmod, and jlink to PATH.' >&2
    exit 1
fi

signing_key=${MOTION_FG_KEYSTORE:-"$project/out/signing/motionfg-local.p12"}
key_alias=${MOTION_FG_KEY_ALIAS:-motionfg}
if [[ -n ${MOTION_FG_KEYSTORE:-} && ! -f "$signing_key" ]]; then
    printf '%s\n' 'MOTION_FG_KEYSTORE does not point to an existing signing key.' >&2
    exit 1
fi
output=$(absolute_path "$output")
android_jar=$(absolute_path "$android_jar")
tools=$(absolute_path "$tools")
signing_key=$(absolute_path "$signing_key")
if [[ -n ${ECJ_JAR:-} ]]; then ECJ_JAR=$(absolute_path "$ECJ_JAR"); fi
export MOTION_FG_STORE_PASS=${MOTION_FG_STORE_PASS:-android}
export MOTION_FG_KEY_PASS=${MOTION_FG_KEY_PASS:-$MOTION_FG_STORE_PASS}

rm -rf -- "$build"
mkdir -p "$build/gen" "$build/classes" "$build/dex"
mkdir -p "$(dirname -- "$output")"

"$tools/aapt2" compile --dir "$project/app/res" -o "$build/compiled.zip"
# The manifest package/version/SDK values are owned by Gradle in the migrated
# project. Recreate those values in a temporary manifest for the legacy parity build.
application_id=$(sed -nE 's/^[[:space:]]*applicationId[[:space:]]*=[[:space:]]*"([^"]+)"[[:space:]]*$/\1/p' "$project/app/build.gradle.kts" | head -n1)
namespace=$(sed -nE 's/^[[:space:]]*namespace[[:space:]]*=[[:space:]]*"([^"]+)"[[:space:]]*$/\1/p' "$project/app/build.gradle.kts" | head -n1)
debug_suffix=$(sed -nE 's/^[[:space:]]*applicationIdSuffix[[:space:]]*=[[:space:]]*"([^"]*)"[[:space:]]*$/\1/p' "$project/app/build.gradle.kts" | head -n1)
if [[ -z "$application_id" || -z "$namespace" ]]; then
    printf '%s\n' 'Cannot read applicationId/namespace from app/build.gradle.kts.' >&2
    exit 1
fi
package_name="${application_id}${debug_suffix}"
python3 - "$project/app/AndroidManifest.xml" "$build/AndroidManifest.xml" "$package_name" <<'PYMANIFEST'
import re
import sys
from pathlib import Path

source = Path(sys.argv[1]).read_text(encoding="utf-8")
package_name = sys.argv[3]
match = re.search(r"<manifest\b[^>]*>", source, flags=re.DOTALL)
if not match:
    raise SystemExit("Cannot locate the manifest root element")
opening = match.group(0)
if re.search(r"\bpackage=", opening):
    raise SystemExit("Source manifest must not define package; use Gradle namespace")
opening = opening[:-1] + f' package="{package_name}">'
source = source[:match.start()] + opening + source[match.end():]
Path(sys.argv[2]).write_text(source, encoding="utf-8")
PYMANIFEST

# Keep the legacy parity APK's package metadata in lockstep with the Gradle source of truth.
version_code=$(sed -nE 's/^[[:space:]]*versionCode[[:space:]]*=[[:space:]]*([1-9][0-9]*)[[:space:]]*$/\1/p' "$project/app/build.gradle.kts" | head -n1)
version_name=$(sed -nE 's/^[[:space:]]*versionName[[:space:]]*=[[:space:]]*"([^"]+)"[[:space:]]*$/\1/p' "$project/app/build.gradle.kts" | head -n1)
if [[ -z "$version_code" || -z "$version_name" ]]; then
    printf '%s\n' 'Cannot read versionCode/versionName from app/build.gradle.kts.' >&2
    exit 1
fi

"$tools/aapt2" link -I "$android_jar" --manifest "$build/AndroidManifest.xml" \
    --java "$build/gen" --custom-package "$namespace" -A "$project/app/assets" \
    --min-sdk-version 34 --target-sdk-version 35 \
    --version-code "$version_code" --version-name "$version_name" \
    -o "$build/resources.apk" "$build/compiled.zip"

{
    cd "$project"
    find app/java legacy/java "$build/gen" -name '*.java' | LC_ALL=C sort |
        while IFS= read -r source; do printf '"%s"\n' "$source"; done
} > "$build/sources"
cd "$project"
jdk_image="$build/android-jdk-image"
python3 "$project/tools/build_android_jdk_image.py" \
    --system-modules-jar "$system_modules_jar" \
    --javac "$(command -v javac)" \
    --output "$jdk_image"
if [[ -n ${ECJ_JAR:-} ]]; then
    java -jar "$ECJ_JAR" -11 -encoding UTF-8 -proc:none -nowarn \
        --system "$jdk_image" -classpath "$android_jar" \
        -d "$build/classes" @"$build/sources"
else
    javac -source 11 -target 11 --system "$jdk_image" \
        -classpath "$android_jar" -encoding UTF-8 -proc:none \
        -d "$build/classes" @"$build/sources"
fi

(cd "$build/classes" && zip -qr "$build/java.jar" .)
"$tools/d8" --release --min-api 34 --lib "$android_jar" --output "$build/dex" "$build/java.jar"
(
    cd "$build/dex"
    zip -q "$build/resources.apk" classes*.dex
)
"$tools/zipalign" 4 "$build/resources.apk" "$build/aligned.apk"

if [[ ! -f "$signing_key" ]]; then
    if [[ -z ${MOTION_FG_KEYSTORE:-} ]]; then mkdir -p "$(dirname -- "$signing_key")"; fi
    (
        umask 077
        keytool -genkeypair -noprompt -storetype PKCS12 -keystore "$signing_key" \
            -storepass:env MOTION_FG_STORE_PASS -alias "$key_alias" -keyalg RSA -keysize 2048 \
            -validity 10000 -dname 'CN=Motion FG Local Build'
    )
fi
signed=$(mktemp "$(dirname -- "$output")/.motionfg-XXXXXX.apk")
"$tools/apksigner" sign --ks "$signing_key" --ks-key-alias "$key_alias" \
    --ks-pass env:MOTION_FG_STORE_PASS --key-pass env:MOTION_FG_KEY_PASS \
    --debuggable-apk-permitted false --v4-signing-enabled false --out "$signed" "$build/aligned.apk"
"$tools/apksigner" verify "$signed"
chmod 644 "$signed"
mv -f -- "$signed" "$output"
printf '\nAPK created: %s\n' "$output"
printf 'Intermediate files: %s\n' "$build"
