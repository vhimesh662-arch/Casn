# Speech Engine Code Audit — Caption Studio

> Read-only code audit of the three speech engines. Repo code was not modified for this audit.

## 1. Kya teeno engines independently kaam karte hain?

**Haan, code level par teeno ke alag-alag real implementations hain — koi stub/placeholder nahi hai.**

- **Phone Voice (`AndroidSpeechHostEngine`)**
  - Android 12+ (API 31+) ka `SpeechRecognizer.createOnDeviceSpeechRecognizer()` use karta hai.
  - Pehle `SpeechRecognizer.isOnDeviceRecognitionAvailable(context)` check hota hai.
  - Sirf live mode allowed hai; file/video mode host reject karta hai.
  - `feed(pcm)` no-op hai kyunki ye engine apna mic system recognizer ke through use karta hai; `LiveCaptionService` is engine ke liye `AudioRecord` start nahi karta.
  - Partial/final results system recognizer se aate hain; no-match/timeout pe restart hota hai.
  - **Depend karta hai:** phone ke installed on-device recognition service pe. Agar phone mein on-device recognizer nahi hai, ye engine kaam nahi karega aur UI mein disable rahega.

- **Lite Offline / Vosk (`VoskHostEngine`)**
  - Real Vosk `Model(modelPath)` + `Recognizer(model, 16000f)` load karta hai.
  - `setWords(true)`, `acceptWaveForm`, `result`, `partialResult`, `finalResult` use karta hai.
  - Video ke liye file mode + decoded 16 kHz mono PCM; live ke liye `LiveCaptionService` ke mic PCM se feed hota hai.
  - `close()` se recognizer + model memory release karta hai.
  - **Depend karta hai:** verified downloaded Vosk model folder pe (`vosk-en` ya `vosk-hi`).

- **Studio Accuracy / Whisper (`WhisperHostEngine` + JNI)**
  - Real whisper.cpp `v1.9.6` native context load karta hai (`WhisperNative.nativeInit`), aur `whisper_full` JNI se call hota hai.
  - File mode: decoded PCM ko temp cache file mein likhta hai, phir worker thread 25-second chunks mein transcribe karta hai.
  - Live mode: 5-second PCM chunks buffer karke worker thread pe transcribe karta hai.
  - Native context release (`nativeFree`) cancel/complete/error pe hota hai.
  - **Depend karta hai:** verified `ggml-tiny.bin` model pack, aur sirf `arm64-v8a` native library APK mein hai.
  - CI mein native build successfully compile hua aur APK mein `libwhisper_jni.so` present hai.

**Important honesty:** teeno code paths compile/build/test ho chuke hain, lekin **real device pe actual transcription output / mic behavior / OEM Phone Voice behavior abhi test nahi hua**. Isliye "code-wise implemented" aur "on-device empirically verified" alag baat hai.

## 2. Kya user apni marzi se koi bhi available engine select karke use kar sakta hai?

**Haan, jahan engine selectable hai wahan user manually select kar sakta hai.** UI mein teeno options hamesha list hote hain, lekin kuch disabled states hain:

- **Video screen**
  - Phone Voice disabled: warning "Only for live captions", selectable = false.
  - Vosk selectable.
  - Whisper selectable jab phone overheating na ho; kam RAM (<6 GB) pe bhi selectable rehta hai with warning "Needs 6 GB+ RAM — Lite pack recommended"; overheating pe disabled.
  - Agar Vosk/Whisper selected hai aur model installed nahi hai, to user download pack kar sakta hai; tab tak "Generate captions" disabled rehta hai.

- **Live screen**
  - Phone Voice selectable tabhi jab live ho aur phone ka on-device recognizer available ho. Available na ho to disabled with warning "Not available on this phone".
  - Vosk selectable, model pack download karke use kar sakta hai.
  - Whisper selectable jab overheating na ho; low RAM warning ke saath selectable.
  - Vosk/Whisper ke liye model installed hona zaroori hai, warna "Tap to start" disabled rehta hai.

- Selection ViewModel mein `EngineAdvisor.choices(...).selectable` check karke hi apply hoti hai. Processing/live active session ke dauraan engine change ignore hota hai.

## 3. Engine unavailable ya fail hone par doosra compatible engine kaam kar sakta hai?

**Manual fallback haan; automatic runtime fallback nahi.**

- **Automatic failover nahi hai:** agar selected engine runtime pe fail hota hai (Whisper error, Phone Voice locale unsupported, corrupt/missing model, mic error), session error state mein aa jaati hai. App apne aap doosra engine try nahi karta.
- **Manual fallback kaam karta hai:** user error dismiss karke/stop karke doosra compatible engine select kar sakta hai, aur zarurat ho to uska pack download kar sakta hai.
  - Video mein Phone Voice compatible nahi hai; fallback options Vosk aur Whisper hain.
  - Live mein teeno compatible hain (availability/install/overheat conditions ke saath).
- **Unavailable engine pe recommendation:** `EngineAdvisor` initially Phone Voice recommend karta hai live mein sirf tab jab built-in available ho; warna Vosk. Video mein capable phone + Whisper installed ho to Whisper, warna Vosk. Upar se user manually override kar sakta hai.
- **Ek aur constraint:** agar live session already chal raha hai aur video start karoge, to host/client doosra session reject karega ("Another caption session is already running. Please stop it first."). Pehle active session stop karna padega.

## 4. Kya teeno fallback system hain ya teeno ke apne working features hain?

**Teeno real independent engines hain, sirf fallback nahi.**

- Phone Voice: apna Android on-device recognizer pipeline (live only).
- Lite Offline / Vosk: apna Vosk model + recognizer pipeline (video + live).
- Studio Accuracy / Whisper: apna native whisper.cpp JNI pipeline (video + live).

Shared cheezein sirf plumbing hain: protocol/client, `:speech` host service, PCM audio format, model download/storage. Engine logic ek doosre ko call nahi karta. Lekin capability alag hai: **Phone Voice by design video support nahi karta.**

## 5. Kya teeno ek saath RAM mein load hote hain, ya ek samay par sirf ek?

**Design aur enforcement: ek samay par sirf ek active engine session.**

- Client (`SpeechEngineClient.startSession`) check karta hai: pehle se active session ho to reject.
- Host (`SpeechHostService.handleStart`) bhi check karta hai: `active != null` ho to error deta hai.
- Engines normally apni memory release karte hain:
  - Vosk: `finish()` / `cancel()` pe recognizer + model `close()`.
  - Whisper: complete/error pe worker finally mein `nativeFree`; cancel pe bhi free hota hai.
  - Phone Voice: `destroy()` cleanup.
- Client/host app process alag (`:speech`) hai; main app process engine load nahi karta.

**Ek code-level caveat jo audit mein mila:**
- Cancel ke waqt cleanup hamesha turant complete nahi hota:
  - Whisper agar worker thread ke andar abhi `nativeTranscribe` chal raha hai, to `cancel()` turant context free nahi karta; worker current native call khatam hone ke baad free karta hai. Host meanwhile `active = null` kar deta hai, to bahut short window mein agla session start ho sakta hai jab purana Whisper context abhi free ho raha ho.
  - Phone Voice ka `destroy()` main looper pe posted hota hai (async), to cancel ke turant baad bhi thoda overlap possible hai.
  - Vosk cancel synchronous hai, isliye usme yeh overlap nahi.
- Normal complete/error path pe memory release hota hai, lekin cancel pe "strictly zero overlap" guarantee code mein nahi hai.

## 6. Video captions aur Live Captions mein kaun-kaun se engines sach mein supported hain?

| Mode | Phone Voice | Lite Offline (Vosk) | Studio Accuracy (Whisper) |
| --- | --- | --- | --- |
| **Video captions** | **Nahi** — UI disabled + host FILE mode reject karta hai | **Haan** — file mode, decoded video PCM | **Haan** — file mode, PCM temp file + 25s chunks |
| **Live captions** | **Haan, conditionally** — API 31+ + phone ka on-device recognizer available ho | **Haan** — live mic PCM feed | **Haan** — live mic 5s chunks |

## Extra code-audit findings / limitations

- **Runtime verification pending:** CI green hai (compile + unit tests + native libs), lekin real phone pe teeno engines ka audio test abhi nahi hua. Accuracy/latency/mic permission behavior device pe verify karna baaki hai.
- **Whisper arm64-v8a only** hai; doosri ABI wale phone pe native library load nahi hogi.
- **Whisper live mode**: stop karne par 5s se chhota pending audio buffer drop ho jata hai; slow phone pe chunk backlog se latency badh sakti hai.
- **Whisper file mode**: pura decoded PCM temp file mein likhta hai (approx 115 MB per hour audio), phir transcribe karta hai; cancel/complete pe file delete hoti hai, lekin process kill hone pe leftover temp file reh sakti hai.
- **Vosk progress**: video progress decode ke dauran 85% tak jata hai, phir completion pe seedha 100%; Vosk ka apna detailed progress event nahi hai.
- **Phone Voice language**: UI sirf engine ki overall on-device availability check karta hai, language-specific support pehle se check nahi karta; unsupported language runtime error de sakta hai. User manually Vosk/Whisper select kar sakta hai.
- **No automatic engine fallback** on failure — yeh product behavior abhi manual hai.
