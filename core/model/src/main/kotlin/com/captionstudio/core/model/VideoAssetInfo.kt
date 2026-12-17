package com.captionstudio.core.model

/**
 * Lightweight description of a video selected by the user.
 *
 * Metadata fields are optional because some content providers do not expose
 * duration, dimensions, or size. The pipeline must still be able to preview the
 * video when metadata is incomplete.
 */
data class VideoAssetInfo(
    val uri: String,
    val displayName: String,
    val durationMs: Long = 0L,
    val sizeBytes: Long? = null,
    val width: Int? = null,
    val height: Int? = null,
    val mimeType: String? = null,
    val hasAudio: Boolean = true,
) {
    val formattedDuration: String
        get() = formatDuration(durationMs)

    val formattedSize: String?
        get() = formatFileSize(sizeBytes)

    val formattedResolution: String?
        get() = formatResolution(width, height)
}
