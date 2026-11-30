#!/usr/bin/env bash
# Runs Gradle with at most two builds at once across every worktree of this repo (five tracks
# build in parallel on a 16 GB Mac). Waits for a free slot, then runs ./gradlew with your args.
#
#   tools/gw.sh :app:compileDebugKotlin
#   tools/gw.sh :app:testDebugUnitTest
#
# Output goes to the terminal; redirect it to a file yourself, never pipe it (the daemon keeps a
# pipe open and the command hangs).

set -uo pipefail
cd "$(dirname "$0")/.."
export JAVA_HOME="${JAVA_HOME:-/Applications/Android Studio.app/Contents/jbr/Contents/Home}"

slot=""
while [[ -z "$slot" ]]; do
    for n in 1 2; do
        d="/tmp/video-gradle-slot-$n"
        if mkdir "$d" 2>/dev/null; then
            echo $$ > "$d/pid"; slot="$d"; break
        fi
        # A slot whose owner died is free again.
        pid=$(cat "$d/pid" 2>/dev/null || echo "")
        if [[ -n "$pid" ]] && ! kill -0 "$pid" 2>/dev/null; then rm -rf "$d"; fi
    done
    [[ -z "$slot" ]] && sleep 5
done
trap 'rm -rf "$slot"' EXIT

./gradlew "$@" --console=plain -q
