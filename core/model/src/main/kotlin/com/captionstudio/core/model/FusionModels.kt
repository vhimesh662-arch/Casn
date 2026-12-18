package com.captionstudio.core.model

/**
 * One engine's untouched recognition output. Every engine keeps its own raw
 * result so fusion can compare them and so the UI can explain disagreements.
 */
data class EngineTranscript(
    val engine: SpeechEngineType,
    val text: String = "",
    val words: List<RecognizedWord> = emptyList(),
    val segments: List<RecognizedSegment> = emptyList(),
)

/**
 * One fused word with its timing, confidence, supporting engines and any
 * competing readings reported by other engines.
 */
data class FusedWord(
    val text: String,
    val startMs: Long,
    val endMs: Long,
    val confidence: Float,
    val agreement: Int,
    val sources: Set<SpeechEngineType>,
    val alternatives: List<String> = emptyList(),
    val uncertain: Boolean = false,
)

data class FusionDiagnostics(
    val inputEngines: List<SpeechEngineType> = emptyList(),
    val engineWordCounts: Map<SpeechEngineType, Int> = emptyMap(),
    val agreedWords: Int = 0,
    val singleEngineWords: Int = 0,
    val uncertainWords: Int = 0,
    val discardedRepeatedWords: Int = 0,
    val discardedLowConfidenceWords: Int = 0,
)

data class FusionResult(
    val words: List<FusedWord> = emptyList(),
    val cues: List<CaptionCue> = emptyList(),
    val diagnostics: FusionDiagnostics = FusionDiagnostics(),
    val durationMs: Long = 0L,
)
