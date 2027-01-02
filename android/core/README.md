# android/core: the shared Rust core for Android

The same `crates/core` + `crates/player` the Mac and iPhone run, behind the same UniFFI surface
(`crates/ffi`): `EncoreCore.invoke(cmd, argsJson)` with the `api.ts` command names, and every event
through `EventListener.onEvent(name, json)`. Gradle module `:core`, namespace
`app.spotless.core.ffi`, minSdk 26.

## Build

```sh
rustup target add aarch64-linux-android            # once (CI: also armv7-linux-androideabi, x86_64-linux-android)
export ANDROID_HOME=…                              # an SDK with an NDK (28.x)
scripts/build-android-core.sh                      # arm64-v8a, debug
scripts/build-android-core.sh --all --release      # arm64-v8a + armeabi-v7a + x86_64 (CI)
```

It writes, all in this module:

- `src/main/jniLibs/<abi>/libencore_ffi.so`: the core (not committed).
- `src/main/jniLibs/<abi>/libmpv.so`, `libav*.so`, `libsw*.so`, `libc++_shared.so`: libmpv and
  FFmpeg, fetched once per ABI (not committed).
- `src/main/kotlin/app/spotless/core/ffi/encore_ffi.kt`: the UniFFI bindings (committed; never edit).

The app's root project picks the module up with `include(":core")` and
`implementation(project(":core"))`. Standalone: `./gradlew assembleDebug` here.

### The emulator test (the port's go/no-go)

```sh
ANDROID_SERIAL=emulator-5590 ./gradlew connectedDebugAndroidTest     # in android/core
adb logcat -s CorePlaybackTest SpotlessCore                          # what it measured
```

`CorePlaybackTest` is live and unmocked: it boots the core as the app does, searches YouTube,
plays the first result through mpv's `audiotrack` output and asserts that the position advances
in real time and arrives as `position` events; runs YouTube's signature and n functions from the
live player.js in QuickJS; and draws a music video into a `Surface`.

## Using it from Kotlin

```kotlin
val core = SpotlessCore.start(context, listener)      // off the main thread; once per process
core.uiMounted()                                       // first screen is up (a restored queue may start)
val json = core.invoke("search_all", """{"query":"daft punk","recordHistory":false}""")
```

`SpotlessCore.start` (SpotlessCore.kt) does what `EncoreCore+Start.swift` and the iOS host do:

| The core needs | iOS | Android (this module) |
| --- | --- | --- |
| data dir (SQLite, covers, downloads) | `Application Support/Encore` | `filesDir/spotless` |
| cache dir (mpv cache, `encore.log`) | `Library/Caches/Encore` | `cacheDir/spotless` |
| export dir | Documents | `getExternalFilesDir(DIRECTORY_DOCUMENTS)` |
| secret store (`SecretStore` callback) | Keychain | `KeystoreSecretStore`: AES-GCM key in the Android Keystore, ciphertext in private SharedPreferences |
| network monitor | `NWPathMonitor` inside the core | `NetworkMonitor`: `ConnectivityManager` callback → `core.networkChanged(online, metered)` |
| cipher JS engine | JavaScriptCore | QuickJS, inside the library (nothing to pass) |
| events | `EventListener` | `EventListener` (called on core threads: hop to Main yourself) |
| log | `encore.log` + stderr | `encore.log` + logcat tag `SpotlessCore` |
| device sync discovery | Bonjour in Swift → `sync_join(host, port)` | `NsdManager` (`_spotless-sync._tcp`) → the same command |
| libmpv | MPVKit | mpv-android's build, in jniLibs |

Rules:

- **Load order.** `SpotlessNative` loads the library with `System.loadLibrary` so its `JNI_OnLoad`
  can hand the JavaVM to FFmpeg; mpv's `audiotrack` output and MediaCodec need that. Always start
  the core through `SpotlessCore.start`, or touch `SpotlessNative.ensureLoaded()` first.
- **One core per process**, held for the process's life (the playback service and the activity
  share it). Its suspend functions run on the core's own runtime; the few blocking ones
  (`SpotlessCore.start`, `audioCapabilities`) belong off the main thread.
- **Do not call `setVideoLayer`, `setVideoPip`, `pipFrame`**: they are the iOS picture path.

### Playback service (background audio)

mpv plays through `AudioTrack` (`current-ao` = `audiotrack`; `aaudio` and `opensles` are in the
build as fallbacks), so sound continues in the background as long as the process
lives. The app side owns everything Android expects around it:

- a foreground service of type `mediaPlayback` with a `MediaSession`, fed from the `now-playing`,
  `playback-state`, `position` and `duration` events (the same ones iOS feeds
  `MPNowPlayingInfoCenter` from); transport buttons call `invoke("toggle_pause")`, `"next_track"`…;
- audio focus (`AudioManager.requestAudioFocus`): mpv does not ask. On loss pause through the core,
  on `ACTION_AUDIO_BECOMING_NOISY` pause;
- a partial `WakeLock` and a `WifiLock` while playing, or the stream stalls with the screen off;
- on return to the foreground `core.checkProxies("foreground")`, and `core.aoReload()` if sound
  is gone after a route change (cheap, returns at once). Both mirror `PlaybackBridge.swift`.

### Music video surface

The picture is one more track of the playing audio in the same mpv, drawn by mpv itself
(`vo=gpu`, `gpu-context=android`, MediaCodec) into a `Surface` you own:

```kotlin
override fun surfaceCreated(h: SurfaceHolder)   { SpotlessNative.attachSurface(h.surface); core.setVideoVisible(true) }
override fun surfaceChanged(h: SurfaceHolder, f: Int, w: Int, ht: Int) { SpotlessNative.surfaceSize(w, ht) }
override fun surfaceDestroyed(h: SurfaceHolder) { core.setVideoVisible(false); SpotlessNative.detachSurface() }
```

Unlike the iOS layer a surface dies with its view: `detachSurface()` must run inside
`surfaceDestroyed` (it returns once mpv has let go; the sound plays on). `setVideoVisible(false)`
whenever nobody can see the picture stops the decoding. `videoStats()` says when the first frame
is up. Android's Picture in Picture shows the activity itself, so no extra path is needed.

## What differs from iOS

- No BotGuard (V8) on either phone, so no PoToken: streams come from VISIONOS, as on iOS. The
  cipher itself works (QuickJS signs and n-transforms), but the clients that need it also need a
  PoToken, so none of them can be forced to serve a stream here.
- FFmpeg here has every filter: the full EQ flavor and reverb work (`audioCapabilities()`), where
  iOS runs the portable EQ. No Rubber Band in either build: speed and pitch run on mpv's own
  `scaletempo2`.
- No Japanese lyrics romanization (the 45 MB dictionary), as on iOS.

## libmpv

`scripts/build-android-core.sh` takes libmpv and FFmpeg from the mpv-android project's own release
(`MPV_TAG` in the script, checksum-pinned): mpv 0.41-git, FFmpeg with MediaCodec, mbedTLS and
dav1d, 16 KB page aligned, for all four ABIs. GPL-2.0-or-later / LGPL builds (`--enable-gpl
--enable-version3`), redistributable under this app's GPL-3.0; the corresponding source is
<https://github.com/mpv-android/mpv-android> at that tag and its `buildscripts/`. Their
`libplayer.so` (the Java wrapper) is not used: `crates/player` drives libmpv directly, the same
code as on every other platform.
