# Building the Android app locally

The cloud container this app has been built in is ephemeral, and it has no
Android SDK — every APK so far came from GitHub Actions. Moving to a local
machine changes two things: builds stop depending on CI, and you get the
things a container cannot give you at all — an emulator, a device over USB,
`logcat`, and a debugger.

Nothing needs exporting. Every source file is in git; the only things not in
the repo are fetched by a script or belong to you already (see §5).

## 1. Get the code

```bash
git clone https://github.com/arrik1-crypto/meetily.git
cd meetily
git checkout claude/meeting-summarizer-android-apk-41ewdo
```

A full clone is several hundred MiB — the history carries the APK of every
build up to 3.24.0-beta1. If you only want to build, `git clone --depth 20` is
much smaller and loses nothing you need.

The commands of §3 and §5 are written for the repository's root folder;
`./gradlew` runs in `android/`.

## 2. Prerequisites

Exact versions, taken from the build files rather than guessed:

| Tool | Version | Notes |
|---|---|---|
| JDK | **17** (Temurin) | what CI builds with, and AGP 8.10's minimum |
| Gradle | 8.14.8 | Do not install it; `./gradlew` fetches it |
| Android Gradle Plugin | 8.10.1 | from `build.gradle.kts` |
| Kotlin | 2.0.21 | |
| Android SDK Platform | **36** | compileSdk and targetSdk |
| Build-tools | 35.x | |
| NDK | **27.0.12077973** | exact — whisper.cpp/llama.cpp are compiled |
| CMake | **3.22.1** | exact |

Android Studio (Meerkat Feature Drop, 2024.3.2, or newer: older ones do not
open AGP 8.10 projects) installs all of it through
**SDK Manager → SDK Tools**; tick *NDK (Side by side)* and *CMake* and pick
those versions. Command-line only:

```bash
sdkmanager "platforms;android-36" "build-tools;35.0.0" \
           "ndk;27.0.12077973" "cmake;3.22.1"
```

Then point Gradle at the SDK — create `android/local.properties`:

```properties
sdk.dir=/absolute/path/to/Android/sdk
```

That file is gitignored and must stay that way.

## 3. Fetch the native libraries

sherpa-onnx ships as prebuilt `.so` files that are **not** in the repo:

```bash
bash android/scripts/fetch_sherpa_libs.sh
```

Downloads the v2.0.3 Android release, checks it against the SHA-256 pinned in
the script, and installs `arm64-v8a` and `x86_64` into
`app/src/main/jniLibs/`. Run once; it no-ops while `jniLibs/sherpa-onnx.stamp`
records the pinned version, and replaces libraries from any other version.
`python3 android/scripts/check_sherpa_jni.py` then checks them against the
vendored Kotlin API (CI runs both).

## 4. Build

```bash
cd android
./gradlew testReleaseUnitTest     # the same tests CI gates on
./gradlew assembleRelease         # release APK
./gradlew installDebug            # build + install to a connected device
```

The first build compiles whisper.cpp and llama.cpp from source via CMake and
downloads both at configure time — expect 10–20 minutes and a working
network. Later builds are incremental and quick.

Output: `android/app/build/outputs/apk/release/`.

The unit tests run on your computer, not on a phone. They read JSON with
Android's own code, as the app does on a phone.

After changing an entry of a model catalogue (the `*Models.kt` files), run
`python3 android/scripts/model_hashes.py` from the repository's root folder.
It looks up every model file at its publisher and ends with an error when one
is not the file its entry names. The `Model hashes` workflow does the same on
GitHub when such a change is pushed.

A build you make yourself names no commit. From 3.25.0-beta2 a CI build adds
it to the version in crash, bug and AI reports (", build 1a2b3c4"), because
two builds can carry the same version.

## 5. Signing

Release builds are signed from **your** keystore, which is deliberately not
in this repository and never should be. Create `android/keystore.properties`:

```properties
storeFile=upload.keystore
storePassword=...
keyAlias=...
keyPassword=...
```

`storeFile` is resolved relative to `android/`. The same four values can be
supplied as `MEETILY_KEYSTORE_FILE`, `MEETILY_KEYSTORE_PASSWORD`,
`MEETILY_KEY_ALIAS`, `MEETILY_KEY_PASSWORD` instead — the properties file
wins where both exist.

`.gitignore` already excludes `keystore.properties`, `*.keystore`, `*.jks`
and `upload.keystore`. Do not relax that.

**With no keystore configured, AGP signs with a debug key** and the result
cannot be installed over an existing build — Android rejects it as a
certificate mismatch and the only way through is uninstalling, which erases
the app's data. Verify what you built before sideloading:

```bash
/absolute/path/to/Android/sdk/build-tools/35.0.0/apksigner \
  verify --print-certs path/to/app-arm64-v8a-release.apk
```

`apksigner` checks the signature and prints the certificate; for an APK
changed after it was signed it prints "DOES NOT VERIFY". The line "Signer #1
certificate SHA-256 digest" must hold the SHA-256 of the certificate you
generated: `keytool -list -v -keystore android/upload.keystore` shows that
one, in capitals and with colons, where `apksigner` writes small letters
without colons. Anything else means the debug fallback was used. For an APK
you downloaded, compare the line with the fingerprint in
[android/PLAY_RELEASE.md](android/PLAY_RELEASE.md), section 1.

`python3 android/scripts/apk_cert.py path/to/app-arm64-v8a-release.apk`
prints the fingerprint in keytool's form without the SDK. It does not check
the signature, so use it for an APK you built yourself, not for one from
somewhere else. From 3.25.0-beta2 it prints REFUSED and the reason when the
certificate can be read in more than one way.

## 6. What this buys you that CI cannot

- **Run on a real device**: `./gradlew installDebug`, then
  `adb logcat -s meetily_native meetily_ggml meetily_llama meetily_whisper
  meetily_vad meetily_clearvoice SherpaEmbedder` (or `adb logcat
  --pid=$(adb shell pidof com.recap.mobile)` for everything). Whisper's
  encoder-pass counter, which native library loaded and the audio pipeline
  log here — the only way to see them.
- **Screenshots**: `adb exec-out screencap -p > screen.png`.
- **Profiling**: Android Studio's profiler for the ANR-prone paths.
- **Fast iteration**: no push, no CI wait, no APK download.

Keep pushing to the same branch — the CI workflow still builds the APK on
every push touching `android/**` and publishes it on the GitHub Releases page
(the prerelease `v<versionName>`), which stays useful for sharing installable
builds. From 3.25.0-beta1 it no longer commits the APK to the branch.

## 7. Running Claude Code locally

```bash
npm install -g @anthropic-ai/claude-code
cd meetily
claude
```

It picks up `CLAUDE.md` and the repo automatically. The practical difference
from the web session: a local run can execute the Gradle build, install to a
device and read `logcat`, so it can verify a change actually works instead of
inferring it from a green CI run.
