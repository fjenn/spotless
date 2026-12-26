#!/usr/bin/env bash
# What .github/workflows/android.yml runs inside the booted emulator (also works locally against
# any attached device): both are live and unmocked (real core, real network).
#   1. the core's instrumented test (android/core, CorePlaybackTest): search, play, cipher, video;
#   2. scripts/verify-android-playback.sh: the app's playback layer (background, media keys,
#      media session, notification), retried once because it drives the real UI.
# Evidence goes to $OUT (default android-test-out): the whole logcat, the core's log lines,
# screenshots, the playback script's own output and encore.log, Gradle's test reports.
# Environment: ANDROID_SERIAL, ANDROID_APK (the debug APK for step 2),
#   PLAYBACK_REQUIRED=false  a failing step 2 only warns (the older API level).
set -uo pipefail
cd "$(dirname "$0")/../.."

OUT="${OUT:-android-test-out}"
mkdir -p "$OUT"
OUT="$(cd "$OUT" && pwd)"
ADB="${ANDROID_HOME:?set ANDROID_HOME}/platform-tools/adb"
adb() { "$ADB" ${ANDROID_SERIAL:+-s "$ANDROID_SERIAL"} "$@"; }
shot() { adb exec-out screencap -p > "$OUT/$1.png" 2>/dev/null || true; }

echo "device: API $(adb shell getprop ro.build.version.sdk | tr -d '\r'), $(adb shell getprop ro.product.cpu.abi | tr -d '\r')"
adb logcat -G 16M || true
adb logcat -c || true
adb logcat -v threadtime > "$OUT/logcat-core-test.txt" 2>/dev/null &
logcat_pid=$!

echo "::group::1. core: connectedDebugAndroidTest"
(cd android && ./gradlew :core:connectedDebugAndroidTest --no-configuration-cache --stacktrace)
core=$?
echo "::endgroup::"
shot after-core-test
kill "$logcat_pid" 2>/dev/null
# The core's own log (what encore.log holds) and what the test measured.
grep -E " (SpotlessCore|CorePlaybackTest|TestRunner|AndroidRuntime|DEBUG|libc)\b" "$OUT/logcat-core-test.txt" > "$OUT/core-test-log.txt" || true
cp -R android/core/build/reports/androidTests "$OUT/core-test-report" 2>/dev/null || true
cp -R android/core/build/outputs/androidTest-results "$OUT/core-test-results" 2>/dev/null || true
if [ $core = 0 ]; then echo "PASS  core instrumented test"; else echo "::error::the core's instrumented test failed (see core-test-log.txt in the artifact)"; fi

playback=1
for attempt in 1 2; do
  echo "::group::2. app: verify-android-playback.sh (attempt $attempt)"
  VERIFY_OUT="$OUT/playback-$attempt" scripts/verify-android-playback.sh 2>&1 | tee "$OUT/playback-$attempt.txt"
  playback=${PIPESTATUS[0]}
  echo "::endgroup::"
  [ "$playback" = 0 ] && break
done
if [ "$playback" != 0 ]; then
  # YouTube refuses most CI addresses: a podcast goes through the same playback layer without it.
  echo "::group::3. app: verify-android-playback.sh on a podcast"
  VERIFY_OUT="$OUT/playback-podcast" scripts/verify-android-playback.sh "${PODCAST_FEED:-https://feeds.npr.org/510289/podcast.xml}" 2>&1 \
    | sed -E 's/^(PASS|FAIL) /\1  podcast/' | tee "$OUT/podcast.txt"
  echo "::endgroup::"
  # What the app itself said, for a machine whose artifacts can't be reached.
  echo "::group::the app's log during the podcast"
  grep -aiE "podcast|PODURL|mpv|stream|error|warn" "$OUT/playback-podcast/encore.log" 2>/dev/null | cut -c1-300 | tail -60
  echo "::endgroup::"
fi
if [ "$playback" != 0 ]; then
  if [ "${PLAYBACK_REQUIRED:-true}" = true ]; then
    echo "::error::the playback verification failed twice (see playback-*.txt and the screenshots)"
  else
    echo "::warning::the playback verification failed on this API level (not required here)"; playback=0
  fi
fi
grep -hE "^(PASS|FAIL) " "$OUT"/playback-*.txt | sort -u || true
[ $core = 0 ] && [ "$playback" = 0 ]
