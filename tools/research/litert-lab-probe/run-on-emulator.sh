#!/usr/bin/env bash
set -euo pipefail
serial=${1:?Usage: run-on-emulator.sh emulator-PORT [probe.apk]}
[[ "$serial" =~ ^emulator-[0-9]+$ ]] || { echo "Only a named local Android emulator is accepted" >&2; exit 64; }
apk=${2:-build/outputs/apk/debug/MotionFG-LiteRT-Lab-Probe-debug.apk}
test -r "$apk"
[[ "$(adb -s "$serial" shell getprop ro.kernel.qemu | tr -d '\r')" = 1 ]] || { echo "Not a software test device" >&2; exit 64; }
adb -s "$serial" install -r "$apk"
report=$(mktemp)
trap 'rm -f "$report"' EXIT
adb -s "$serial" shell am instrument -w -r dev.lsiwo.motionfg.research.probe/dev.lsiwo.motionfg.research.ProbeInstrumentation | tr -d '\r' | tee "$report"
grep -Fxq 'MFM1_CPU_PARITY_PASS' "$report"
grep -Fxq 'INSTRUMENTATION_CODE: -1' "$report"
for batch in 1 32 256; do grep -Eq "^${batch},[^,]+(,[0-9]+){8}$" "$report"; done
