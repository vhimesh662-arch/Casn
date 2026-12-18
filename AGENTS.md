# AGENTS.md

Guidance for agents working on Caption Studio (temporary name; package `com.captionstudio.app`).

## Environment & verification

- Development runs in Termux on arm64 Android with **no JDK, Gradle, or Android SDK installed**. Official Android SDK build tools are x86_64-only, and termux.net downloads are extremely slow (installing 105 MB `openjdk-21` times out). Do not try to run `./gradlew` locally or set up a local SDK.
- There is no local compiler. Builds and tests happen only in GitHub Actions (`.github/workflows/android.yml`): a push to `main` or a PR runs `:core:model:test` and `:data:models:testDebugUnitTest`, then `:app:assembleDebug`, and uploads the `caption-studio-debug-apk` artifact.
- Commands must match CI: `bash gradlew :core:model:test :data:models:testDebugUnitTest --stacktrace` and `bash gradlew :app:assembleDebug --stacktrace`. Single test: `bash gradlew :core:model:test --tests "com.captionstudio.core.model.FormattersTest" --stacktrace` (use `:data:models:testDebugUnitTest --tests ...` for advisor tests). There are no instrumentation tests.
- CI installs NDK `27.0.12077973` and CMake `3.22.1`, then fetches whisper.cpp `v1.9.6` source into `speech/host/src/main/cpp/whisper.cpp` before building. That directory is not committed.
- Until a CI run is green, treat the code as uncompiled. Before using a framework API, verify its signature/version against the pinned Maven artifact sources/POMs (Google Maven, Maven Central) rather than guessing. Never claim a build or test passed unless CI actually ran it.

## Toolchain (pinned in `gradle/libs.versions.toml`)

- AGP 8.13.2, Kotlin 2.2.21, Gradle wrapper 8.14.9, Compose BOM 2025.12.01 (Compose 1.10.0 / Material3 1.4.0), Media3 1.8.0, Lifecycle 2.9.4, Activity 1.11.0, Navigation 2.9.6, WorkManager 2.12.0, coroutines 1.10.2, Vosk Android 0.3.47, JUnit 4.13.2.
- Java 17 bytecode; CI runs JDK 21. `compileSdk`/`targetSdk` 36, `minSdk` 26.
- Add or upgrade dependencies only through the version catalog and reference them as `libs.*` in module `build.gradle.kts` files. `settings.gradle.kts` uses `FAIL_ON_PROJECT_REPOS`, so never add repository URLs to module build files.

## Architecture & module boundaries

- Modules: `:app`, `:core:model`, `:core:designsystem`, `:feature:home`, `:feature:video`, `:feature:live`, `:feature:models`, `:data:models`, `:speech:api`, `:speech:host`.
- `:app` — `MainActivity` entry point and the **only** module that knows Navigation Compose (`CaptionStudioApp.kt`, `navigation/AppDestination.kt`). New screens get a route here. `CaptionStudioApplication` skips background maintenance work in the `:speech` process.
- `:feature:*` modules must not depend on each other or on Navigation; features depend on `:core:model`, `:core:designsystem`, and as needed `:data:models` / `:speech:api`. Screens take callbacks from `:app` and own their `ViewModel` + immutable `UiState` exposed as `StateFlow` and read with `collectAsStateWithLifecycle()`.
- `:core:model` is pure Kotlin/JVM with no Android imports: `CaptionLanguage`, `VideoAssetInfo`, `CaptionCue`/`CaptionDocument`, `SpeechEngineType`, cue builders, SRT export, formatters.
- `:core:designsystem` owns all theme tokens and reusable UI. Use `MaterialTheme.colorScheme` / `MaterialTheme.typography` for standard Material roles and `StudioTheme.colors` only for fields declared in `StudioColors` (it is an extended palette; it has no Material roles like `primaryContainer`). Reuse components from `components/` (including `EngineOptionList`) and icons via `CaptionIcons` before adding new ones.
- Fonts are bundled Manrope TTFs in `core/designsystem/src/main/res/font/` (OFL license file alongside); no downloadable fonts.
- `:data:models` — `SpeechModelCatalog` (pinned URLs/sizes/SHA-256), `ModelStorage` (`filesDir/models/<id>`, `.verified` marker, `filesDir/model-downloads/`), `ModelDownloadWorker` (resumable HTTP Range download, size + SHA-256 verification, safe unzip, WorkManager foreground dataSync work), `ModelRepository` (StateFlow of `ModelStatus`), `DeviceProfiler`, `EngineAdvisor`, `ModelsWorkScheduler`, `CompatibilityCheckWorker`.
- `:speech:api` — Messenger protocol (`SpeechProtocol`), `SpeechPayloadCodec`, `SpeechEngineClient` (binds explicit `SpeechHostService` in `:speech` process, single active session), `VideoCaptionController`/`LiveCaptionController` (app-process StateFlow stores that survive navigation), `VideoCaptionService` (dataSync foreground service; decodes audio to 16 kHz mono PCM16 and streams it to host), `LiveCaptionService` (microphone foreground service; captures 16 kHz PCM16 for Vosk/Whisper, built-in recognizer handles its own mic), `VideoAudioDecoder`, `SpeechAudio`/resampler, notifications.
- `:speech:host` — `SpeechHostService` runs in `:speech`, enforces one active session, dispatches engine callbacks via Messenger, and frees engines on end/cancel. Engines: `AndroidSpeechHostEngine` (API 31+ on-device recognizer, live only, main looper), `VoskHostEngine`, `WhisperHostEngine` + `WhisperNative` JNI. Whisper file mode streams PCM to a cache file and transcribes 25 s chunks on a worker thread; live mode transcribes 5 s chunks; both skip silence via RMS threshold and report progress.
- `:speech:host/src/main/cpp` — `CMakeLists.txt` builds whisper.cpp statically into `libwhisper_jni.so` (`arm64-v8a`), linking `log`; `whisper_jni.cpp` exposes init/free/transcribe returning JSON segments.

## Current product state — do not fake features

- Real on-device engines, microphone capture, WorkManager downloads, and foreground services are implemented. Do not reintroduce placeholder notices or fake listening/transcription states.
- Hard product requirements (keep enforcing):
  - Offline-first, no paid cloud AI APIs.
  - Only one speech engine loaded in RAM at a time; release engine/model memory when not in use (host enforces single session and frees on end/cancel).
  - Verify model integrity after every download; never re-download a verified model; allow users to delete models.
  - Silent periodic compatibility checks; adapt to heat and low RAM (`DeviceProfiler`, `EngineAdvisor`, warm notices, Whisper disabled while overheating and warned below 6 GB RAM).
  - Downloads, video processing, and live capture must use WorkManager / foreground services; maintain required foreground service types (`dataSync` for downloads/video, `microphone` for live) and permissions.
- User-facing copy stays plain and friendly; never expose technical diagnostics, engine internals, or AI engine settings to normal users. Display names are Phone Voice, Lite Offline, Studio Accuracy.
- Backup rules exclude `models/` and `model-downloads/` from cloud backup and device transfer (`app/src/main/res/xml/`).
- Keep the `SystemForegroundService` manifest override with `foregroundServiceType="dataSync"` and pass `FOREGROUND_SERVICE_TYPE_DATA_SYNC` in `ForegroundInfo`; both are required on Android 14+.

## Conventions & gotchas

- Media3 `UnstableApi` is an AndroidX opt-in marker: annotate with `@androidx.annotation.OptIn(UnstableApi::class)`. Kotlin's `@OptIn(UnstableApi::class)` does not compile with it.
- Speech host callbacks from worker threads must be posted to the host handler before touching the active session. `RecognitionListener` requires `onEvent(Int, Bundle?)` in addition to the standard callbacks.
- Do not run WorkManager initialization or periodic scheduling from the `:speech` process; `CaptionStudioApplication` guards by process name.
- Audio format shared with engines is 16 kHz, mono, signed 16-bit little-endian PCM.
- Deferred non-blocking polish goes in `MINOR_ISSUES.md`; fix build breakers, data loss, security issues, and hard product-requirement violations immediately instead of deferring them.
- UI copy is hardcoded English for now; localization is tracked in `MINOR_ISSUES.md`.
