# Caption Studio

Offline-first Android caption app for **Video Auto Captions** and **Live Captions**.
Everything is designed to run on-device with no paid cloud AI service.

> Current milestone: application foundation, design system, home screen, video
> caption flow (picker, preview, language setup), and live caption screen.
> Speech engines and background processing are wired in the next phases.

## Stack

- Kotlin + Jetpack Compose + Material 3
- Gradle Kotlin DSL with a version catalog
- AndroidX Navigation, Lifecycle, Activity, Media3
- `minSdk 26`, `compileSdk 36`, `targetSdk 36`
- JDK 17 bytecode, built with JDK 21 in CI

## Module map

| Module | Responsibility |
| --- | --- |
| `:app` | Application entry point, navigation, theme wiring |
| `:core:model` | Pure Kotlin domain models and formatters |
| `:core:designsystem` | Colors, typography, shapes, icons, background, reusable UI components |
| `:feature:home` | Home screen and feature entry points |
| `:feature:video` | Video picker, inline preview, metadata, language setup |
| `:feature:live` | Live caption stage, language setup, future microphone/engine boundary |
| `:speech:*`, `:data:*` | Planned: speech engine host, model manager, transcript storage |

Feature modules never depend on each other. The `:app` module owns navigation and
connects feature callbacks. Speech engines will run in a dedicated `:speech`
process with a single active engine lease; the UI only talks to an API module.

## Build

Local source work can be done in Termux, but official APK builds run on an
x86_64 Linux host via GitHub Actions (`.github/workflows/android.yml`), because
official Android SDK build tools are not distributed for Linux-arm64.

```bash
./gradlew :core:model:test
./gradlew :app:assembleDebug
```

The debug APK is written to `app/build/outputs/apk/debug/`.

## Fonts and licenses

Manrope is bundled under the SIL Open Font License 1.1
(`core/designsystem/src/main/assets/licenses/OFL-Manrope.txt`).
