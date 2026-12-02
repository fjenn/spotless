# Releasing Spotless for Android

The Android APKs ride on the same release as the Mac, Windows and Linux builds
([docs/RELEASING.md](../docs/RELEASING.md)): pushing the `v<version>` tag starts
[`release-android.yml`](../.github/workflows/release-android.yml) next to `release-mac.yml`. It
builds in parallel, waits for the Mac job to publish the release, and attaches:

| Asset | What it is for |
|---|---|
| `Spotless-android.apk` | the universal APK under a fixed name; the website links to `releases/latest/download/Spotless-android.apk` |
| `Spotless-<version>-android-arm64.apk` | arm64-v8a: every current phone (61 MB) |
| `Spotless-<version>-android-armv7.apk` | armeabi-v7a: old 32-bit phones |
| `Spotless-<version>-android-x86_64.apk` | emulators, Chromebooks |
| `Spotless-<version>-android-universal.apk` | all three ABIs in one file |

and rewrites `SHA256SUMS` to include them. Nothing Android-specific to do per release: bump the
version as for every platform, publish the snapshot, push the tag.

## Version

`versionName` is the `version` in `src-tauri/tauri.conf.json` (`android/app/build.gradle.kts`
reads the file; `-PappVersion=…` overrides it). `versionCode` is derived from it and only ever
grows, which Android requires of an update: `major·1 000 000 + minor·10 000 + patch·100 + n`,
where `n` is the pre-release number (`-rc.12` → 12) and 99 for the final. `1.0.4-rc.12` → 1000412,
`1.0.4` → 1000499, `1.0.5-rc.1` → 1000501. Minor, patch and pre-release numbers stay below 100
(99 for the pre-release); the build fails otherwise. Use one pre-release label per version (`rc`):
the label itself is not ordered, only its number.

## The signing key

Every release is signed with one key: `~/.android-keys/spotless-release.jks` (RSA 4096, alias
`spotless`, valid until 2054), passwords in `~/.android-keys/spotless-release.properties`. Both
are outside every repo and must never be committed.

**Back the two files up** (password manager attachment plus an offline copy). Android refuses an
update whose signature differs from the installed app's, so if the key is lost no installed copy
can ever be updated again: every user would have to uninstall (losing their data) and reinstall.

Certificate SHA-256 (public; `scripts/ci/android-dist.sh` checks every release APK against it):
`c533df43de6512f9429fb1cdcc6167b1b6327c8fb0c7abbbc74f7c3ea7d4aa1b`

### Repository secrets (one time)

```bash
set -a; . ~/.android-keys/spotless-release.properties; set +a
base64 -i "$ANDROID_KEYSTORE_FILE" | gh secret set ANDROID_KEYSTORE --repo fjenn/spotless
gh secret set ANDROID_KEYSTORE_PASSWORD --repo fjenn/spotless --body "$ANDROID_KEYSTORE_PASSWORD"
gh secret set ANDROID_KEY_ALIAS         --repo fjenn/spotless --body "$ANDROID_KEY_ALIAS"
gh secret set ANDROID_KEY_PASSWORD      --repo fjenn/spotless --body "$ANDROID_KEY_PASSWORD"
```

| Secret | Contents |
|---|---|
| `ANDROID_KEYSTORE` | base64 of `spotless-release.jks` |
| `ANDROID_KEYSTORE_PASSWORD` | the keystore's password |
| `ANDROID_KEY_ALIAS` | `spotless` |
| `ANDROID_KEY_PASSWORD` | the key's password (PKCS12: the same as the keystore's) |

`release-android.yml` fails without them. `android.yml` (the test build) works without: its
release APKs are then debug-signed and say so in the run summary.

## Build and test in the cloud

[`android.yml`](../.github/workflows/android.yml): Actions › Android › Run workflow, or push a
branch named `ci/android…`. On Linux it builds the Rust core for all three ABIs in release, runs
the JVM unit tests, builds the release and debug APKs (per ABI + universal), checks signature,
ABIs, 16 KB alignment and size, then on x86_64 emulators (API 35 and API 26) runs the core's live
instrumented test and `scripts/verify-android-playback.sh`. Each emulator job keeps the logcat,
the core's log, `encore.log`, screenshots and the test reports as an artifact. Run it on the
commit before tagging: a release build does not run the emulator tests.

## Local release build

```bash
scripts/build-android-core.sh --abi arm64-v8a --release       # a Mac builds arm64; CI builds all three
set -a; . ~/.android-keys/spotless-release.properties; set +a  # ANDROID_KEYSTORE_FILE, …_PASSWORD, ANDROID_KEY_ALIAS, ANDROID_KEY_PASSWORD
(cd android && ./gradlew :app:assembleRelease -PabiSplits=arm64-v8a)
ABIS=arm64-v8a REQUIRE_RELEASE_KEY=true scripts/ci/android-dist.sh "$(jq -r .version src-tauri/tauri.conf.json)" ../dist
```

The four values are read from the environment or from Gradle properties (`-P…`,
`~/.gradle/gradle.properties`). Without `ANDROID_KEYSTORE_FILE` a release build is debug-signed.
Without `-PabiSplits` there is one APK with whatever ABIs are in `android/core/src/main/jniLibs`.

## In-app updates

The desktop app updates through Tauri's updater; a sideloaded APK does it itself
(`app/src/main/java/app/spotless/app/Updater.kt`, the banner in `shell/UpdateBanner.kt`, the rows in
Settings › About). iOS does nothing (TestFlight / AltStore update it).

1. **Check** on app open and every 6 h (as `ui/src/lib/updater.svelte.ts`; skipped when the
   `update_banner` setting is `false`, and in debug builds): `GET
   https://api.github.com/repos/fjenn/spotless/releases/latest`. `tag_name` minus `v` is the
   version; compared with `BuildConfig.VERSION_NAME` by the rules of `ui/src/lib/version.ts`.
   Only a newer version counts (Android cannot downgrade, so no rollback).
2. **The asset** is `Spotless-<version>-android-<arm64|armv7|x86_64>.apk` for
   `Build.SUPPORTED_ABIS[0]`, else `…-universal.apk`. No Android asset, or no `SHA256SUMS`, on the
   release: no update.
3. **Shown** as the desktop's banner and in Settings › About with the same words: "Version
   {version} is available." with **Install** / **Later**, "Installing…" while it runs; "Update
   notifications", "Check for updates" / "Checking for updates..." / "You're up to date." /
   "Update check failed: …" (`ui/src/lib/locales/en.json`).
4. **Download** on Install into `cacheDir/updates/`, and its SHA-256 is checked against the
   release's `SHA256SUMS` before anything else sees the file. A mismatch deletes it: "Update
   failed: The download doesn't match its checksum."
5. **Install**: the verified file goes to the system's installer through the app's FileProvider
   (`ACTION_VIEW`, `application/vnd.android.package-archive`). Manifest:
   `REQUEST_INSTALL_PACKAGES`. If `packageManager.canRequestPackageInstalls()` is false, the app
   first opens `Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES` for itself and goes on when it is back
   in front.
6. **Trust**: the checksum ties the file to the release, and the system installs it only when it
   is signed with the same key as the installed app and its `versionCode` is higher. The file is
   deleted at the next launch.

Checking it on an emulator, without the network (debug builds only): put a release JSON, the APK
(built with a higher `-PappVersion`) and a `SHA256SUMS` in the app's `files/` (`adb shell run-as`),
with `file://` URLs as `browser_download_url`, and launch with
`--es updateFeed file:///data/user/0/<package>/files/rel/latest.json` (`--es updateVersion 1.0.0`
pretends to be that version).

## If a run fails

- **Tag does not match the app version**: as for the other platforms (docs/RELEASING.md).
- **"not signed with the production key"**: the secrets hold another keystore; set them again.
- **Over the size budget**: `MAX_ABI_MB` / `MAX_UNIVERSAL_MB` in `scripts/ci/android-dist.sh`.
- **Emulator tests**: download the `android-emulator-api<N>` artifact (`core-test-log.txt`,
  `playback-*.txt`, the screenshots). Both tests are live against YouTube; re-run once before digging.
