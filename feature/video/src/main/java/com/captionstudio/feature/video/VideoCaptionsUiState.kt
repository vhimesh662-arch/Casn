package com.captionstudio.feature.video

import com.captionstudio.core.model.CaptionDocument
import com.captionstudio.core.model.CaptionLanguage
import com.captionstudio.core.model.SpeechEngineType
import com.captionstudio.core.model.VideoAssetInfo
import com.captionstudio.data.models.ModelStatus
import com.captionstudio.data.models.SpeechModelSpec

data class VideoEngineOptionUi(
    val engine: SpeechEngineType,
    val recommended: Boolean,
    val selectable: Boolean,
    val selected: Boolean,
    val warning: String?,
    val modelSpec: SpeechModelSpec?,
    val modelStatus: ModelStatus?,
)

data class VideoCaptionsUiState(
    val selectedVideo: VideoAssetInfo? = null,
    val selectedLanguage: CaptionLanguage = CaptionLanguage.ENGLISH,
    val selectedEngine: SpeechEngineType? = null,
    val engineOptions: List<VideoEngineOptionUi> = emptyList(),
    val isLoadingVideo: Boolean = false,
    val videoErrorMessage: String? = null,
    val warmNotice: String? = null,
    val isProcessing: Boolean = false,
    val progressPercent: Int = 0,
    val processingErrorMessage: String? = null,
    val document: CaptionDocument? = null,
) {
    val selectedOption: VideoEngineOptionUi?
        get() = engineOptions.firstOrNull { it.selected }

    val isSelectedEngineReady: Boolean
        get() {
            val option = selectedOption ?: return false
            if (!option.selectable) return false
            return if (option.modelSpec == null) {
                true
            } else {
                option.modelStatus == ModelStatus.Installed
            }
        }

    val canGenerate: Boolean
        get() = selectedVideo?.hasAudio == true &&
            !isLoadingVideo &&
            !isProcessing &&
            isSelectedEngineReady
}
