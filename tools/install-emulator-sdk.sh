#!/usr/bin/env bash
# Research emulator bootstrap only; never retry the GPU or UI test itself.
set -euo pipefail
log_dir=${1:?SDK attempt log directory required}
mkdir -p "$log_dir"
for attempt in 1 2 3; do
    echo "Android emulator SDK install: attempt $attempt/3"
    if sdkmanager "emulator" "platform-tools" "system-images;android-34;google_apis;x86_64" 2>&1 | tee "$log_dir/sdk-attempt-$attempt.log"; then
        exit 0
    else
        status=$?
    fi
    if [[ $attempt == 3 ]]; then
        echo "Android emulator SDK installation failed after three attempts" >&2
        exit "$status"
    fi
    sleep $((attempt * 5))
done
