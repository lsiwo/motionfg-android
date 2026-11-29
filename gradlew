#!/usr/bin/env sh
set -eu
APP_HOME=$(CDPATH= cd -- "$(dirname -- "$0")" && pwd)
WRAPPER_JAR="$APP_HOME/gradle/wrapper/gradle-wrapper.jar"
WRAPPER_URL="https://raw.githubusercontent.com/gradle/gradle/v9.6.0/gradle/wrapper/gradle-wrapper.jar"
WRAPPER_SHA256="497c8c2a7e5031f6aa847f88104aa80a93532ec32ee17bdb8d1d2f67a194a9c7"

if [ ! -f "$WRAPPER_JAR" ]; then
    if ! command -v curl >/dev/null 2>&1 && ! command -v wget >/dev/null 2>&1; then
        echo "Motion FG: install curl or wget to download the pinned Gradle wrapper." >&2
        exit 1
    fi
    TMP_JAR="$WRAPPER_JAR.tmp.$$"
    trap 'rm -f "$TMP_JAR"' EXIT HUP INT TERM
    if command -v curl >/dev/null 2>&1; then
        curl -fsSL --retry 3 --connect-timeout 15 "$WRAPPER_URL" -o "$TMP_JAR"
    else
        wget -q "$WRAPPER_URL" -O "$TMP_JAR"
    fi
    mv "$TMP_JAR" "$WRAPPER_JAR"
    trap - EXIT HUP INT TERM
fi

if command -v sha256sum >/dev/null 2>&1; then
    ACTUAL=$(sha256sum "$WRAPPER_JAR" | awk '{print $1}')
elif command -v shasum >/dev/null 2>&1; then
    ACTUAL=$(shasum -a 256 "$WRAPPER_JAR" | awk '{print $1}')
else
    echo "Motion FG: sha256sum or shasum is required to verify the Gradle wrapper." >&2
    exit 1
fi
if [ "$ACTUAL" != "$WRAPPER_SHA256" ]; then
    echo "Motion FG: Gradle wrapper SHA-256 mismatch; refusing to run." >&2
    echo "Expected: $WRAPPER_SHA256" >&2
    echo "Actual:   $ACTUAL" >&2
    exit 1
fi

exec java ${JAVA_OPTS:-} ${GRADLE_OPTS:-} \
    -Dorg.gradle.appname=gradlew \
    -classpath "$WRAPPER_JAR" \
    org.gradle.wrapper.GradleWrapperMain "$@"
