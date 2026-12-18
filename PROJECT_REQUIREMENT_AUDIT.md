# Original Requirement vs Actual Code Audit — Caption Studio

> Read-only code inspection report. Repo code was not modified; only this report file was added.

## Seedha verdict

**Nahi.** Abhi ka app ek **single-engine manual caption app** hai, aapka described **3-engine sequential + fusion + video export pipeline** nahi hai.

| Aapki requirement | Abhi actual status | Code evidence |
|---|---|---|
| 1. User video select kare | ✅ Haan | `VideoCaptionsScreen.kt`, `VideoCaptionsViewModel.kt`, `VideoPreviewPlayer.kt` |
| 2. Pehle Android built-in Speech Recognition video ke audio par chale | ❌ Nahi | Phone Voice video mein disabled + host reject karta hai; sirf live mic use karta hai |
| 3. Phir Whisper poore audio ko transcribe kare | ⚠️ Sirf standalone option hai, automatic step nahi | User manually Whisper select karke "Generate captions" dabaye to pura audio 25s chunks mein transcribe hota hai |
| 4. Phir Vosk poore audio ko transcribe kare | ⚠️ Sirf standalone option hai, automatic step nahi | User manually Lite Offline select kare to pura audio Vosk ko feed hota hai |
| 5. Teeno results compare/align karke best final transcript | ❌ Bilkul nahi | Kisi bhi file mein multi-engine alignment/fusion code nahi hai |
| 6. Final transcript se accurate captions video mein lagakar final video export | ❌ Bilkul nahi | Sirf SRT clipboard copy / SRT share hota hai; video export/write code hi nahi hai |
| 7. Models save rahen, dobara download na hon, ek samay par ek engine RAM mein | ✅ Mostly haan, kuch caveats ke saath | Vosk/Whisper model persistence + verification implemented; host single session enforce karta hai |

Aapke 7 steps mein se **1 aur 7 ke kuch hisse implemented hain; 2, 5, 6 missing hain; 3 aur 4 standalone engine ke roop mein hain, pipeline ke roop mein nahi.**

---

## 1. Kya teeno engines ek hi video par baari-baari chalte hain?

**Nahi.** Video flow bilkul single-engine hai:

- `EngineAdvisor.choices()` mein `ANDROID_SPEECH` sirf `isLive && builtInVoiceAvailable` par selectable hota hai; video mein `isLive = false` hai, isliye Phone Voice video mein disabled rehta hai ("Only for live captions").
- `VideoCaptionsViewModel.onGenerateRequested()` sirf **ek** selected engine ka `modelPath` lekar `VideoCaptionController.start()` call karta hai.
- `VideoCaptionService.process()` ek hi `SpeechEngineClient.startSession(engine, ..., SpeechMode.FILE, listener)` banata hai, ek baar `decodeVideoAudioToPcm()` se audio decode karke usi ek engine ko feed karta hai, aur usi ek session ke results se captions banata hai.
- `SpeechHostService.handleStart()` khud `ANDROID_SPEECH` ko FILE mode mein reject karta hai:
  > "Phone Voice works for live captions only. Choose Lite Offline for videos."
- `AndroidSpeechHostEngine` ka `feed(pcm)` bhi `Unit` (no-op) hai; wo system recognizer ke mic path se hi chalta hai.

Agar user manually pehle Vosk chalaye, phir Whisper select karke dubara chalaye, to technically do alag runs hote hain — lekin:

- Yeh automatic sequence nahi hai.
- Har naye run par `VideoCaptionController.start()` state reset karta hai (`document = null`), isliye pehle engine ka result app mein save nahi rehta.
- Phone Voice video par kabhi chal hi nahi sakta current code mein.

---

## 2. Kya teeno ke results combine karke final captions bante hain?

**Nahi.** Iska koi code hi nahi hai:

- `VideoCaptionService.complete()` sirf current session ke `words` ya `segments` mein se ek ko leta hai:

```kotlin
val cues = when {
    words.isNotEmpty() -> buildCuesFromWords(words)
    segments.isNotEmpty() -> buildCuesFromSegments(segments)
    else -> emptyList()
}
```

- Poore project mein consensus/fusion/alignment/ROVER/merge jaisa kuch nahi hai. Search mein sirf UI `combine` aur cue test ka `merge` mila, multi-engine fusion nahi.
- Per-engine results store karne ka koi data model/table/file nahi hai. `VideoCaptionState` sirf ek final `CaptionDocument` rakhta hai.
- Existing outputs fusion ke liye ready bhi nahi hain:
  - **Vosk:** word-level `RecognizedWord` deta hai (`word`, `startMs`, `endMs`, `confidence`) — `setWords(true)` ke saath.
  - **Whisper:** sirf sentence-level `RecognizedSegment` deta hai (`text`, `startMs`, `endMs`); word-level timestamps/confidence nahi. `whisper_jni.cpp` sirf segment text aur segment `t0/t1` nikalta hai.
  - **Android Speech:** sirf text string leta hai; word timestamps/confidence parse nahi karta (`RecognitionPart` use nahi hota), aur video par chalta hi nahi.

Matlab aapke requirement 5 ke liye:

- teeno engines ke results ka separate storage,
- word-level timestamps/confidence extraction (Whisper JNI + Android Speech APIs),
- normalization/alignment/voting algorithm,
- aur uske tests — sab kuch missing hai.

---

## 3. Abhi exactly kya-kya missing hai?

1. **Multi-engine sequential orchestrator**
   - VideoCaptionService mein stage machine: pehle Android Speech → phir Whisper → phir Vosk.
   - Har stage ka apna state/progress/error/cancel handling.
   - Agar ek stage fail ho ya partial result de to baaki stages continue karke available results preserve karna (aapka "jitna transcription kar sake").

2. **Android built-in Speech ka file-mode support**
   - Current engine live-only hai; `feed(pcm)` no-op; host FILE mode reject karta hai.
   - Video ke liye extracted audio ko system recognizer ko dena hi abhi implement nahi hai. Details section 4 mein.

3. **Extracted audio ko reuse karne ka system**
   - Abhi `VideoAudioDecoder` audio ko sirf streaming feed karta hai aur discard kar deta hai.
   - Teen engines ke liye ya to audio 3 baar decode karna padega, ya ek baar decode karke verified 16 kHz mono PCM16 temp file/WAV cache banana padega (storage cleanup, cancel/process-kill cleanup ke saath).
   - Whisper khud abhi pura PCM temp file mein likhta hai (~115 MB/hour).

4. **Per-engine transcript storage**
   - Abhi ek session ka result local `mutableListOf` mein hai, run khatam hote hi sirf final document banta hai.
   - Har engine ke raw text/words/segments/timestamps/confidence ko alag save karna hoga, tabhi comparison possible hogi.

5. **Whisper word-level timestamps/confidence**
   - Current JNI sirf sentence segments deta hai, words nahi. Requirement 5 ke liye whisper.cpp token-level timing/word grouping JNI se expose karna hoga (ya timestamps ke liye alignment approach use karna hoga).

6. **Android built-in word timing/confidence (jahan possible ho)**
   - Android 13 (API 33) mein `EXTRA_AUDIO_SOURCE` hai; Android 14 (API 34) mein `EXTRA_REQUEST_WORD_TIMING` / `EXTRA_REQUEST_WORD_CONFIDENCE` aur `RecognitionPart` (`getTimestampMillis`, `getConfidenceLevel`) hai. Current code inme se kuch use nahi karta.
   - API 31/32 ya API 33 se pehle word timing API public nahi hai; fallback alignment/approximation ki zarurat padegi.

7. **Comparison + alignment + fusion algorithm**
   - Text normalization (punctuation/case/English-Hindi), word alignment across engines (DTW/sequence alignment/ROVER/MBR jaisa), confidence-based voting, timestamp reconciliation, insertions/deletions/hallucination handling — kuch bhi nahi hai.
   - Iske unit tests bhi nahi hain.

8. **Final video export / burn-in captions**
   - Current result screen mein sirf **Copy SRT** aur **Share SRT** buttons hain (`VideoCaptionsScreen.kt` lines ~869–883).
   - `CaptionExport.kt` mein sirf `toSrt()`, `toPlainText()`, `buildCuesFromWords()`, `buildCuesFromSegments()` hain.
   - `Media3` dependencies mein sirf `media3-exoplayer` aur `media3-ui` hain (preview ke liye); `media3-transformer` / `media3-effect` / FFmpeg / MediaMuxer / video encoder pipeline kuch nahi hai.
   - Isliye captions ko video par render karke naya video file save/share/gallery export karna abhi bilkul missing hai.

9. **Multi-engine readiness aur resource/precheck**
   - Abhi UI/ViewModel sirf selected engine ka model check karta hai. Pipeline ke liye Vosk + Whisper dono packs installed/verified hone chahiye, aur built-in language availability check (`checkRecognitionSupport`) bhi abhi use nahi hota.
   - Phone Voice ka system model app manage nahi karta; current app mein `triggerModelDownload`/system language pack flow nahi hai.
   - Sequential pipeline mein ek engine ka memory release confirm hone ke baad hi next engine load karna padega. Current host single-session enforce karta hai, lekin cancel cleanup async hai:
     - Whisper cancel par agar worker currently native transcribe kar raha hai to context worker khatam hone ke baad free hota hai.
     - Phone Voice `destroy()` main looper par async hota hai.
     - Host `active = null` pehle kar deta hai, isliye cancel ke turant baad next session start hone par brief overlap possible hai. Strict "ek samay par ek engine RAM mein" ke liye cleanup barrier/ack chahiye.

10. **Pipeline progress/cancel/error UI**
    - Abhi progress single engine ka 0–85 decode + 85–100 engine transcribe hai.
    - 3 engines + merge + export ke liye stage-wise progress aur cancel handling kuch nahi hai.

---

## 4. Android built-in Speech Recognition ko video ke extracted audio par chalane ka technically possible solution

**Haan, Android 13 (API 33)+ par public API mein ek raasta hai, lekin ye optional/OEM-dependent feature hai — blindly guaranteed nahi.**

### Core solution (API 33+):

1. **Video audio ko 16 kHz mono PCM16 mein extract karo** (jo app already `VideoAudioDecoder`/resampler se kar sakta hai) aur ek temporary raw PCM file ya pipe banao.

2. **`RecognizerIntent` mein `EXTRA_AUDIO_SOURCE` do**:
   - `RecognizerIntent.EXTRA_AUDIO_SOURCE` = extracted PCM file ka `ParcelFileDescriptor` (read-only, caller ko close karna hoga)
   - `RecognizerIntent.EXTRA_AUDIO_SOURCE_SAMPLING_RATE` = `16000`
   - `RecognizerIntent.EXTRA_AUDIO_SOURCE_CHANNEL_COUNT` = `1`
   - `RecognizerIntent.EXTRA_AUDIO_SOURCE_ENCODING` = `AudioFormat.ENCODING_PCM_16BIT`
   - `RecognizerIntent.EXTRA_PREFER_OFFLINE = true`
   - `EXTRA_LANGUAGE`, `EXTRA_LANGUAGE_MODEL = LANGUAGE_MODEL_FREE_FORM`

3. **Poore video ke liye segmented session**:
   - `RecognizerIntent.EXTRA_SEGMENTED_SESSION = RecognizerIntent.EXTRA_AUDIO_SOURCE`
   - `SpeechRecognizer.startListening(intent)`
   - `RecognitionListener.onSegmentResults(Bundle)` se segments lo; `onEndOfSegmentedSession()` par session end karo. Audio file close/EOF hone par session end hota hai.
   - Long videos ke liye chunks (e.g. 20–60s) bana kar har chunk ka fresh PFD/fresh session use karna safer ho sakta hai; timestamp offsets add karna.

4. **Word timestamps/confidence (Android 14 / API 34+):**
   - `RecognizerIntent.EXTRA_REQUEST_WORD_TIMING = true`
   - `RecognizerIntent.EXTRA_REQUEST_WORD_CONFIDENCE = true`
   - Result bundle mein `SpeechRecognizer.RECOGNITION_PARTS` (`ArrayList<RecognitionPart>`) se `rawText`, `timestampMillis`, `confidenceLevel` nikaalo.
   - API 33 par ye word timing API nahi hai; wahan sirf segment-level results/approximate alignment milega.

### Important limitations / sach:

- Docs kehti hain: **"If this extra is not set or the recognizer does not support this feature, the recognizer will open the mic for audio."** Yaani phone ka built-in recognizer `EXTRA_AUDIO_SOURCE` ko ignore kar sakta hai aur mic se sunne lag sakta hai. `checkRecognitionSupport()` language support check karta hai, audio-source injection support ka public guaranteed check nahi hai.
- Isliye production mein:
  - Android 13+ par feature ko try karo,
  - runtime par timeout/error/no-result handle karo,
  - agar recognizer support na kare to us stage ko skip karke aage badho (ya alternate on-device file-capable engine use karo),
  - Android 12 (API 31/32) aur usse purane phones par ye public API possible nahi hai.
- `SpeechRecognizer` ke liye `RECORD_AUDIO` permission chahiye hoti hai, isliye video pipeline mein permission handling/denial case bhi dekhna hoga.
- **Speaker-loopback hack** (extracted audio speaker par bajao aur mic se sunao) technically "possible" hai lekin noisy, slow, feedback-prone aur accurate nahi — production solution nahi maana ja sakta. Rooted/custom ROM/system app ke bina mic path mein direct audio injection ka public reliable tareeka nahi hai.

### Current code ka status is solution ke liye:

`AndroidSpeechHostEngine` mein abhi:

- `mode != LIVE` par reject,
- `feed(pcm) = Unit`,
- `EXTRA_AUDIO_SOURCE`, `EXTRA_SEGMENTED_SESSION`, `RECOGNITION_PARTS`, `EXTRA_REQUEST_WORD_TIMING` — kuch bhi use nahi hota.

Isliye ye feature add karna padega; abhi code isse bilkul support nahi karta.

---

## 5. Model persistence aur single-engine RAM ka status (requirement 7)

**Jo implemented hai:**

- `SpeechModelCatalog` mein pinned URLs/size/SHA-256 hain: `vosk-en`, `vosk-hi`, `whisper-tiny`.
- `ModelDownloadWorker` resumable `.part` download karta hai, size + SHA-256 verify karta hai, safe unzip karta hai, phir `.verified` marker likhta hai.
- `ModelStorage` app ke `filesDir/models/<id>` mein rakhta hai; backup rules mein `models/` aur `model-downloads/` exclude hain.
- `ModelRepository.download()` / Worker `storage.isInstalled(spec)` true ho to dobara download nahi karte.
- User delete kar sakta hai (`ModelRepository.delete`).
- Client + host dono single active session enforce karte hain; Vosk/Whisper/Android Speech apna engine session end/cancel par release karte hain.

**Caveats:**

- Android built-in Speech ka model app download nahi karta; wo system/OS recognition service manage karta hai. App ke paas Vosk/Whisper jaise "teeno engines ke downloaded models" mein Phone Voice ka koi apna pack nahi hai.
- Verified check download ke baad hota hai; app restart par marker + required files check hota hai, har baar full SHA-256 rehash nahi hota.
- Cancel wale async cleanup ke karan short overlap window possible hai (Whisper native call/main-looper Phone Voice), strict barrier nahi hai.
- App data clear/uninstall karne par saved models delete ho jayenge (backup excluded by design).

---

## Final one-line verdict

**Aapka current app ek manual single-engine video/live caption app hai — built-in Speech video par chalta hi nahi, Whisper aur Vosk alag-alag manual options hain, teeno ka sequential run/result fusion/video export koi bhi implemented nahi hai. Android built-in ko file audio par chalane ka public API solution Android 13+ par `RecognizerIntent.EXTRA_AUDIO_SOURCE` + `EXTRA_SEGMENTED_SESSION` (+ API 34 word timing) hai, lekin wo OEM recognizer support par depend karta hai aur current code mein use nahi hua hai.**
