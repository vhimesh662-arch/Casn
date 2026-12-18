# Caption Studio

Offline-first Android caption app for **Video Auto Captions** and **Live Captions**.
Everything runs on-device with no paid cloud AI service.

## What works now

- **Video captions**: pick a video, preview it, choose a language, make sure the required packs are ready, and run the automatic six-stage pipeline in a foreground service: Phone Voice → Studio Accuracy (Whisper) → Lite Offline (Vosk) → transcript comparison/fusion → final captions → burned-in video export.
  - Each engine's raw result is kept; if an engine is unavailable, skipped, or fails, the remaining engines still run and the stage shows a plain-language reason.
  - The video's audio is decoded once to a 16 kHz mono PCM cache shared by all engines and removed on success, failure or cancel; the original video is never changed.
  - Fusion aligns words across engines, votes on uncertain words and produces readable captions with uncertainty flags.
  - Export burns the final captions into a new MP4 while keeping the source resolution, aspect ratio, audio quality and A/V sync. Finished videos stay in app storage (`filesDir/exports`) and can be shared, saved to Gallery (`Movies/Caption Studio`, Android 10+), or saved anywhere with the system file picker; failed or cancelled exports can be retried without re-running speech recognition. A copy/share-as-SRT option remains available.
- **Live captions**: choose a caption option and language, request microphone access, start/stop live listening in a microphone foreground service, follow partial and final captions, and clear the transcript.
- **Language packs**: resumable WorkManager downloads with pinned size and SHA-256 verification, integrity markers so verified packs are never downloaded again, verification of required Whisper and language Vosk packs before video processing, deletion from the app, and backup exclusion for model and export data.
- **Device-aware advice**: the app recommends the best option for the current phone and shows plain-language warnings for heat and low RAM (Studio Accuracy is skipped while the phone is overheating and a low-RAM warning appears below 6 GB; Phone Voice is skipped with a notice when unavailable).

### Caption options

| Friendly name | Engine | Best for | Notes |
| --- | --- | --- | --- |
| Phone Voice | Android on-device `SpeechRecognizer` (API 31+) | Instant live captions; first video stage when available | No download; video file mode needs API 33+; skipped with a notice when unavailable |
| Lite Offline | Vosk small models | Videos and live on most phones | English and Hindi packs; default recommendation; last video stage |
| Studio Accuracy | whisper.cpp tiny model via JNI | Best accuracy on strong phones | Multilingual; middle video stage; skipped while the phone is overheating and warned below 6 GB RAM |

The isolated `:speech` host process keeps a single active session and releases the
engine and model (confirmed by a release barrier) before the next stage runs or
cleanup completes. Video processing runs all three engines in fixed order
(Phone Voice → Studio Accuracy → Lite Offline), then fuses the transcripts and
exports a burned-in copy; live captions keep their single chosen engine.

## Module map

| Module | Responsibility |
| --- | --- |
| `:app` | Application entry, navigation, manifest, startup wiring |
| `:core:model` | Pure Kotlin domain models, cue builders, transcript fusion, SRT export, formatters |
| `:core:designsystem` | Theme tokens, icons, shared Compose components |
| `:feature:home` | Home screen and feature entry points |
| `:feature:video` | Video picker, preview, setup, progress and captions result |
| `:feature:live` | Live caption stage, permissions, transcript and setup |
| `:feature:models` | Language packs management screen |
| `:data:models` | Pack catalog/storage, download worker, repository, device profiler, advisor, periodic compatibility checks |
| `:speech:api` | Speech protocol, host client, controllers, foreground services, single-pass audio decode cache, Media3 burn-in exporter |
| `:speech:host` | `:speech` process service plus Android Speech, Vosk and Whisper engines/JNI with release barrier |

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

- Last pushed debug build and unit tests passed in CI; the six-stage video
  pipeline, fusion integration, burn-in export and sharing/saving changes are
  awaiting their CI build and on-device runtime validation across Android
  versions and devices.
- UI copy is hardcoded English for now; localization is pending.
- Release minification/R8 rules and instrumentation tests are not set up yet.
- See `MINOR_ISSUES.md` for deferred polish and `AGENTS.md` for developer notes.

## Fonts and licenses

Manrope is bundled under the SIL Open Font License 1.1
(`core/designsystem/src/main/assets/licenses/OFL-Manrope.txt`).
