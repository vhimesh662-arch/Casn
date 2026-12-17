package com.captionstudio.feature.live

import com.captionstudio.core.model.CaptionLanguage

data class LiveCaptionsUiState(
    val selectedLanguage: CaptionLanguage = CaptionLanguage.ENGLISH,
    val showEngineNotice: Boolean = false,
)
