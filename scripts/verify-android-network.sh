#!/usr/bin/env bash
# What the Android app shows on networks that change under it, live and unmocked (real core, real
# Android networks on an emulator or a phone):
#   1. a Wi-Fi that carries internet but whose Android check never succeeds: no "You're offline" on
#      Home, no "No internet connection" bar, and a song that isn't downloaded is asked for;
#   2. no network at all, with the app open: the notice and the bar; twice;
#   3. that Wi-Fi back, without a restart: both go away;
#   4. opened with no network: the notice and the bar;
#   5. Offline mode on a good network: the notice, and the bar says so; off again: both go;
#   6. metered mobile data (when the device has it): neither;
#   7. a Wi-Fi with a sign-in page: the notice and the bar.
#
#   ANDROID_SERIAL=emulator-5590 scripts/verify-android-network.sh [videoId]
# Needs what scripts/verify-android-playback.sh needs (ANDROID_HOME, ANDROID_SERIAL, ANDROID_APK),
# and changes the device's own network check for the time of the run (put back at the end).
#   VERIFY_OUT      a directory for evidence: a screenshot at every FAIL
set -uo pipefail
cd "$(dirname "$0")/.."

ADB="${ANDROID_HOME:?set ANDROID_HOME}/platform-tools/adb"
SERIAL=${ANDROID_SERIAL:-emulator-5590}
PKG=app.spotlessmusic.android
ACTIVITY=$PKG/app.spotless.MainActivity
SONG=${1:-lYBUbBu4W08}
APK=${ANDROID_APK:-android/app/build/outputs/apk/debug/app-debug.apk}
OUT=${VERIFY_OUT:-}
[ -z "$OUT" ] || mkdir -p "$OUT"
adb() { "$ADB" -s "$SERIAL" "$@" </dev/null; }

failed=0; shots=0
pass() { echo "PASS  $*"; }
fail() {
  echo "FAIL  $*"; failed=1
  if [ -n "$OUT" ]; then shots=$((shots + 1)); adb exec-out screencap -p > "$OUT/net-fail-$shots.png" 2>/dev/null || true; fi
}
wait_for() { # wait_for <tries> <command...>: until the command succeeds
  local n=$1; shift
  for _ in $(seq 1 "$n"); do "$@" && return 0; sleep 1; done
  return 1
}

# ── the device's networks ─────────────────────────────────────────────────────────────────────────
CHECKS="captive_portal_https_url captive_portal_http_url captive_portal_fallback_url captive_portal_other_fallback_urls captive_portal_other_https_urls captive_portal_other_http_urls"
# Where Android looks to decide whether a network has internet (empty: its own choice).
android_checks() { for k in $CHECKS; do if [ -n "$1" ]; then adb shell settings put global "$k" "$1"; else adb shell settings delete global "$k"; fi; done >/dev/null 2>&1; }
# The default network's capabilities, as `|A&B&C|`; nothing when there is no default network.
caps() {
  adb shell dumpsys connectivity | tr -d '\r' | awk '
    /Active default network:/ { id = $4 }
    id != "" && id != "none" && index($0, "NetworkAgentInfo") && (index($0, "network{" id "}") || index($0, "[" id " ") || index($0, "{" id "}")) {
      if (match($0, /Capabilities: [A-Z_&0-9]+/)) { print "&" substr($0, RSTART + 14, RLENGTH - 14) "&"; exit } }'
}
no_network() { [ -z "$(caps)" ]; }
is_unvalidated() { local c; c=$(caps); [[ $c == *"&INTERNET&"* && $c != *"&VALIDATED&"* && $c != *"&CAPTIVE_PORTAL&"* ]]; }
is_validated() { [[ $(caps) == *"&VALIDATED&"* ]]; }
wants_sign_in() { [[ $(caps) == *"&CAPTIVE_PORTAL&"* ]]; }
is_metered() { local c; c=$(caps); [[ $c == *"&INTERNET&"* && $c != *"&NOT_METERED&"* ]]; }
radios_off() { adb shell svc wifi disable; adb shell svc data disable; }
wifi_on() { adb shell svc wifi enable; }
cleanup() { android_checks ""; adb shell svc data enable; adb shell svc wifi disable; adb shell svc wifi enable; adb shell am force-stop $PKG; }
trap cleanup EXIT
# A step that could not get the network it is about proves nothing: stop there.
need() { local what=$1; shift; wait_for 40 "$@" || { echo "SETUP the device never had $what (capabilities: $(caps))"; exit 2; }; }

# ── the screen ────────────────────────────────────────────────────────────────────────────────────
screen() { adb shell rm -f /sdcard/spotless-net.xml; adb shell uiautomator dump /sdcard/spotless-net.xml >/dev/null 2>&1; adb shell cat /sdcard/spotless-net.xml 2>/dev/null; }
home() { adb shell am start -n "$ACTIVITY" -a android.intent.action.VIEW -d spotless://home >/dev/null 2>&1; }
# Home, drawn, with neither cue / with both. An empty or half-drawn dump is neither.
online_home() { local s; s=$(screen); [[ $s == *"$PKG"* && $s == *Home* && $s != *"You're offline"* && $s != *"You&apos;re offline"* && $s != *"No internet connection"* && $s != *"Offline mode is on"* ]]; }
offline_home() { local s; s=$(screen); [[ ( $s == *"You're offline"* || $s == *"You&apos;re offline"* ) && $s == *"$1"* ]]; }
expect_online() { home; sleep 3; if wait_for 8 online_home; then pass "$1: no notice, no bar"; else fail "$1: still shown as offline"; fi; }
expect_offline() { home; if wait_for 8 offline_home "${2:-No internet connection}"; then pass "$1: \"You're offline\", \"${2:-No internet connection}\""; else fail "$1: not shown as offline"; fi; }
open_app() { adb shell am force-stop $PKG; adb logcat -c; adb shell am start -n "$ACTIVITY" --ez traceAudio true "$@" >/dev/null; sleep 6; }

core_log() { adb logcat -d -s SpotlessCore SpotlessAudio; }
# This song's own request: the core also looks at streams that nobody tapped.
asked() { core_log | grep "resolved stream" | grep -qF "\"$SONG\"" || [ -n "$(refused)" ]; }
# YouTube was asked and said no (which is its business, not the network's).
refused() { core_log | grep -E "skipping unplayable track|playback error" | grep -v 'reason="offline"' | tail -1; }
playing() { core_log | grep ' POS ' | tail -1 | grep -qE ' paused=0( |$)' && core_log | grep ' POS ' | tail -1 | sed -nE 's/.* pos=([^ ]*).*/\1/p' | awk '{ exit !($1 > 0.5) }'; }

echo "device $SERIAL (API $(adb shell getprop ro.build.version.sdk | tr -d '\r')), $APK"
adb install -r "$APK" >/dev/null || { echo "install failed"; exit 2; }
adb shell pm grant $PKG android.permission.POST_NOTIFICATIONS 2>/dev/null || true

# 1. internet, but Android's check has nowhere to go
radios_off; need "no network" no_network
android_checks http://check.invalid/generate_204
wifi_on; need "an unvalidated Wi-Fi" is_unvalidated
adb shell ping -c 1 -W 5 music.youtube.com | grep -q " 0% packet loss" || echo "      (no ping answer; the song below tells)"
open_app --es videoPick "$SONG" --ei volume 5
if wait_for 45 asked; then pass "1 the song is asked for"; else fail "1 the song was never asked for: $(core_log | grep -iE 'skip|offline' | tail -2)"; fi
if core_log | grep "skipping unplayable track" | grep -q 'reason="offline"'; then fail "1 stepped over as offline"; else pass "1 not stepped over as offline"; fi
if wait_for 30 playing; then pass "1 and it plays"
elif [ -n "$(refused)" ]; then echo "      (asked for, and YouTube did not serve it: $(refused))"
else fail "1 it never played, and YouTube refused nothing"; fi
expect_online "1 unvalidated Wi-Fi"
is_unvalidated || fail "1 the Wi-Fi did not stay unvalidated: the check above proves nothing"

# 2 and 3, twice, without a restart
pid=$(adb shell pidof $PKG)
for round in first second; do
  radios_off; need "no network" no_network
  expect_offline "2 network gone ($round time)"
  wifi_on; need "an unvalidated Wi-Fi" is_unvalidated
  expect_online "3 unvalidated Wi-Fi back ($round time)"
done
[ "$(adb shell pidof $PKG)" = "$pid" ] && pass "3 the same process all along" || fail "3 the app was restarted"

# 4. opened with no network
radios_off; need "no network" no_network
open_app
expect_offline "4 opened with no network"

# 5. Offline mode
android_checks ""
wifi_on; need "a validated Wi-Fi" is_validated
expect_online "5 a good Wi-Fi"
adb shell am start -n "$ACTIVITY" -a android.intent.action.VIEW -d "spotless://offline?on=1" >/dev/null 2>&1
expect_offline "5 Offline mode on" "Offline mode is on"
adb shell am start -n "$ACTIVITY" -a android.intent.action.VIEW -d "spotless://offline?on=0" >/dev/null 2>&1
expect_online "5 Offline mode off"

# 6. mobile data
adb shell svc wifi disable; adb shell svc data enable
if wait_for 30 is_metered; then expect_online "6 metered mobile data"; else echo "SKIP  6 no metered mobile data on this device"; fi

# 7. every check is answered by a page
radios_off; need "no network" no_network
android_checks http://example.com/
wifi_on; need "a Wi-Fi with a sign-in page" wants_sign_in
expect_offline "7 a sign-in page"

[ $failed = 0 ] && echo "ALL PASS" || echo "FAILED"
exit $failed
