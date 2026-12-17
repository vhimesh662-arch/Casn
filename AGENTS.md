# AGENTS.md

Guidance for agents working on Caption Studio (temporary name; package `com.captionstudio.app`).

## Environment & verification

- Development runs in Termux on arm64 Android with **no JDK, Gradle, or Android SDK installed**. Official Android SDK build tools are x86_64-only, and termux.net downloads are extremely slow (installing 105 MB `openjdk-21` times out). Do not try to run `./gradlew` locally or set up a local SDK.
- There is no local compiler. Builds and tests happen only in GitHub Actions (`.github/workflows/android.yml`): a push to `main` or a PR runs `:core:model:test`, then `:app:assembleDebug`, and uploads the `caption-studio-debug-apk` artifact.
- Commands must match CI: `bash gradlew :core:model:test --stacktrace` and `bash gradlew :app:assembleDebug --stacktrace`. Single test: `bash gradlew :core:model:test --tests "com.captionstudio.core.model.FormattersTest" --stacktrace`. Only `:core:model` has tests (`FormattersTest`); there are no instrumentation tests yet.
- Until a CI run is green, treat the code as uncompiled. Before using a framework API, verify its signature/version against the pinned Maven artifact sources/POMs (Google Maven, Maven Central) rather than guessing. Never claim a build or test passed unless CI actually ran it.

## Toolchain (pinned in `gradle/libs.versions.toml`)

- AGP 8.13.2, Kotlin 2.2.21, Gradle wrapper 8.14.9, Compose BOM 2025.12.01 (Compose 1.10.0 / Material3 1.4.0), Media3 1.8.0, Lifecycle 2.9.4, Activity 1.11.0, Navigation 2.9.6, JUnit 4.13.2.
- Java 17 bytecode; CI runs JDK 21. `compileSdk`/`targetSdk` 36, `minSdk` 26.
- Add or upgrade dependencies only through the version catalog and reference them as `libs.*` in module `build.gradle.kts` files. `settings.gradle.kts` uses `FAIL_ON_PROJECT_REPOS`, so never add repository URLs to module build files.

## Architecture & module boundaries

- Modules: `:app`, `:core:model`, `:core:designsystem`, `:feature:home`, `:feature:video`, `:feature:live`. Planned but not yet created: `:speech:*` (speech engine host) and `:data:*` (model manager, transcript storage).
- `:app` — `MainActivity` entry point and the **only** module that knows Navigation Compose (`CaptionStudioApp.kt`, `navigation/AppDestination.kt`). New screens get a route here.
- `:feature:*` modules must not depend on each other or on Navigation; they depend only on `:core:model` and `:core:designsystem`. Screens take callbacks from `:app` (`onNavigateBack`, `onOpenVideoCaptions`, …) and own their `ViewModel` + immutable `UiState` exposed as `StateFlow` and read with `collectAsStateWithLifecycle()`.
- `:core:model` is pure Kotlin/JVM with no Android imports: `CaptionLanguage`, `VideoAssetInfo`, `CaptionCue`/`CaptionDocument`, formatters.
- `:core:designsystem` owns all theme tokens and reusable UI. Use `MaterialTheme.colorScheme` / `MaterialTheme.typography` for standard Material roles and `StudioTheme.colors` only for fields declared in `StudioColors` (it is an extended palette; it has no Material roles like `primaryContainer`). Reuse components from `components/` and icons via `CaptionIcons` before adding new ones.
- Fonts are bundled Manrope TTFs in `core/designsystem/src/main/res/font/` (OFL license file alongside); no downloadable fonts.

## Current product state — do not fake features

- This is the UI-shell milestone: no speech engine, no microphone capture, and no permissions in `app/src/main/AndroidManifest.xml`.
- Video's "Generate captions" and Live's mic button intentionally show `FeatureNoticeSheet` saying the on-device engine arrives in the next phase. Do not wire fake listening/transcription/loading states; replace these only when a real engine exists.
- Keep UI copy plain and friendly; never expose technical diagnostics, engine names, or AI engine settings to normal users.
- Hard requirements for upcoming work (offline-first, no paid cloud AI APIs):
  - Only one speech engine loaded in RAM at a time; release engine memory when not in use.
  - Verify model integrity after every download; never re-download a verified model; allow users to delete models.
  - Silent background compatibility checks; adapt to heat and low RAM.
  - Background work (downloads, video processing, live capture) must use WorkManager / foreground services; none of this is implemented yet.
- Backup rules already exclude `models/` from cloud backup and device transfer (`app/src/main/res/xml/`).

## Conventions & gotchas

- Media3 `UnstableApi` is an AndroidX opt-in marker: annotate with `@androidx.annotation.OptIn(UnstableApi::class)`. Kotlin's `@OptIn(UnstableApi::class)` does not compile with it.
- Deferred non-blocking polish goes in `MINOR_ISSUES.md`; fix build breakers, data loss, security issues, and hard product-requirement violations immediately instead of deferring them.
- UI copy is hardcoded English for now; localization is tracked in `MINOR_ISSUES.md`.
