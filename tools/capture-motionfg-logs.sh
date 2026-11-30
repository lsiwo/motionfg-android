#!/usr/bin/env bash
set -euo pipefail

SERIAL=""
OUTPUT_DIR="logs"
while [[ $# -gt 0 ]]; do
  case "$1" in
    --serial) SERIAL="${2:?Missing device serial}"; shift 2 ;;
    --output) OUTPUT_DIR="${2:?Missing output directory}"; shift 2 ;;
    -h|--help)
      echo "Usage: $0 [--serial DEVICE_SERIAL] [--output DIRECTORY]"
      exit 0
      ;;
    *) echo "Unknown argument: $1" >&2; exit 2 ;;
  esac
done

command -v adb >/dev/null 2>&1 || {
  echo "adb was not found. Install Android Platform Tools and add adb to PATH." >&2
  exit 1
}
mkdir -p "$OUTPUT_DIR"
STAMP="$(date +%Y%m%d-%H%M%S)"
LOG_PATH="$OUTPUT_DIR/motionfg-$STAMP.log"

echo "Capturing Motion FG Logcat messages to: $LOG_PATH"
echo "Reproduce the issue, then press Ctrl+C to stop."
echo "Only the MotionFG tag is collected; screen pixels are not logged."

if [[ -n "$SERIAL" ]]; then
  adb -s "$SERIAL" logcat -v threadtime -s MotionFG:V | tee "$LOG_PATH"
else
  adb logcat -v threadtime -s MotionFG:V | tee "$LOG_PATH"
fi
