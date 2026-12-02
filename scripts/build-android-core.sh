#!/usr/bin/env bash
# Build the shared Rust core for Android and regenerate its Kotlin bindings (android/core/README.md).
#   scripts/build-android-core.sh            arm64-v8a, debug (the emulator on an Apple Silicon Mac,
#                                            and every current phone)
#   scripts/build-android-core.sh --all      arm64-v8a + armeabi-v7a + x86_64 (CI's release build)
#   scripts/build-android-core.sh --abi x86_64   one ABI (repeatable)
#   scripts/build-android-core.sh --release  optimized (thin LTO; slow)
# Needs: ANDROID_HOME (or ANDROID_NDK_HOME) with an NDK, and `rustup target add` for each ABI's
# target (aarch64-linux-android, armv7-linux-androideabi, x86_64-linux-android).
# Output, all inside the Gradle library module android/core:
#   src/main/jniLibs/<abi>/libencore_ffi.so      the core (crates/ffi as a cdylib)
#   src/main/jniLibs/<abi>/libmpv.so + FFmpeg    mpv-android's own build, fetched once (see MPV_TAG)
#   src/main/kotlin/app/spotless/core/ffi/encore_ffi.kt   UniFFI bindings (committed)
set -euo pipefail
cd "$(dirname "$0")/.."

# libmpv: the mpv-android project's release build (GPL, FFmpeg with every filter, MediaCodec,
# audiotrack/aaudio/opensles outputs, 16 KB page aligned). The libraries are taken out of the
# per-ABI release APK; libplayer.so (their JNI wrapper) is not used.
MPV_TAG=2026-09-17
MPV_URL=https://github.com/mpv-android/mpv-android/releases/download/$MPV_TAG
MPV_LIBS=(libmpv.so libavcodec.so libavdevice.so libavfilter.so libavformat.so libavutil.so
  libswresample.so libswscale.so libc++_shared.so)
mpv_sha() {
  case "$1" in
    arm64-v8a) echo 0b0e0a534dd6b8d2b117f06952e0600064ad97702e48bff02543e3e32107803d ;;
    armeabi-v7a) echo 30c63f5528530f56cdece5d6466c749976f01bdcd8c8e67ae76e70a54b7243aa ;;
    x86_64) echo 347cef5d0c2fe76ec95e19685597ad5d208e5309cc0642d51ae656b125ce1d07 ;;
  esac
}
# minSdk of android/core; the NDK compiler wrappers are named after it.
API=26

abis=()
profile=debug
cargo_profile=()
while [ $# -gt 0 ]; do
  case "$1" in
    --all) abis=(arm64-v8a armeabi-v7a x86_64) ;;
    --abi) shift; abis+=("$1") ;;
    --release) profile=release; cargo_profile=(--release) ;;
    *) echo "unknown option $1" >&2; exit 2 ;;
  esac
  shift
done
[ ${#abis[@]} -gt 0 ] || abis=(arm64-v8a)

rust_target() {
  case "$1" in
    arm64-v8a) echo aarch64-linux-android ;;
    armeabi-v7a) echo armv7-linux-androideabi ;;
    x86_64) echo x86_64-linux-android ;;
    *) echo "unknown ABI $1" >&2; exit 2 ;;
  esac
}
clang_triple() {
  case "$1" in
    armeabi-v7a) echo armv7a-linux-androideabi ;;
    *) rust_target "$1" ;;
  esac
}

# The NDK: ANDROID_NDK_HOME, else the newest one under ANDROID_HOME/ndk.
ndk="${ANDROID_NDK_HOME:-}"
if [ -z "$ndk" ]; then
  sdk="${ANDROID_HOME:-${ANDROID_SDK_ROOT:-}}"
  [ -n "$sdk" ] || { echo "set ANDROID_HOME or ANDROID_NDK_HOME" >&2; exit 1; }
  ndk="$(ls -d "$sdk"/ndk/* 2>/dev/null | sort -V | tail -1)"
fi
toolchain="$(ls -d "$ndk"/toolchains/llvm/prebuilt/* 2>/dev/null | head -1)"
[ -d "$toolchain" ] || { echo "no NDK toolchain under '$ndk'" >&2; exit 1; }

# The Android libraries build in their own target dir so they never invalidate the desktop's.
export CARGO_TARGET_DIR="${CARGO_TARGET_DIR:-$PWD/target/android}"
# Line tables are enough for a backtrace; full debug info of the whole tree is gigabytes per ABI.
export CARGO_PROFILE_DEV_DEBUG="${CARGO_PROFILE_DEV_DEBUG:-line-tables-only}"
# rquickjs generates its QuickJS bindings at build time for Android (crates/innertube/Cargo.toml).
[ -n "${LIBCLANG_PATH:-}" ] || export LIBCLANG_PATH="$toolchain/lib"

module=android/core
jni="$module/src/main/jniLibs"
cache="$module/build/mpv-$MPV_TAG"

sha256() {
  if command -v sha256sum >/dev/null; then sha256sum "$1" | cut -d' ' -f1; else shasum -a 256 "$1" | cut -d' ' -f1; fi
}

for abi in "${abis[@]}"; do
  target="$(rust_target "$abi")"
  out="$jni/$abi"
  mkdir -p "$out"

  # 1. libmpv and FFmpeg, once per ABI and tag.
  if [ "$(cat "$out/.mpv-tag" 2>/dev/null)" != "$MPV_TAG" ]; then
    mkdir -p "$cache"
    apk="$cache/$abi.apk"
    [ -f "$apk" ] || curl -fL --retry 3 -o "$apk" "$MPV_URL/app-default-$abi-release.apk"
    got="$(sha256 "$apk")"
    [ "$got" = "$(mpv_sha "$abi")" ] || { echo "mpv-android $abi APK: bad checksum $got" >&2; rm -f "$apk"; exit 1; }
    for lib in "${MPV_LIBS[@]}"; do
      unzip -oqj "$apk" "lib/$abi/$lib" -d "$out"
    done
    rm -f "$apk"
    echo "$MPV_TAG" > "$out/.mpv-tag"
  fi

  # 2. The core, as a shared library only (the crate's staticlib is the iOS artefact).
  env_target="$(echo "$target" | tr 'a-z-' 'A-Z_')"
  cc="$toolchain/bin/$(clang_triple "$abi")$API-clang"
  export "CC_${target//-/_}=$cc"
  export "AR_${target//-/_}=$toolchain/bin/llvm-ar"
  export "CARGO_TARGET_${env_target}_LINKER=$cc"
  export "BINDGEN_EXTRA_CLANG_ARGS_${target//-/_}=--sysroot=$toolchain/sysroot"
  # -L: libmpv.so / libavcodec.so to link against. 16 KB pages: required from Android 15 devices on.
  export "CARGO_TARGET_${env_target}_RUSTFLAGS=-L native=$PWD/$out -C link-arg=-Wl,-soname,libencore_ffi.so -C link-arg=-Wl,-z,max-page-size=16384"
  # `-C strip=none` for this crate only: the release profile strips the symbol table, and that is
  # where uniffi-bindgen finds the interface metadata (step 3 would generate nothing).
  cargo rustc -p encore-ffi --lib --crate-type cdylib --target "$target" \
    ${cargo_profile[@]+"${cargo_profile[@]}"} -- -C strip=none
  built="$CARGO_TARGET_DIR/$target/$profile/libencore_ffi.so"
  # Debug info stays in the target dir (Gradle would strip it from the APK anyway); a release
  # library ships with only its dynamic symbols, whether or not Gradle finds an NDK to strip with.
  if [ "$profile" = release ]; then strip_mode=--strip-unneeded; else strip_mode=--strip-debug; fi
  "$toolchain/bin/llvm-strip" "$strip_mode" -o "$out/libencore_ffi.so" "$built"
  bindings_from="$built"
done

# 3. Kotlin bindings, from the interface metadata in the Android library itself, so
#    `#[cfg(target_os = "android")]` exports (crates/ffi/src/android.rs) are in them.
cargo build -p uniffi-bindgen
gen="$CARGO_TARGET_DIR/uniffi-kotlin"
rm -rf "$gen" && mkdir -p "$gen"
"$CARGO_TARGET_DIR/debug/uniffi-bindgen" generate --library "$bindings_from" \
  --language kotlin --no-format --out-dir "$gen"
[ -s "$gen/app/spotless/core/ffi/encore_ffi.kt" ] || { echo "uniffi-bindgen generated no Kotlin bindings from $bindings_from" >&2; exit 1; }
dest="$module/src/main/kotlin/app/spotless/core/ffi"
mkdir -p "$dest"
cmp -s "$gen/app/spotless/core/ffi/encore_ffi.kt" "$dest/encore_ffi.kt" \
  || cp "$gen/app/spotless/core/ffi/encore_ffi.kt" "$dest/encore_ffi.kt"
echo "built $jni (${abis[*]}, $profile) and $dest/encore_ffi.kt"
