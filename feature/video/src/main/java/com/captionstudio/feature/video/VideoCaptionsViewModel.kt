package com.captionstudio.feature.video

import android.app.Application
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.provider.OpenableColumns
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.captionstudio.core.model.CaptionLanguage
import com.captionstudio.core.model.VideoAssetInfo
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Locale

class VideoCaptionsViewModel(application: Application) : AndroidViewModel(application) {

    private val _uiState = MutableStateFlow(
        VideoCaptionsUiState(
            selectedLanguage = CaptionLanguage.defaultForLocale(Locale.getDefault().language),
        ),
    )
    val uiState: StateFlow<VideoCaptionsUiState> = _uiState.asStateFlow()

    fun onVideoPicked(uri: Uri?) {
        if (uri == null) return

        _uiState.update { it.copy(isLoadingVideo = true, errorMessage = null) }
        viewModelScope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching { readVideoInfo(uri) }
            }
            result.onSuccess { video ->
                _uiState.update {
                    it.copy(
                        selectedVideo = video,
                        isLoadingVideo = false,
                        errorMessage = if (video.hasAudio) {
                            null
                        } else {
                            "This video has no audio track to caption."
                        },
                    )
                }
            }.onFailure {
                _uiState.update {
                    it.copy(
                        isLoadingVideo = false,
                        errorMessage = "We couldn't read that video. Please try another file.",
                    )
                }
            }
        }
    }

    fun onLanguageSelected(language: CaptionLanguage) {
        _uiState.update { it.copy(selectedLanguage = language) }
    }

    fun onGenerateRequested() {
        if (_uiState.value.canGenerate) {
            _uiState.update { it.copy(showEngineNotice = true) }
        }
    }

    fun onEngineNoticeDismissed() {
        _uiState.update { it.copy(showEngineNotice = false) }
    }

    fun onErrorDismissed() {
        _uiState.update { it.copy(errorMessage = null) }
    }

    private fun readVideoInfo(uri: Uri): VideoAssetInfo {
        val application = getApplication<Application>()
        val resolver = application.contentResolver

        var displayName = uri.lastPathSegment?.substringAfterLast('/') ?: "Selected video"
        var sizeBytes: Long? = null

        runCatching {
            resolver.query(
                uri,
                arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE),
                null,
                null,
                null,
            )?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val nameIndex = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    if (nameIndex >= 0 && !cursor.isNull(nameIndex)) {
                        displayName = cursor.getString(nameIndex)
                    }
                    val sizeIndex = cursor.getColumnIndex(OpenableColumns.SIZE)
                    if (sizeIndex >= 0 && !cursor.isNull(sizeIndex)) {
                        sizeBytes = cursor.getLong(sizeIndex)
                    }
                }
            }
        }

        val mimeType = runCatching { resolver.getType(uri) }.getOrNull()
        val retriever = MediaMetadataRetriever()
        return try {
            retriever.setDataSource(application, uri)
            val durationMs = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)
                ?.toLongOrNull()
                ?.coerceAtLeast(0L)
                ?: 0L
            val width = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)
                ?.toIntOrNull()
                ?.takeIf { it > 0 }
            val height = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)
                ?.toIntOrNull()
                ?.takeIf { it > 0 }
            val hasAudio = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_HAS_AUDIO)
                ?.equals("yes", ignoreCase = true)
                ?: true

            VideoAssetInfo(
                uri = uri.toString(),
                displayName = displayName,
                durationMs = durationMs,
                sizeBytes = sizeBytes,
                width = width,
                height = height,
                mimeType = mimeType,
                hasAudio = hasAudio,
            )
        } catch (_: Exception) {
            // Some providers do not support metadata extraction. Preview may still work.
            VideoAssetInfo(
                uri = uri.toString(),
                displayName = displayName,
                sizeBytes = sizeBytes,
                mimeType = mimeType,
                hasAudio = true,
            )
        } finally {
            runCatching { retriever.release() }
        }
    }
}
