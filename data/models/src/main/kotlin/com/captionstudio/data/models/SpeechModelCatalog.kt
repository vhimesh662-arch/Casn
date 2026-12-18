package com.captionstudio.data.models

import com.captionstudio.core.model.CaptionLanguage
import com.captionstudio.core.model.SpeechEngineType

enum class ModelFileKind {
    /** Downloaded as a zip archive and extracted into a Vosk model folder. */
    VOSK_ZIP,

    /** Downloaded as a single ggml model file for Whisper. */
    WHISPER_FILE,
}

/**
 * A downloadable offline speech model. Checksums are pinned; every download is
 * verified against [sha256] before it can be used.
 */
data class SpeechModelSpec(
    val id: String,
    val engine: SpeechEngineType,
    val languageCodes: List<String>?,
    val title: String,
    val description: String,
    val downloadUrl: String,
    val sizeBytes: Long,
    val sha256: String,
    val fileKind: ModelFileKind,
) {
    fun matchesLanguage(language: CaptionLanguage): Boolean =
        languageCodes == null || language.code in languageCodes
}

object SpeechModelCatalog {
    val models: List<SpeechModelSpec> = listOf(
        SpeechModelSpec(
            id = "vosk-en",
            engine = SpeechEngineType.VOSK,
            languageCodes = listOf(CaptionLanguage.ENGLISH.code),
            title = "English Lite pack",
            description = "Good accuracy, quick captions, works for videos and live.",
            downloadUrl = "https://alphacephei.com/vosk/models/vosk-model-small-en-us-0.15.zip",
            sizeBytes = 41_205_931L,
            sha256 = "30f26242c4eb449f948e42cb302dd7a686cb29a3423a8367f99ff41780942498",
            fileKind = ModelFileKind.VOSK_ZIP,
        ),
        SpeechModelSpec(
            id = "vosk-hi",
            engine = SpeechEngineType.VOSK,
            languageCodes = listOf(CaptionLanguage.HINDI.code),
            title = "Hindi Lite pack",
            description = "Good accuracy, quick captions, works for videos and live.",
            downloadUrl = "https://alphacephei.com/vosk/models/vosk-model-small-hi-0.22.zip",
            sizeBytes = 44_458_845L,
            sha256 = "7c50a10866889f0ac21d912c20537a055a597ed09fc1d3e5bcd798f9f0017e48",
            fileKind = ModelFileKind.VOSK_ZIP,
        ),
        SpeechModelSpec(
            id = "whisper-tiny",
            engine = SpeechEngineType.WHISPER,
            languageCodes = null,
            title = "Studio Accuracy pack",
            description = "Best accuracy for English and Hindi. Larger download, needs a stronger phone.",
            downloadUrl = "https://huggingface.co/ggerganov/whisper.cpp/resolve/main/ggml-tiny.bin",
            sizeBytes = 77_691_713L,
            sha256 = "be07e048e1e599ad46341c8d2a135645097a538221678b7acdd1b1919c6e1b21",
            fileKind = ModelFileKind.WHISPER_FILE,
        ),
    )

    fun byId(id: String): SpeechModelSpec? = models.firstOrNull { it.id == id }

    fun modelFor(engine: SpeechEngineType, language: CaptionLanguage): SpeechModelSpec? {
        if (engine == SpeechEngineType.ANDROID_SPEECH) return null
        return models.firstOrNull { it.engine == engine && it.matchesLanguage(language) }
    }

    fun whisperModel(): SpeechModelSpec =
        models.first { it.engine == SpeechEngineType.WHISPER }
}
