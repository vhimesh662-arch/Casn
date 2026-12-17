package com.captionstudio.core.model

import java.util.Locale

/**
 * Formats a duration as m:ss or h:mm:ss. Non-positive or unknown durations are
 * shown as 0:00 so UI never displays negative timestamps.
 */
fun formatDuration(durationMs: Long): String {
    val totalSeconds = if (durationMs > 0L) durationMs / 1000L else 0L
    val hours = totalSeconds / 3600L
    val minutes = (totalSeconds % 3600L) / 60L
    val seconds = totalSeconds % 60L
    return if (hours > 0L) {
        String.format(Locale.US, "%d:%02d:%02d", hours, minutes, seconds)
    } else {
        String.format(Locale.US, "%d:%02d", minutes, seconds)
    }
}

/**
 * Formats a byte count for compact, human-readable presentation.
 */
fun formatFileSize(bytes: Long?): String? {
    if (bytes == null || bytes < 0L) return null
    if (bytes < 1024L) return "$bytes B"

    val units = arrayOf("KB", "MB", "GB", "TB")
    var value = bytes.toDouble() / 1024.0
    var unitIndex = 0
    while (value >= 1024.0 && unitIndex < units.lastIndex) {
        value /= 1024.0
        unitIndex++
    }

    val pattern = when {
        value >= 100.0 -> "%.0f %s"
        value >= 10.0 -> "%.1f %s"
        else -> "%.2f %s"
    }
    return String.format(Locale.US, pattern, value, units[unitIndex])
}

/**
 * Formats video dimensions as "1080 × 1920". Returns null when unknown.
 */
fun formatResolution(width: Int?, height: Int?): String? {
    if (width == null || height == null || width <= 0 || height <= 0) return null
    return "$width × $height"
}
