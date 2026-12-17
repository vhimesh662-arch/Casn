# Minor Issues — Deferred to Final Testing / Polish

Only non-blocking items belong here. Build breakers, data loss, security issues,
and violations of hard product requirements are fixed immediately.

## Phase 0–1 (foundation and UI shell)

- [ ] Pin/upgrade dependencies after first successful CI build (AGP, Kotlin, Compose BOM, Navigation, Media3).
- [ ] Replace temporary app name/package (`Caption Studio` / `com.captionstudio.app`) with final branding before release.
- [ ] Enable R8 minification and resource shrinking for release once speech engines and keep rules are integrated.
- [ ] Run Android Lint and resolve warnings during hardening.
- [ ] Add Compose UI/instrumented tests once CI emulator or device testing is set up.
- [ ] Verify `VideoPreviewPlayer` behavior on unusual content providers and unsupported codecs.
- [ ] Add localized string resources; current copy is English-only.
- [ ] Review tablet/foldable layouts and landscape spacing on real devices.
- [ ] Check dark-theme contrast and color polish on OLED displays.
- [ ] Add entrance transitions/polish for home cards if time allows.
- [ ] Replace the engine-notice bottom sheets with real processing flows when speech engines are connected.
- [ ] Remove unused `VideoCaptionsViewModel.onErrorDismissed()` or wire it to a dismiss action on the inline error message.
- [ ] Animate `FeatureNoticeSheet` dismissal via `sheetState.hide()` before clearing state; currently the sheet disappears immediately on dismiss.
- [ ] Review `LiveStageCard` header pills ("Ready when you are" + "On-device") on very narrow screens; they may crowd below ~320 dp.
- [ ] `VideoCaptionsViewModel.readVideoInfo()` falls back to `hasAudio = true` when metadata extraction fails; preview may show a black frame for unsupported codecs — surface a friendly error during the transcription phase.
- [ ] Declare direct dependencies for APIs currently satisfied transitively at compile scope (e.g., `androidx.annotation` opt-in marker, `kotlinx-coroutines-core`) during dependency hardening.
- [ ] Static API review was done against the pinned artifact sources (Compose 1.10.0 / Material3 1.4.0, Media3 1.8.0, Activity 1.11.0, Lifecycle 2.9.4, Navigation 2.9.6); confirm with the first successful CI build.
