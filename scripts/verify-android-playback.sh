#!/usr/bin/env bash
# The Android playback layer on an emulator, live and unmocked (real core, real network):
#   1. a song plays through the real client and its position advances;
#   2. HOME: it keeps advancing in the background (30 s);
#   3. media keys (pause / play / next) reach the core;
#   4. `dumpsys media_session` shows the title, the artist and the state;
#   5. the task swiped away: the sound carries on, and the notification pauses it.
# Uses the debug build of the app itself (MainActivity with its launch arguments) and the
# `traceAudio` POS lines (logcat tag SpotlessAudio), like scripts/verify-ios-audio.sh.
#
#   ANDROID_SERIAL=emulator-5590 scripts/verify-android-playback.sh [videoId | podcast feed URL]
# A feed needs no YouTube, which refuses to play anything to most CI machines.
# Needs: ANDROID_HOME, a booted emulator, and the debug APK built (cd android && ./gradlew :app:assembleDebug).
# Environment (CI, .github/workflows/android.yml):
#   ANDROID_SERIAL  the device; default: the only one attached, else emulator-5590
#   ANDROID_APK     the debug APK to install (any ABI the device runs; default: the local build's)
#   VERIFY_OUT      a directory for evidence: a screenshot at every FAIL, and at the end the logcat
#                   and the core's encore.log
set -uo pipefail
cd "$(dirname "$0")/.."

ADB="${ANDROID_HOME:?set ANDROID_HOME}/platform-tools/adb"
SERIAL=${ANDROID_SERIAL:-}
if [ -z "$SERIAL" ]; then
  attached=$("$ADB" devices | awk 'NR > 1 && $2 == "device" { print $1 }')
  if [ "$(echo "$attached" | grep -c .)" = 1 ]; then SERIAL=$attached; else SERIAL=emulator-5590; fi
fi
PKG=app.spotlessmusic.android
ACTIVITY=$PKG/app.spotless.MainActivity
SONG=${1:-lYBUbBu4W08}
APK=${ANDROID_APK:-android/app/build/outputs/apk/debug/app-debug.apk}
OUT=${VERIFY_OUT:-}
[ -z "$OUT" ] || mkdir -p "$OUT"
adb() { "$ADB" -s "$SERIAL" "$@"; }

failed=0
pass() { echo "PASS  $*"; }
shots=0
fail() {
  echo "FAIL  $*"; failed=1
  if [ -n "$OUT" ]; then shots=$((shots + 1)); adb exec-out screencap -p > "$OUT/fail-$shots-step${1%% *}.png" 2>/dev/null || true; fi
}
# What a failed run is diagnosed from (before the app is stopped).
evidence() {
  [ -n "$OUT" ] || return 0
  adb logcat -d > "$OUT/logcat.txt" 2>/dev/null || true
  adb exec-out run-as $PKG cat cache/spotless/encore.log > "$OUT/encore.log" 2>/dev/null || true
  adb shell dumpsys media_session > "$OUT/media_session.txt" 2>/dev/null || true
  adb exec-out screencap -p > "$OUT/end.png" 2>/dev/null || true
}

pos_line() { adb logcat -d -s SpotlessAudio | grep ' POS ' | tail -1; }
field() { sed -nE "s/.* $1=([^ ]*).*/\1/p"; }
pos() { pos_line | field pos; }
paused() { pos_line | field paused; }
track() { pos_line | field id; }
session() { adb shell dumpsys media_session | grep -A 14 "$PKG/Spotless"; }
# a > b + c, in floats
gt() { awk -v a="$1" -v b="$2" -v c="${3:-0}" 'BEGIN { exit !(a > b + c) }'; }
wait_for() { # wait_for <seconds> <command...>: until the command succeeds
  local n=$1; shift
  for _ in $(seq 1 "$n"); do "$@" && return 0; sleep 1; done
  return 1
}
is_playing() { [ "$(paused)" = 0 ] && gt "$(pos)" 0.5; }
is_paused() { [ "$(paused)" = 1 ]; }
# The first paused POS line can be written while the engine is still coming to rest (the flag turns
# before the position stops, a fraction of a second): compare from the next 2 s line on.
settled() { sleep 3; }

echo "device $SERIAL (API $(adb shell getprop ro.build.version.sdk | tr -d '\r'), $(adb shell getprop ro.product.cpu.abi | tr -d '\r')), $APK"
adb install -r "$APK" >/dev/null || { echo "install failed"; exit 2; }
# A runtime permission only from Android 13 on.
adb shell pm grant $PKG android.permission.POST_NOTIFICATIONS 2>/dev/null || true
adb shell am force-stop $PKG
adb logcat -c
case "$SONG" in http*) PICK=videoEpisode ;; *) PICK=videoPick ;; esac
adb shell am start -n "$ACTIVITY" --es $PICK "$SONG" --ez traceAudio true --ei volume 30 >/dev/null

# 1. plays, and the position advances in real time
if wait_for 90 is_playing; then
  a=$(pos); sleep 6; b=$(pos)
  if gt "$b" "$a" 4; then pass "1 plays through the real client: position $a -> $b in 6 s"; else fail "1 position did not advance: $a -> $b"; fi
else
  fail "1 never started playing: $(pos_line)"
fi

# 2. HOME: 30 s later it is still advancing, from the background
adb shell input keyevent KEYCODE_HOME
sleep 2; a=$(pos); sleep 30; b=$(pos)
state=$(pos_line | field app)
if gt "$b" "$a" 27 && [ "$state" = background ]; then pass "2 background: position $a -> $b in 30 s (app=$state)"; else fail "2 background: $a -> $b (app=$state)"; fi
adb shell dumpsys activity services $PKG | grep -q "isForeground=true" && pass "2 foreground service (mediaPlayback) is up" || fail "2 no foreground service"

# 3. media keys
adb shell input keyevent KEYCODE_MEDIA_PAUSE
if wait_for 8 is_paused; then
  settled; a=$(pos); sleep 4; b=$(pos)
  [ "$a" = "$b" ] && pass "3 KEYCODE_MEDIA_PAUSE: paused at $a" || fail "3 paused but the position moved: $a -> $b"
else
  fail "3 KEYCODE_MEDIA_PAUSE: still playing"
fi
session | grep -q "state=PAUSED" && pass "3 media_session state=PAUSED" || fail "3 media_session not PAUSED"
adb shell input keyevent KEYCODE_MEDIA_PLAY
a=$(pos)
if wait_for 8 is_playing; then sleep 5; b=$(pos); gt "$b" "$a" 2 && pass "3 KEYCODE_MEDIA_PLAY: playing again, $a -> $b" || fail "3 resumed but not advancing: $a -> $b"; else fail "3 KEYCODE_MEDIA_PLAY: still paused"; fi
before=$(track)
adb shell input keyevent KEYCODE_MEDIA_NEXT
changed() { [ -n "$(track)" ] && [ "$(track)" != "$before" ] && is_playing; }
if wait_for 60 changed; then pass "3 KEYCODE_MEDIA_NEXT: $before -> $(track), playing"; else fail "3 KEYCODE_MEDIA_NEXT: still $(track)"; fi

# 4. the system's media session (a title may hold a quote itself: `What Is Love (7" Mix)`)
sleep 2
title=$(adb logcat -d -s SpotlessAudio | grep NOWPLAYING | tail -1 | sed -nE 's/.* title="(.*)" artist=".*/\1/p')
artist=$(adb logcat -d -s SpotlessAudio | grep NOWPLAYING | tail -1 | sed -nE 's/.* artist="(.*)" explicit=.*/\1/p')
s=$(session)
echo "$s" | grep -E "state=PlaybackState|metadata:" | sed 's/^ */      /'
if echo "$s" | grep -q "state=PLAYING" && echo "$s" | grep -qF "description=$title, $artist" && echo "$s" | grep -q "active=true"; then
  pass "4 dumpsys media_session: \"$title\" by \"$artist\", PLAYING, active"
else
  fail "4 dumpsys media_session does not match \"$title\" / \"$artist\" / PLAYING"
fi

# 5. swipe the task away: the sound carries on, the notification pauses it
adb shell am start -n "$ACTIVITY" >/dev/null 2>&1; sleep 2
size=$(adb shell wm size | sed -nE 's/.*: ([0-9]+)x([0-9]+).*/\1 \2/p' | tail -1)
w=${size% *}; h=${size#* }
adb shell input keyevent KEYCODE_HOME; sleep 2
adb shell input keyevent KEYCODE_APP_SWITCH; sleep 3
adb shell input swipe $((w / 2)) $((h * 54 / 100)) $((w / 2)) $((h * 8 / 100)) 300; sleep 4
# This package's own activities only: a sibling's (`$PKG.visual`, the shell gallery) are not ours.
gone() { [ "$(adb shell dumpsys activity activities | grep -cE "ActivityRecord\{[^}]* $PKG/")" = 0 ]; }
# The swipe is a real gesture and now and then misses the card: then remove the task the way the
# swipe does (the service gets the same `onTaskRemoved`).
if ! wait_for 6 gone; then
  tid=$(adb shell am stack list | sed -nE "s/.*taskId=([0-9]+): $PKG\\/.*/\\1/p" | head -1)
  [ -n "$tid" ] && adb shell am stack remove "$tid" && echo "      (swipe missed; task $tid removed with am stack remove)"
fi
if wait_for 6 gone && adb logcat -d -s SpotlessAudio | grep -q "task removed (playing=true)"; then pass "5 task swiped away (no activity left)"; else fail "5 the task is still there"; fi
a=$(pos); sleep 10; b=$(pos)
if gt "$b" "$a" 8; then pass "5 audio continues without the activity: $a -> $b in 10 s"; else fail "5 audio stopped after the swipe: $a -> $b"; fi
# The media notification is still posted by the foreground service, with its three actions.
if adb shell dumpsys notification --noredact | grep -E "NotificationRecord.*pkg=$PKG .*channel=playback" | grep "FOREGROUND_SERVICE" | grep -q "actions=3"; then
  pass "5 the media notification is up (foreground service, 3 actions)"
else
  fail "5 no media notification after the swipe"
fi
# The notification's pause button: found by its description, else where the media card draws it.
# (`uiautomator dump` often cannot settle while the card's progress wave animates: never read a
# dump left over from an earlier run.)
adb shell cmd statusbar expand-notifications; sleep 2
xy=""
for _ in 1 2 3; do
  adb shell rm -f /sdcard/spotless-ui.xml
  adb shell uiautomator dump /sdcard/spotless-ui.xml >/dev/null 2>&1
  xy=$(adb shell cat /sdcard/spotless-ui.xml 2>/dev/null | tr '>' '>\n' | grep -E 'package="com\.android\.systemui"' | grep -E 'content-desc="Pause"' | head -1 |
       sed -nE 's/.*bounds="\[([0-9]+),([0-9]+)\]\[([0-9]+),([0-9]+)\]".*/\1 \2 \3 \4/p' | awk '{ print int(($1+$3)/2), int(($2+$4)/2) }')
  [ -n "$xy" ] && break
done
adb shell rm -f /sdcard/spotless-ui.xml
[ -n "$xy" ] || xy="$((w * 833 / 1000)) $((h * 333 / 1000))"
adb shell input tap $xy
if wait_for 8 is_paused; then
  settled; a=$(pos); sleep 4; b=$(pos)
  [ "$a" = "$b" ] && pass "5 the notification paused it (at $a)" || fail "5 paused but the position moved: $a -> $b"
else
  fail "5 the notification did not pause it"
fi
adb shell cmd statusbar collapse
adb shell pidof $PKG >/dev/null && pass "5 the process is alive" || fail "5 the process died"

evidence
adb shell am force-stop $PKG
[ $failed = 0 ] && echo "ALL PASS" || echo "FAILED"
exit $failed
