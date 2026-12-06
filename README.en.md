<p align="right"><a href="README.md">Русский</a> | <strong>English</strong></p>

<div align="center">
  <img src="docs/logo.svg" width="104" height="104" alt="MusicHub">
  <h1>MusicHub — YouTube audio, no video</h1>
  <p><strong>Your favorite tracks, concerts, remixes and podcasts — online and offline, even with the screen off.</strong></p>
  <p>Find the music, hit play and put your phone in your pocket. Save favorites ahead of time to listen on a plane, in the subway or anywhere without internet.</p>
  <p><strong>Audio stream only · Less data · Offline library · No MusicHub account needed</strong></p>
  <p><a href="#installation"><strong>Install MusicHub</strong></a> · <a href="#gallery">See the interface</a></p>
  <p>
    <img src="https://img.shields.io/badge/version-0.2.11-75E6B5?style=flat-square" alt="Version 0.2.11">
    <img src="https://img.shields.io/badge/Android-8.0%2B-3DDC84?style=flat-square&logo=android&logoColor=white" alt="Android 8.0+">
    <img src="https://img.shields.io/badge/APK-14.1_MB-75E6B5?style=flat-square" alt="APK 14.1 MB">
  </p>
</div>

---

## Gallery

<p align="center">
  <img src="docs/images/search.webp" width="240" alt="Fast music search in MusicHub">
  <img src="docs/images/player.webp" width="240" alt="The MusicHub audio player">
  <img src="docs/images/library.webp" width="240" alt="The MusicHub offline library">
</p>

<p align="center"><sub>Promotional artwork prepared for RuStore from MusicHub screens. Some elements may look different in the current build.</sub></p>

## Why MusicHub?

| | |
| --- | --- |
| **YouTube music in your pocket** | Search for tracks, live performances, remixes, covers and podcasts among the audio streams available on YouTube. |
| **Listen with the screen off** | Lock your phone or switch to another app — the music keeps playing. Control it from the notification and your headset. |
| **Save mobile data** | MusicHub fetches audio without the video stream. Saved tracks play from a local file, with no need to download the audio again. |
| **Take your music on the road** | Save tracks you're allowed to keep ahead of time and listen with no connection. Your local library is always available on the device. |
| **Build your own library** | Cover art, queues, sorting, shuffle, repeat and remembered playback position. |
| **Start right away** | No separate MusicHub account, no server of your own, no fiddly setup. |
| **In your language** | The interface is available in English and Russian and follows your phone's language; on Android 13+ you can pick it just for MusicHub (Settings → Apps → MusicHub → Language). |

**One search. One tap to play. All your saved music at hand.**

## Start listening

1. Find a track on the “Search” tab.
2. Tap it to start listening.
3. Tap “Save” if you want to listen to the track offline.

### Everything for comfortable listening

- A convenient player with cover art, a mini player and precise seeking.
- Dark, light and system themes.
- Sorting and a configurable number of search results: 10, 20, 30 or 50.
- Optional auto-save, storage management and download statistics.
- The track, position and queue are restored after the app restarts.

Online audio availability depends on your network and on whether the particular stream is available. Only save content you have the appropriate permission for.

<p align="center"><a href="#installation"><strong>Install on Android →</strong></a></p>

## Installation

### From a prebuilt APK

A signed installation APK for version 0.2.11 has been prepared. Once published, it will be available under [Releases](../../releases). Details of the verified file: [release notes](docs/RELEASE_NOTES.en.md) and [SHA-256](docs/releases/v0.2.11.sha256). Until the file appears in Releases, use the APK provided by the developer or build it yourself following the instructions below.

1. Copy the APK to your Android device (Android 8.0 or newer).
2. Open the file and allow installs from that source if Android asks.
3. Install and launch MusicHub.

To install over USB, enable developer options and USB debugging, connect the phone and confirm the authorization prompt.

### From source — quick start

On macOS or Linux:

```bash
git clone https://github.com/Trelamid/MusicHub.git
cd MusicHub
make plan
make run
```

A private repository requires GitHub access. If you already have a copy, run `git pull --ff-only` and `make run`.

`make run` sets up the tools, runs the JVM tests, builds a debug APK, installs it on the connected phone and opens MusicHub.

If everything you need is already downloaded:

```bash
make run OFFLINE=1
```

---

## For developers

[Building](#building) · [RuStore release](#rustore-release) · [Architecture](#architecture) · [Version history](CHANGELOG.md)

## Building

<p>
  <img src="https://img.shields.io/badge/Kotlin-2.3.21-7F52FF?style=flat-square&logo=kotlin&logoColor=white" alt="Kotlin">
  <img src="https://img.shields.io/badge/Jetpack-Compose-4285F4?style=flat-square&logo=jetpackcompose&logoColor=white" alt="Jetpack Compose">
</p>

### Requirements

| Component | Version |
| --- | --- |
| JDK | 17 |
| Gradle | 8.13 |
| Android Gradle Plugin | 8.13.2 |
| Kotlin / KSP | 2.3.21 / 2.3.15 |
| Android SDK | compile SDK 36.1, target SDK 36 |
| SDK Build Tools | 35.0.0 |
| Minimum Android | 8.0 (API 26) |

Automatic setup requires Make, Bash, Python 3, curl, unzip and tar. macOS (Intel/Apple Silicon) and Linux x86-64 are supported; Linux ARM requires a compatible SDK that is already installed. The script reuses existing Android Studio components, Unity Android Build Support and local caches. You don't need to install Android Studio, the NDK, the emulator or system images.

### Debug APK

```bash
make build
```

Output: `app/build/outputs/apk/debug/app-debug.apk`. The file is signed with a debug key and is suitable for local testing and for copying to another device.

```bash
make install APK=app/build/outputs/apk/debug/app-debug.apk
```

To open the APK folder on macOS: `open app/build/outputs/apk/debug`.

### Developer commands

| Command | Purpose |
| --- | --- |
| `make plan` | Checks JDK, SDK, Gradle and caches without downloading anything |
| `make setup` | Sets up the tools and checks the Gradle version |
| `make build` | Builds the debug APK |
| `make release` | Tests, release build, signing with the permanent key and APK verification |
| `make run` | Tests, build, install and launch |
| `make install APK=/path/to/app.apk` | Installs a prebuilt APK and launches it via ADB without building |
| `make test` | JVM tests |
| `make check` | JVM tests, Android Lint and a debug build |
| `make tools-test` | Tests for the setup and build script |
| `make device-test` | Instrumented tests on a connected device |
| `make live-test MUSICHUB_LIVE_QUERY="test query"` | Checks real search and audio metadata with network access |

<details>
<summary><strong>Tool setup and offline mode</strong></summary>

- `OFFLINE=1` uses only the SDK, JDK, Gradle and dependencies already available; if anything is missing, it exits with an error. It is not a network sandbox for third-party scripts.
- If components are missing, run the build with internet access. The exact size of the missing Maven dependencies cannot be determined in advance.
- `ANDROID_HOME`, `JAVA_HOME`, `GRADLE_HOME`, `UNITY_EDITOR_ROOT`, `UNITY_ANDROID_PLAYER`, `ANDROID_STUDIO_HOME` let you point to existing tools.
- The SDK path in `local.properties` must match an explicitly set `ANDROID_HOME`.
- If you have already read and accepted the Android SDK licenses, you can use `make run ACCEPT_ANDROID_LICENSES=1`.
- To choose a phone: `make run ANDROID_SERIAL=SERIAL`. To install a prebuilt APK, you can set `ADB=/path/to/adb` without the full SDK.
- When running Gradle directly, use JDK 17 and the Android SDK reported by `make plan`. On Windows with JDK/SDK configured, you can use `gradlew.bat :app:assembleDebug`; the Make script targets macOS/Linux.

</details>

## RuStore release

Publishing requires an APK signed with the permanent release key. Current version: **0.2.11**, `versionCode = 16`, package `com.musichub`.

```bash
make release
```

If the key `~/MusicHub-release.jks` (alias `musichub`) exists, the command automatically builds and verifies the signed APK. Output: `app/build/outputs/signed/MusicHub-v0.2.11.apk`. If the key hasn't been created yet, first follow the key creation step in the guide. To build from the local cache, use `make release OFFLINE=1`.

**[Full guide: key, build, APK signing and publishing to RuStore →](docs/RELEASE.en.md)**

> Don't publish a debug APK in place of the release one. For updates, keep using the same signing key and increment `versionCode`. Uninstalling the debug version before installing an APK with a different certificate will delete the local library and settings.

## Architecture

```mermaid
flowchart TD
    UI["Jetpack Compose · Material 3"] --> VM["ViewModel / MediaController"]
    VM --> PS["Media3 · PlaybackService"]
    VM --> DL["WorkManager · Downloads"]
    VM --> EX["Extractor · YouTube"]
    PS --> LIB["Room · Local audio"]
    PS --> EX
    DL --> EX
    DL --> LIB
    EX --> HTTP["OkHttp · HTTPS audio"]
    VM --> DS["DataStore · Settings / playback state"]
```

| Module | Responsibility |
| --- | --- |
| [app](app/) | Compose, Media3, playback service, Room, WorkManager, DataStore, diagnostics |
| [core](core/) | Kotlin models, queue, sorting, pagination, calculations and audio transfer |
| [extractor](extractor/) | NewPipeExtractor v0.27.1, audio stream selection and verifiable fallback extraction of public audio |
| [scripts](scripts/) | Environment setup, building and installing on a device |

Downloads support adaptive HTTP Range requests and reuse of verified chunks. Up to four requests per track, one active track download at a time. The playback cache is limited to 96 MiB; permanent saves are stored separately. Downloading protected or unavailable streams is not guaranteed.

## Diagnostics and testing

If something goes wrong, open **Settings → Export logs**, save the TXT file and attach it to your message to the developer. Logs are stored locally, up to 5 MB, and are never sent automatically. They exclude track titles, search queries, cookies, signed URLs and exception messages.

```bash
make check
make tools-test
make device-test
```

Instrumented tests use generated WAV files, temporarily change the queue and restore it in a paused state. Run them on a test device.

To check memory and battery usage:

```bash
adb shell dumpsys meminfo com.musichub
adb shell dumpsys batterystats --charged com.musichub
```

Test results and known limitations of the current version: [RELEASE_READINESS.md](RELEASE_READINESS.md). GitHub Actions is not set up. A full build and acceptance testing on Android must be done before publishing.

## Documentation

- [Changelog](CHANGELOG.md)
- [Specification and agreed additions](REQUIREMENTS.en.md)
- [Release readiness and verified scenarios](RELEASE_READINESS.md)
- [Building and signing a release for RuStore](docs/RELEASE.en.md)

## Distribution

Only use content you are allowed to play and save. Before distributing, review the applicable YouTube terms, copyright, store requirements and the license obligations of [NewPipeExtractor (GPL-3.0)](https://github.com/TeamNewPipe/NewPipeExtractor). No claims are made about the app's availability in RuStore or about passing moderation.

<div align="center">
  <sub>MusicHub · Android · Kotlin · Jetpack Compose</sub>
</div>
