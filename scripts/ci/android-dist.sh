#!/usr/bin/env bash
# Checks the release APKs Gradle built with -PabiSplits and names them for a release
# (android/RELEASING.md; used by .github/workflows/android.yml and by a local release):
#   Spotless-<version>-android-arm64.apk | -armv7.apk | -x86_64.apk | -universal.apk
#   Spotless-android.apk                  the universal one under a fixed name (like Spotless.dmg)
#
#   scripts/ci/android-dist.sh <version> <out-dir>
#
# Per APK: the signature verifies (apksigner), the native libraries are exactly the ABIs it is
# for, they are 16 KB aligned (zipalign), and the size is under the budget.
# Environment:
#   ABIS                 the ABIs built (default: "arm64-v8a armeabi-v7a x86_64")
#   REQUIRE_RELEASE_KEY  true: fail unless every APK is signed with the production key
#   MAX_ABI_MB / MAX_UNIVERSAL_MB   size budgets (defaults below)
set -euo pipefail
cd "$(dirname "$0")/../.."

VERSION="${1:?usage: android-dist.sh <version> <out-dir>}"
DIST="${2:?usage: android-dist.sh <version> <out-dir>}"
ABIS="${ABIS:-arm64-v8a armeabi-v7a x86_64}"
# arm64 is 61 MB (the libraries are stored uncompressed, as 16 KB page devices need).
MAX_ABI_MB="${MAX_ABI_MB:-80}"
MAX_UNIVERSAL_MB="${MAX_UNIVERSAL_MB:-200}"
# SHA-256 of the production signing certificate (public; the key itself is the ANDROID_KEYSTORE
# secret). Android refuses an update signed with any other key, so a release must carry this one.
RELEASE_CERT_SHA256=c533df43de6512f9429fb1cdcc6167b1b6327c8fb0c7abbbc74f7c3ea7d4aa1b

sdk="${ANDROID_HOME:-${ANDROID_SDK_ROOT:?set ANDROID_HOME}}"
tools="$(ls -d "$sdk"/build-tools/* | sort -V | tail -1)"
src=android/app/build/outputs/apk/release
mkdir -p "$DIST"

short() { case "$1" in arm64-v8a) echo arm64 ;; armeabi-v7a) echo armv7 ;; *) echo "$1" ;; esac; }
summary() { echo "$*"; [ -z "${GITHUB_STEP_SUMMARY:-}" ] || echo "$*" >> "$GITHUB_STEP_SUMMARY"; }
bad=0
err() { echo "::error::$*"; bad=1; }

summary "### Spotless $VERSION for Android"
summary ""
summary "| APK | Size | Native ABIs | Signed with |"
summary "|---|---|---|---|"

check() { # check <built apk> <dist name> <ABI directories it must have, no others> <ABIs built> <budget MB>
  local apk="$1" name="$2" want="$3" built="$4" budget="$5"
  [ -f "$apk" ] || { err "missing $apk"; return; }
  local certs sha key have mb
  certs="$("$tools/apksigner" verify --print-certs "$apk")" || { err "$name: the signature does not verify"; return; }
  sha="$(echo "$certs" | sed -nE 's/^.*certificate SHA-256 digest: //p' | head -1)"
  if [ "$sha" = "$RELEASE_CERT_SHA256" ]; then key="release key"; else key="NOT the release key ($(echo "$certs" | sed -nE 's/^.*certificate DN: //p' | head -1))"; fi
  if [ "${REQUIRE_RELEASE_KEY:-false}" = true ] && [ "$sha" != "$RELEASE_CERT_SHA256" ]; then
    err "$name is not signed with the production key (certificate $sha)"
  fi
  have="$(unzip -Z1 "$apk" 'lib/*' | cut -d/ -f2 | sort -u | tr '\n' ' ' | sed 's/ $//')"
  [ "$have" = "$(echo "$want" | tr ' ' '\n' | sort | tr '\n' ' ' | sed 's/ $//')" ] || err "$name: native libraries for [$have], expected [$want]"
  for abi in $built; do
    for lib in libencore_ffi.so libmpv.so libavcodec.so libc++_shared.so libjnidispatch.so; do
      unzip -Z1 "$apk" "lib/$abi/$lib" >/dev/null 2>&1 || err "$name: lib/$abi/$lib is missing"
    done
  done
  # Uncompressed libraries on a 16 KB boundary (Android 15+ devices with 16 KB pages).
  "$tools/zipalign" -c -P 16 4 "$apk" >/dev/null || err "$name: not 16 KB aligned (zipalign -c -P 16 4)"
  mb=$(( ($(wc -c < "$apk") + 524288) / 1048576 ))
  [ "$mb" -le "$budget" ] || err "$name is $mb MB, over the $budget MB budget"
  cp "$apk" "$DIST/$name"
  summary "| \`$name\` | $mb MB | $have | $key |"
}

for abi in $ABIS; do
  check "$src/app-$abi-release.apk" "Spotless-$VERSION-android-$(short "$abi").apk" "$abi" "$abi" "$MAX_ABI_MB"
done
check "$src/app-universal-release.apk" "Spotless-$VERSION-android-universal.apk" "arm64-v8a armeabi-v7a x86_64" "$ABIS" "$MAX_UNIVERSAL_MB"
[ "$bad" = 0 ] || exit 1
cp "$DIST/Spotless-$VERSION-android-universal.apk" "$DIST/Spotless-android.apk"

# The version Gradle stamped in is the one the files are named after.
badging="$("$tools/aapt2" dump badging "$DIST/Spotless-android.apk" | sed -n 1p)"
echo "$badging"
echo "$badging" | grep -q "versionName='$VERSION'" || { echo "::error::the APK's versionName is not $VERSION"; exit 1; }
summary ""
summary "\`$(echo "$badging" | sed -E "s/ platformBuildVersion.*//; s/ compileSdk.*//")\`"
ls -la "$DIST"
