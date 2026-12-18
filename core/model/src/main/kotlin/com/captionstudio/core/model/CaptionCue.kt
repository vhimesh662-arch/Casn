package com.captionstudio.core.model

/**
 * A single timed caption entry.
 */
data class CaptionCue(
    val index: Int,
    val startMs: Long,
    val endMs: Long,
    val text: String,
    val uncertain: Boolean = false,
)

/**
 * Complete caption result for one source media item.
 */
data class CaptionDocument(
    val title: String,
    val language: CaptionLanguage,
    val cues: List<CaptionCue>,
)
