#!/usr/bin/env bash
# Copies the generated test media onto a running emulator and has Android index it.
#
#   tools/test-media/seed-emulator.sh [-s emulator-5554]            # push test-media/out/* to /sdcard and scan
#   tools/test-media/seed-emulator.sh [-s emulator-5554] --remove   # delete exactly those files again and rescan
#   tools/test-media/seed-emulator.sh [-s emulator-5554] --record 3 # also record 3 short screen videos on the device
#
# Make the media first (macOS):
#                       swift tools/test-media/make_videos.swift test-media/out
# On Windows there is no Swift: --record makes silent videos on the emulator itself with
# screenrecord (no audio track, so they don't exercise the mute button). --remove deletes them too.
#
# Windows: run it from Git Bash.
set -euo pipefail
REPO="$(cd "$(dirname "$0")/../.." && pwd)"
cd "$REPO"
source tools/common.sh
# Git Bash would otherwise rewrite /sdcard/... arguments into Windows paths.
export MSYS_NO_PATHCONV=1

OUT="$REPO/test-media/out"
ADB=("$ANDROID_HOME/platform-tools/adb")
if [[ "${1:-}" == "-s" ]]; then ADB+=(-s "$2"); shift 2; fi
MODE="${1:-}"
RECORDED=/sdcard/DCIM/Camera/Recorded
[[ -d "$OUT" ]] || die "no test media in $OUT (run swift tools/test-media/make_videos.swift test-media/out first)"
"${ADB[@]}" get-state >/dev/null

cd "$OUT"
if [[ "$MODE" == "--remove" ]]; then
    find . -type f | sed 's#^\./##' | while read -r f; do "${ADB[@]}" shell rm -f "\"/sdcard/$f\"" </dev/null; done
    "${ADB[@]}" shell rm -rf "$RECORDED" </dev/null
else
    find . -type f | sed 's#^\./##' | while read -r f; do
        "${ADB[@]}" shell mkdir -p "\"/sdcard/$(dirname "$f")\"" </dev/null
        "${ADB[@]}" push -q -a "$f" "/sdcard/$f" </dev/null  # -a keeps file times
    done
    if [[ "$MODE" == "--record" ]]; then
        "${ADB[@]}" shell mkdir -p "$RECORDED" </dev/null
        for i in $(seq 1 "${2:-3}"); do
            say "Recording video $i (4 s)"
            "${ADB[@]}" shell screenrecord --time-limit 4 --size 720x1280 "$RECORDED/screen-$i.mp4" </dev/null
        done
    fi
fi
# Ask MediaStore to rescan shared storage so the app sees the change at once.
"${ADB[@]}" shell content call --uri content://media/ --method scan_volume --arg external_primary >/dev/null
echo "done: $(find . -type f | wc -l | tr -d ' ') files ${MODE:+($MODE)}"
