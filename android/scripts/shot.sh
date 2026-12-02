#!/usr/bin/env bash
# Start an activity on the shared emulator and screenshot it, one caller at a time.
#   android/scripts/shot.sh out.png -n app.spotlessmusic.android.lib/app.spotless.gallery.LibActivity -e page home
# Everything after the file name goes to `am start -S -W`. SHOT_WAIT (seconds, default 2) is the
# settle time before the capture; SERIAL the emulator (default emulator-5580).
set -euo pipefail
out="$1"; shift
serial="${SERIAL:-emulator-5580}"
lock="${TMPDIR:-/tmp}/spotless-shot.lock"
until mkdir "$lock" 2>/dev/null; do
  # A holder that died leaves the lock behind: take it over after a minute.
  if [ -n "$(find "$lock" -maxdepth 0 -mmin +1 2>/dev/null)" ]; then rmdir "$lock" 2>/dev/null || true; fi
  sleep 0.5
done
trap 'rmdir "$lock" 2>/dev/null || true' EXIT
adb -s "$serial" shell am start -S -W "$@" >/dev/null
sleep "${SHOT_WAIT:-2}"
adb -s "$serial" exec-out screencap -p > "$out"
