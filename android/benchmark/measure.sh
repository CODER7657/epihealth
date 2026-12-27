#!/bin/bash
# Shows what the benchmarks can't: peak memory while the dial turns, and the size of the pictures.
# Usage: measure.sh memory <package>   or   measure.sh size <apk>
set -euo pipefail
adb="${ADB:-adb}"
serial="${SERIAL:-emulator-5554}"

fail() {
    echo "$1" >&2
    exit 1
}

phone() { MSYS_NO_PATHCONV=1 "$adb" -s "$serial" shell "$@" | tr -d '\r'; }

memory() {
    local app="$1" size width height y samples
    [ "$("$adb" -s "$serial" get-state 2>/dev/null)" = device ] || fail "No phone called $serial."
    phone pm path "$app" | grep -q package: || fail "$app is not installed."
    size=$(phone wm size | tail -1 | grep -oE '[0-9]+x[0-9]+')
    width=${size%x*} height=${size#*x} y=$((height * 72 / 100))
    phone am force-stop "$app"
    phone monkey -p "$app" -c android.intent.category.LAUNCHER 1 >/dev/null 2>&1
    sleep 6
    phone dumpsys gfxinfo "$app" reset >/dev/null
    samples=$(mktemp)
    for _ in 1 2 3 4 5 6; do
        phone input swipe $((width * 85 / 100)) "$y" $((width * 15 / 100)) "$y" 250
        phone dumpsys meminfo "$app" >>"$samples"
        phone input swipe $((width * 15 / 100)) "$y" $((width * 85 / 100)) "$y" 250
        phone dumpsys meminfo "$app" >>"$samples"
    done
    for row in "TOTAL PSS" "Native Heap" "Graphics"; do
        awk -v row="$row" '
            index($0, row ":") { sub(".*" row ": *", ""); if ($1 + 0 > most) most = $1 + 0 }
            END { printf "%-12s %6.1f MB at most\n", row, most / 1024 }' "$samples"
    done
    rm -f "$samples"
    phone dumpsys gfxinfo "$app" | grep -E 'Total frames|Janky frames:|percentile' | head -6
}

size() {
    [ -f "$1" ] || fail "There is no file $1."
    echo "app       $(($(wc -c <"$1") / 1024)) KB"
    unzip -l "$1" | awk '/assets\/day\/.*webp/ { all += $1; count++ } END { printf "pictures  %d KB in %d files\n", all / 1024, count }'
}

case "${1:-}" in
memory | size) [ $# = 2 ] || fail "Usage: measure.sh memory <package> | size <apk>" ;;
*) fail "Usage: measure.sh memory <package> | size <apk>" ;;
esac
"$1" "$2"
