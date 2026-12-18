package com.captionstudio.core.model

import java.util.Locale
import kotlin.math.max

/**
 * Formats a millisecond timestamp as an SRT timecode: HH:MM:SS,mmm.
 */
fun formatSrtTime(timestampMs: Long): String {
    val safeMs = max(0L, timestampMs)
    val hours = safeMs / 3_600_000L
    val minutes = (safeMs % 3_600_000L) / 60_000L
    val seconds = (safeMs % 60_000L) / 1_000L
    val millis = safeMs % 1_000L
    return String.format(Locale.US, "%02d:%02d:%02d,%03d", hours, minutes, seconds, millis)
}

/**
 * Renders a caption document as SubRip (.srt) text.
 */
fun CaptionDocument.toSrt(): String {
    if (cues.isEmpty()) return ""
    return cues.joinToString(separator = "\n\n", postfix = "\n") { cue ->
        buildString {
            appendLine(cue.index)
            appendLine("${formatSrtTime(cue.startMs)} --> ${formatSrtTime(cue.endMs)}")
            append(cue.text)
        }
    }
}

/**
 * Plain transcript with one cue per line, useful for clipboard copy.
 */
fun CaptionDocument.toPlainText(): String =
    cues.joinToString(separator = "\n") { it.text }

/**
 * Groups word-level timings into short, readable caption cues.
 *
 * A new cue starts after a natural pause, at sentence punctuation, or when a
 * cue reaches a comfortable reading length (7 words / 44 characters).
 */
fun buildCuesFromWords(words: List<RecognizedWord>): List<CaptionCue> {
    val cleaned = words.mapNotNull { word ->
        val text = word.word.trim()
        if (text.isEmpty()) null else word.copy(word = text)
    }
    if (cleaned.isEmpty()) return emptyList()

    val cues = mutableListOf<CaptionCue>()
    val current = mutableListOf<RecognizedWord>()

    fun flush() {
        if (current.isEmpty()) return
        val text = current.joinToString(separator = " ") { it.word }
        val start = current.first().startMs.coerceAtLeast(0L)
        val end = current.last().endMs.coerceAtLeast(start)
        cues += CaptionCue(
            index = cues.size + 1,
            startMs = start,
            endMs = max(end, start + 200L),
            text = text,
        )
        current.clear()
    }

    for (word in cleaned) {
        if (current.isNotEmpty()) {
            val gap = word.startMs - current.last().endMs
            val currentChars = current.sumOf { it.word.length } + current.size - 1
            val endsSentence = current.last().word.lastOrNull()
                ?.let { it in charArrayOf('.', '!', '?', '।') } == true
            val punctuationBreak = word.word.firstOrNull()
                ?.let { it in charArrayOf('.', ',', '!', '?', '।') } == true
            if (gap > 900L ||
                endsSentence ||
                current.size >= 7 ||
                currentChars + 1 + word.word.length > 44 ||
                punctuationBreak
            ) {
                flush()
            }
        }
        current += word
    }
    flush()
    return cues
}

/**
 * Converts sentence-level segments into caption cues, merging very short
 * fragments so captions stay readable.
 */
fun buildCuesFromSegments(segments: List<RecognizedSegment>): List<CaptionCue> {
    val cues = mutableListOf<CaptionCue>()
    for (segment in segments) {
        val text = segment.text.trim().replace(Regex("\\s+"), " ")
        if (text.isEmpty()) continue
        val start = segment.startMs.coerceAtLeast(0L)
        val end = max(segment.endMs, start + 300L)
        val last = cues.lastOrNull()
        if (last != null &&
            start - last.endMs < 700L &&
            last.text.length + text.length < 70
        ) {
            cues[cues.lastIndex] = last.copy(
                text = "${last.text} $text",
                endMs = max(last.endMs, end),
            )
        } else {
            cues += CaptionCue(
                index = cues.size + 1,
                startMs = start,
                endMs = end,
                text = text,
            )
        }
    }
    return cues.mapIndexed { index, cue -> cue.copy(index = index + 1) }
}
