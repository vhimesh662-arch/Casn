# Minor Issues — Deferred to Final Testing / Polish

Only non-blocking items belong here. Build breakers, data loss, security issues,
and violations of hard product requirements are fixed immediately.

## Runtime validation (needs physical devices)

- [ ] End-to-end device test of video captions with Vosk (English and Hindi) and Whisper (tiny), including long videos, no-audio videos, unsupported codecs, cancel, and background/foreground transitions.
- [ ] End-to-end live captions test for Phone Voice (on-device recognizer availability on OEM ROMs), Vosk, and Whisper; verify continuous listening restarts, mic permission flows, stop/clear behavior, and notification actions.
- [ ] Verify Android 14–16 foreground service behavior for pack downloads, video processing, and microphone capture when the app is backgrounded, permission-denied, or battery-restricted.
- [ ] Verify model download resume/retry, checksum failure handling, deletion, and restart persistence on a real network and device.
- [ ] Check thermal/RAM advisor warnings on low-RAM, 6 GB+, and hot devices.

## Speech and audio polish

- [ ] Whisper file mode writes full PCM to a temp cache file before transcribing; consider streaming or bounded temp storage for very long videos.
- [ ] Whisper transcribes fixed 25 s file chunks and 5 s live chunks; chunk boundaries can split words and live mode drops a final sub-5 s buffer on stop.
- [ ] Vosk progress stays around 85% until completion; Whisper progress is per-chunk. Consider time-weighted progress.
- [ ] `AudioRecord` uses `VOICE_RECOGNITION` source only; add a fallback source if unsupported on some devices.
- [ ] Phone Voice locale support is discovered at runtime; consider surfacing unsupported-language guidance before starting.
- [ ] Detect an already-active live/video caption session in the UI before starting another session instead of showing the host's error message.
- [ ] Native libraries are `arm64-v8a` only; add other ABIs only if target devices require them.

## App polish and hardening

- [ ] Enable R8 minification and resource shrinking for release once keep rules for JNI/Vosk/WorkManager are prepared.
- [ ] Run Android Lint and resolve warnings.
- [ ] Add Compose UI/instrumentation tests and broaden unit tests beyond advisor/export/formatters.
- [ ] Replace temporary app name/package (`Caption Studio` / `com.captionstudio.app`) with final branding before release.
- [ ] Add localized string resources; current copy is English-only.
- [ ] Review tablet/foldable layouts, landscape spacing, and dark-theme contrast on OLED devices.
- [ ] Consider file-based SRT export/share via FileProvider in addition to clipboard/plain-text share.
- [ ] Consider explicit low-storage preflight before starting pack downloads.
- [ ] Refresh `SpeechEngineClient` connection state/backoff if the host binding times out repeatedly.
- [ ] Declare direct dependencies for APIs currently satisfied transitively at compile scope during dependency hardening.
- [ ] Verify `VideoPreviewPlayer` behavior on unusual content providers and unsupported codecs, and consider friendlier fallback when metadata extraction fails.
