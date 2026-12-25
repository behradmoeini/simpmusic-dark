#!/usr/bin/env bash
# Opens the built app in an iPhone simulator and follows a steps file.
# usage: run.sh <path to SimpMusic.app> <steps file> <output folder>
#
# Steps, one per line (# starts a comment). Positions are in points, as "labels" gives them.
#   wait <seconds>
#   shot <name>                 a screenshot, <name>.png
#   labels <name>               every label on screen with the middle of its frame, <name>.txt
#   tree <name>                 the whole element tree, <name>.txt
#   tap <x> <y>
#   taptext <label>             taps the element with exactly this label (also in a system prompt)
#   tapcontains <words>         the same, for a label that contains the words
#   hold <x> <y> <seconds>
#   swipe <x1> <y1> <x2> <y2>
#   text <words> | enter        types into the focused field
#   home | activate | launch | stop
#   closeplayer                 closes the full player if it is open
#   skiptips                    taps through the first-run tips that cover the screen
#   alive                       notes whether the app is still running
# The steps are carried out by Apple's own UI test runner (driver/), which needs no outside tool.
# After them the app is closed and opened again from outside, and after-reopen.txt (if there is one)
# is followed on the reopened app.
# A step that fails is noted in driver.log and the run goes on; the run fails only when the app cannot
# be installed, the driver cannot be built, or the app is found dead at the end.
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
import json, re, sys
data = json.load(sys.stdin)["devices"]
best = None
for runtime, devices in data.items():
    if "iOS" not in runtime:
        continue
    version = tuple(int(p) for p in runtime.rsplit("iOS-", 1)[-1].split("-") if p.isdigit())
    for device in devices:
        name = device["name"]
        # An ordinary one-screen phone: "iPhone 17" or "iPhone 17 Pro".
        match = re.fullmatch(r"iPhone (\d+)( Pro)?", name)
        if not match:
            continue
        rank = (version, int(match.group(1)), match.group(2) is None)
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

project=".github/ios-check/driver/Driver.xcodeproj"
test -d "$project" || { note "no driver project (xcodegen did not run)"; exit 1; }

# One pass of the driver over a steps file. A playing app never goes quiet, and the test runner can
# then wait for it without end, so each pass gets a time limit and is stopped when it runs out.
drive() { # <steps file> <log name> <minutes> <attach: 0 opens the app anew, 1 joins the running one> <xcodebuild action>
  TEST_RUNNER_STEPS_FILE="$1" TEST_RUNNER_OUT_DIR="$out" TEST_RUNNER_ATTACH="$4" \
    xcodebuild "$5" -project "$project" -scheme Driver -destination "id=$udid" \
      -derivedDataPath build/ios-driver > "$out/$2-build.log" 2>&1 &
  local pid=$! left=$(( $3 * 6 ))
  while kill -0 "$pid" 2>/dev/null && [ "$left" -gt 0 ]; do sleep 10; left=$(( left - 1 )); done
  if kill -0 "$pid" 2>/dev/null; then
    note "$2: STOPPED after $3 minutes"
    xcrun simctl io "$udid" screenshot "$out/$2-when-stopped.png" >/dev/null 2>&1
    kill "$pid" 2>/dev/null; sleep 5; kill -9 "$pid" 2>/dev/null
  fi
  wait "$pid" 2>/dev/null
  note "$2: finished"
}

steps_path="$(cd "$(dirname "$steps")" && pwd)/$(basename "$steps")"
note "driving the app"
drive "$steps_path" driver 14 0 test
test -f "$out/driver.log" || { note "the driver never started"; tail -n 60 "$out/driver-build.log"; exit 1; }
cat "$out/driver.log"

# The driver's own last line says whether the app was still there after the last step.
status=0
grep -q "end: app is running" "$out/driver.log" || { note "THE STEPS DID NOT REACH THEIR END"; status=1; }

# Closing and reopening, done from outside so that it does not depend on the test runner.
note "closing and reopening the app"
xcrun simctl terminate "$udid" "$bundle" >>"$log" 2>&1
sleep 3
xcrun simctl launch "$udid" "$bundle" >>"$log" 2>&1 || { note "THE APP DID NOT REOPEN"; status=1; }
sleep 25
xcrun simctl io "$udid" screenshot "$out/reopened-1.png" >/dev/null 2>&1
sleep 10
xcrun simctl io "$udid" screenshot "$out/reopened-2.png" >/dev/null 2>&1
if xcrun simctl spawn "$udid" launchctl list 2>/dev/null | grep -q "$bundle"; then
  note "reopened: app is running"
else
  note "reopened: APP IS NOT RUNNING"; status=1
fi
after="$(dirname "$steps_path")/after-reopen.txt"
if [ -f "$after" ]; then
  mv "$out/driver.log" "$out/driver-first.log"
  drive "$after" reopened 5 1 test-without-building
  [ -f "$out/driver.log" ] && mv "$out/driver.log" "$out/reopened.log" && cat "$out/reopened.log"
  mv "$out/driver-first.log" "$out/driver.log"
fi

# What the system and the app wrote, for reading afterwards.
xcrun simctl spawn "$udid" log show --last 30m --style compact \
  --predicate 'process == "SimpMusic"' 2>/dev/null | tail -n 6000 > "$out/system.log"
data=$(xcrun simctl get_app_container "$udid" "$bundle" data 2>/dev/null)
if [ -n "$data" ]; then
  (cd "$data" && find . -type f -size -3000k \( -name '*.log' -o -name '*.txt' \) | head -40) > "$out/app-files.txt"
  mkdir -p "$out/app-logs"
  (cd "$data" && find . -type f -size -3000k \( -name '*.log' -o -name '*.txt' \) | head -40 | while read -r file; do
    cp "$file" "$out/app-logs/$(echo "${file#./}" | tr '/ ' '__')" 2>/dev/null
  done)
  (cd "$data" && find . -maxdepth 4 | head -300) > "$out/app-container.txt"
fi
mkdir -p "$out/crashes"
find "$HOME/Library/Logs/DiagnosticReports" -name '*SimpMusic*' -mmin -60 -exec cp {} "$out/crashes/" \; 2>/dev/null
ls "$out/crashes" | tee -a "$log"
exit $status
