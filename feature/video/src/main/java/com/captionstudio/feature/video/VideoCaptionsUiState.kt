package com.captionstudio.feature.video

import com.captionstudio.core.model.CaptionLanguage
import com.captionstudio.core.model.VideoAssetInfo

data class VideoCaptionsUiState(
    val selectedVideo: VideoAssetInfo? = null,
    val selectedLanguage: CaptionLanguage = CaptionLanguage.ENGLISH,
    val isLoadingVideo: Boolean = false,
    val errorMessage: String? = null,
    val showEngineNotice: Boolean = false,
) {
    val canGenerate: Boolean
        get() = selectedVideo != null && selectedVideo.hasAudio && !isLoadingVideo
}
