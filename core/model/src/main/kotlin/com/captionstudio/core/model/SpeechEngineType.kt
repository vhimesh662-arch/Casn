package com.captionstudio.core.model

/**
 * Speech engine families the app can use. UI maps these to friendly names in
 * the design system; the identifiers are stable and shared with the speech
 * host process.
 */
enum class SpeechEngineType(
    val id: String,
    val displayName: String,
    val summary: String,
    val supportsVideo: Boolean,
) {
    ANDROID_SPEECH(
        id = "android_speech",
        displayName = "Phone Voice",
        summary = "Instant and built in. No download, live captions only.",
        supportsVideo = false,
    ),
    VOSK(
        id = "vosk",
        displayName = "Lite Offline",
        summary = "Small download. Videos and live. Best balance for most phones.",
        supportsVideo = true,
    ),
    WHISPER(
        id = "whisper",
        displayName = "Studio Accuracy",
        summary = "Largest download. Best accuracy on stronger phones.",
        supportsVideo = true,
    ),
    ;

    companion object {
        fun fromId(id: String?): SpeechEngineType? =
            entries.firstOrNull { it.id == id }
    }
}

/**
 * One word with timings reported by a speech engine.
 */
data class RecognizedWord(
    val word: String,
    val startMs: Long,
    val endMs: Long,
    val confidence: Float = 1f,
)

/**
 * One timed segment reported by engines that return sentence-level timings
 * instead of individual word timings.
 */
data class RecognizedSegment(
    val text: String,
    val startMs: Long,
    val endMs: Long,
)
