package com.captionstudio.speech.host

import android.os.Bundle
import android.speech.RecognitionPart
import android.speech.SpeechRecognizer
import com.captionstudio.core.model.RecognizedWord

/**
 * Parses segmented recognition results (API 33+). Kept in its own class so
 * API 31/32 live captioning never has to load classes that only exist in
 * newer Android releases.
 */
internal object AndroidSpeechRecognitionParts {

    fun parse(
        bundle: Bundle,
        fallbackStartMs: Long,
        totalAudioDurationMs: Long,
    ): List<RecognizedWord> {
        val parts = runCatching {
            bundle.getParcelableArrayList(
                SpeechRecognizer.RECOGNITION_PARTS,
                RecognitionPart::class.java,
            )
        }.getOrNull().orEmpty()
        if (parts.isEmpty()) return emptyList()

        val tokenParts = ArrayList<Pair<RecognitionPart, List<String>>>()
        for (part in parts) {
            val text = runCatching {
                val formatted = part.getFormattedText()
                if (!formatted.isNullOrBlank()) formatted else part.getRawText().orEmpty()
            }.getOrDefault("").trim()
            if (text.isEmpty()) continue
            val tokens = text.split(Regex("\\s+")).filter { it.isNotBlank() }
            if (tokens.isNotEmpty()) tokenParts += part to tokens
        }
        if (tokenParts.isEmpty()) return emptyList()

        val wordList = ArrayList<RecognizedWord>()
        var cursor = fallbackStartMs.coerceAtLeast(0L)
        for (index in tokenParts.indices) {
            val part = tokenParts[index].first
            val tokens = tokenParts[index].second
            val rawStart = runCatching { part.getTimestampMillis() }
                .getOrDefault(0L)
                .coerceAtLeast(0L)
            val nextRawStart = (index + 1 until tokenParts.size).asSequence()
                .map { tokenParts[it].first }
                .map { runCatching { it.getTimestampMillis() }.getOrDefault(0L) }
                .firstOrNull { it > 0L }
            val start = if (rawStart > 0L) maxOf(rawStart, cursor) else cursor
            val confidence = confidenceForLevel(
                runCatching { part.getConfidenceLevel() }
                    .getOrDefault(RecognitionPart.CONFIDENCE_LEVEL_UNKNOWN),
            )
            val estimatedDuration = maxOf(
                tokens.size * 280L,
                tokens.sumOf { it.length } * 55L,
            )
            var end = when {
                nextRawStart != null && nextRawStart > start -> nextRawStart
                totalAudioDurationMs > start ->
                    minOf(totalAudioDurationMs, start + estimatedDuration)
                else -> start + estimatedDuration
            }
            if (totalAudioDurationMs > start && end > totalAudioDurationMs) {
                end = totalAudioDurationMs
            }
            if (end <= start) end = start + tokens.size * 120L
            val span = end - start
            for (wordIndex in tokens.indices) {
                val wordStart = start + (span * wordIndex) / tokens.size
                val wordEnd = maxOf(
                    wordStart + 1L,
                    start + (span * (wordIndex + 1)) / tokens.size,
                )
                wordList += RecognizedWord(tokens[wordIndex], wordStart, wordEnd, confidence)
            }
            cursor = end
        }
        return wordList
    }

    private fun confidenceForLevel(level: Int): Float = when (level) {
        RecognitionPart.CONFIDENCE_LEVEL_LOW -> 0.35f
        RecognitionPart.CONFIDENCE_LEVEL_MEDIUM_LOW -> 0.5f
        RecognitionPart.CONFIDENCE_LEVEL_MEDIUM -> 0.65f
        RecognitionPart.CONFIDENCE_LEVEL_MEDIUM_HIGH -> 0.8f
        RecognitionPart.CONFIDENCE_LEVEL_HIGH -> 0.95f
        else -> 0.6f
    }
}
