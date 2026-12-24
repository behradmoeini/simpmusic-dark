#!/usr/bin/env bash
# Opens the built app in an iPhone simulator and follows a steps file.
# usage: run.sh <path to SimpMusic.app> <steps file> <output folder>
#
# Steps, one per line (# starts a comment). Positions are in points, as the element lists give them.
#   wait <seconds>
#   shot <name>                 a screenshot, <name>.png
#   tree <name>                 the screen's elements, <name>.json (needs idb)
#   tap <x> <y>                 (needs idb)
#   hold <x> <y> <seconds>      (needs idb)
#   swipe <x1> <y1> <x2> <y2>   (needs idb)
#   text <words>                types into the focused field (needs idb)
#   url <address>               opens a link in the simulator
#   launch | stop               starts or ends the app
#   alive                       notes whether the app is still running
# A step that fails is noted in steps.log and the run goes on; the run fails only when the app cannot
# be installed or started, or is found dead at the end.
set -u
app="$1"; steps="$2"; out="$3"
bundle="io.github.behradmoeini.listen"
mkdir -p "$out"
out=$(cd "$out" && pwd)
log="$out/steps.log"
note() { echo "$(date +%H:%M:%S) $*" | tee -a "$log"; }

test -d "$app" || { note "no app at $app"; exit 1; }

# The newest iPhone the runner has.
udid=$(xcrun simctl list devices available -j | python3 -c '
import json, sys
data = json.load(sys.stdin)["devices"]
best = None
for runtime, devices in data.items():
    if "iOS" not in runtime:
        continue
    version = tuple(int(p) for p in runtime.rsplit("iOS-", 1)[-1].split("-") if p.isdigit())
    for device in devices:
        name = device["name"]
        if not name.startswith("iPhone") or "SE" in name:
            continue
        rank = (version, "Pro Max" not in name, "Pro" in name, name)
        if best is None or rank > best[0]:
            best = (rank, device["udid"], name, runtime)
if best:
    print(best[1], best[2], best[3], sep="|")
')
test -n "$udid" || { note "no iPhone simulator on this runner"; xcrun simctl list devices available | tee -a "$log"; exit 1; }
note "device: ${udid#*|}"
udid="${udid%%|*}"

xcrun simctl boot "$udid" 2>>"$log" || true
xcrun simctl bootstatus "$udid" -b >>"$log" 2>&1
note "booted"

# Built without signing; the simulator wants at least an ad-hoc signature.
for framework in "$app"/Frameworks/*.framework; do
  [ -d "$framework" ] && codesign --force --sign - "$framework" >>"$log" 2>&1
done
codesign --force --sign - "$app" >>"$log" 2>&1 || note "ad-hoc signing failed (trying to install anyway)"

xcrun simctl install "$udid" "$app" >>"$log" 2>&1 || { note "install failed"; exit 1; }
note "installed"

idb="$HOME/idb-venv/bin/idb"
if [ -x "$idb" ] && "$idb" connect "$udid" >>"$log" 2>&1; then
  note "idb ready"
else
  idb=""
  note "idb not available: taps and element lists are skipped"
fi

running() { xcrun simctl spawn "$udid" launchctl list 2>/dev/null | grep -q "$bundle"; }
start() { xcrun simctl launch "$udid" "$bundle" >>"$log" 2>&1; }

start || { note "launch failed"; exit 1; }
note "launched"

need_idb() { [ -n "$idb" ] || { note "  skipped (no idb)"; return 1; }; }

# The steps come in on their own channel, so a tool that reads its input cannot swallow them.
set -f
while IFS= read -r line <&3 || [ -n "$line" ]; do
  line="${line%%#*}"
  set -- $line
  [ $# -eq 0 ] && continue
  command="$1"; shift
  note "> $command $*"
  case "$command" in
    wait) sleep "$1" ;;
    shot) xcrun simctl io "$udid" screenshot "$out/$1.png" >>"$log" 2>&1 || note "  screenshot failed" ;;
    tree) need_idb && { "$idb" ui describe-all --udid "$udid" > "$out/$1.json" 2>>"$log" || note "  element list failed"; } ;;
    tap) need_idb && { "$idb" ui tap --udid "$udid" "$1" "$2" >>"$log" 2>&1 || note "  tap failed"; } ;;
    hold) need_idb && { "$idb" ui tap --udid "$udid" --duration "$3" "$1" "$2" >>"$log" 2>&1 || note "  hold failed"; } ;;
    swipe) need_idb && { "$idb" ui swipe --udid "$udid" --duration 0.4 "$1" "$2" "$3" "$4" >>"$log" 2>&1 || note "  swipe failed"; } ;;
    text) need_idb && { "$idb" ui text --udid "$udid" "$*" >>"$log" 2>&1 || note "  typing failed"; } ;;
    url) xcrun simctl openurl "$udid" "$1" >>"$log" 2>&1 || note "  link failed" ;;
    launch) start || note "  launch failed" ;;
    stop) xcrun simctl terminate "$udid" "$bundle" >>"$log" 2>&1 || true ;;
    alive) if running; then note "  app is running"; else note "  APP IS NOT RUNNING"; fi ;;
    *) note "  unknown step" ;;
  esac
done 3< "$steps"
set +f

status=0
if running; then note "end: app is running"; else note "end: APP IS NOT RUNNING"; status=1; fi

# What the system and the app wrote, for reading afterwards.
xcrun simctl spawn "$udid" log show --last 30m --style compact \
  --predicate 'process == "SimpMusic"' 2>/dev/null | tail -n 6000 > "$out/system.log"
data=$(xcrun simctl get_app_container "$udid" "$bundle" data 2>/dev/null)
if [ -n "$data" ]; then
  (cd "$data" && find . -type f -size -3000k \( -name '*.log' -o -name '*.txt' \) | head -40) > "$out/app-files.txt"
  mkdir -p "$out/app-logs"
  (cd "$data" && find . -type f -size -3000k \( -name '*.log' -o -name '*.txt' \) | head -40 | while read -r file; do
    cp "$file" "$out/app-logs/$(echo "$file" | tr '/' '_')" 2>/dev/null
  done)
  (cd "$data" && find . -maxdepth 4 | head -300) > "$out/app-container.txt"
fi
mkdir -p "$out/crashes"
find "$HOME/Library/Logs/DiagnosticReports" -name '*SimpMusic*' -mmin -60 -exec cp {} "$out/crashes/" \; 2>/dev/null
ls "$out/crashes" | tee -a "$log"
exit $status
