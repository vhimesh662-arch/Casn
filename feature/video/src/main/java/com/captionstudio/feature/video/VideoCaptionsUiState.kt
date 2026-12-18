package com.captionstudio.feature.video

import com.captionstudio.core.model.CaptionDocument
import com.captionstudio.core.model.CaptionLanguage
import com.captionstudio.core.model.VideoAssetInfo
import com.captionstudio.data.models.ModelStatus
import com.captionstudio.data.models.SpeechModelSpec
import com.captionstudio.speech.api.VideoExportState
import com.captionstudio.speech.api.VideoStageId
import com.captionstudio.speech.api.VideoStageStatus

data class RequiredPackUi(
    val roleName: String,
    val spec: SpeechModelSpec,
    val status: ModelStatus,
) {
    val isReady: Boolean
        get() = status == ModelStatus.Installed
}

data class VideoStageUi(
    val id: VideoStageId,
    val title: String,
    val description: String,
    val status: VideoStageStatus = VideoStageStatus.PENDING,
    val progressPercent: Int = 0,
    val message: String? = null,
)

data class VideoCaptionsUiState(
    val selectedVideo: VideoAssetInfo? = null,
    val selectedLanguage: CaptionLanguage = CaptionLanguage.ENGLISH,
    val requiredPacks: List<RequiredPackUi> = emptyList(),
    val isLoadingVideo: Boolean = false,
    val videoErrorMessage: String? = null,
    val setupErrorMessage: String? = null,
    val warmNotice: String? = null,
    val lowRamNotice: String? = null,
    val phoneVoiceNotice: String? = null,
    val isProcessing: Boolean = false,
    val cancelling: Boolean = false,
    val progressPercent: Int = 0,
    val stages: List<VideoStageUi> = emptyList(),
    val processingErrorMessage: String? = null,
    val document: CaptionDocument? = null,
    val export: VideoExportState = VideoExportState(),
) {
    val arePacksReady: Boolean
        get() = requiredPacks.isNotEmpty() && requiredPacks.all { it.isReady }

    val canGenerate: Boolean
        get() = selectedVideo?.hasAudio == true &&
            !isLoadingVideo &&
            !isProcessing &&
            arePacksReady
}
