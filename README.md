# Caption Studio

Offline-first Android caption app for **Video Auto Captions** and **Live Captions**.
Everything runs on-device with no paid cloud AI service.

## What works now

- **Video captions**: pick a video, preview it, choose a language and caption option, download a language pack if needed, generate captions in a foreground service with progress and cancel, review timed captions, and copy or share the result as SRT.
- **Live captions**: choose a caption option and language, request microphone access, start/stop live listening in a microphone foreground service, follow partial and final captions, and clear the transcript.
- **Language packs**: resumable WorkManager downloads with pinned size and SHA-256 verification, integrity markers so verified packs are never downloaded again, deletion from the app, and backup exclusion for model data.
- **Device-aware advice**: the app recommends the best option for the current phone and shows plain-language warnings for heat and low RAM.

### Caption options

| Friendly name | Engine | Best for | Notes |
| --- | --- | --- | --- |
| Phone Voice | Android on-device `SpeechRecognizer` (API 31+) | Instant live captions | No download; live only; shown only when available on the phone |
| Lite Offline | Vosk small models | Videos and live on most phones | English and Hindi packs; default recommendation |
| Studio Accuracy | whisper.cpp tiny model via JNI | Best accuracy on strong phones | Multilingual; selectable with a warning below 6 GB RAM, disabled while the phone is overheating |

The isolated `:speech` host process keeps a single active session and releases the
engine and model when a session ends or is cancelled.

## Module map

| Module | Responsibility |
| --- | --- |
| `:app` | Application entry, navigation, manifest, startup wiring |
| `:core:model` | Pure Kotlin domain models, cue builders, SRT export, formatters |
| `:core:designsystem` | Theme tokens, icons, shared Compose components |
| `:feature:home` | Home screen and feature entry points |
| `:feature:video` | Video picker, preview, setup, progress and captions result |
| `:feature:live` | Live caption stage, permissions, transcript and setup |
| `:feature:models` | Language packs management screen |
| `:data:models` | Pack catalog/storage, download worker, repository, device profiler, advisor, periodic compatibility checks |
| `:speech:api` | Speech protocol, host client, controllers, foreground services, audio decode |
| `:speech:host` | `:speech` process service plus Android Speech, Vosk and Whisper engines/JNI |

Feature modules never depend on each other or on Navigation; `:app` connects them.
The host process is declared in `speech/host/src/main/AndroidManifest.xml` and
runs as `:speech`.

## Build and CI

Local work can be done in Termux, but official builds run on x86_64 Linux through
GitHub Actions (`.github/workflows/android.yml`) because the Android SDK build
tools are not distributed for Linux-arm64.

CI installs NDK `27.0.12077973` and CMake `3.22.1`, downloads whisper.cpp
`v1.9.6` source into `speech/host/src/main/cpp/whisper.cpp`, runs:

```bash
bash gradlew :core:model:test :data:models:testDebugUnitTest --stacktrace
bash gradlew :app:assembleDebug --stacktrace
```

and uploads the `caption-studio-debug-apk` artifact. Native libraries are built
for `arm64-v8a` only.

## Status and limitations

- Debug APK builds and unit tests pass in CI; on-device runtime validation across
  Android versions and devices is still in progress.
- UI copy is hardcoded English for now; localization is pending.
- Release minification/R8 rules and instrumentation tests are not set up yet.
- See `MINOR_ISSUES.md` for deferred polish and `AGENTS.md` for developer notes.

## Fonts and licenses

Manrope is bundled under the SIL Open Font License 1.1
(`core/designsystem/src/main/assets/licenses/OFL-Manrope.txt`).
