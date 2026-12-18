package com.captionstudio.feature.live

import com.captionstudio.core.model.CaptionLanguage
import com.captionstudio.core.model.SpeechEngineType
import com.captionstudio.data.models.ModelStatus
import com.captionstudio.data.models.SpeechModelSpec
import com.captionstudio.speech.api.LiveCaptionLine
import com.captionstudio.speech.api.LiveCaptionPhase

data class LiveEngineOptionUi(
    val engine: SpeechEngineType,
    val recommended: Boolean,
    val selectable: Boolean,
    val selected: Boolean,
    val warning: String?,
    val modelSpec: SpeechModelSpec?,
    val modelStatus: ModelStatus?,
)

data class LiveCaptionsUiState(
    val selectedLanguage: CaptionLanguage = CaptionLanguage.ENGLISH,
    val selectedEngine: SpeechEngineType? = null,
    val engineOptions: List<LiveEngineOptionUi> = emptyList(),
    val phase: LiveCaptionPhase = LiveCaptionPhase.IDLE,
    val lines: List<LiveCaptionLine> = emptyList(),
    val partialText: String = "",
    val errorMessage: String? = null,
    val warmNotice: String? = null,
) {
    val selectedOption: LiveEngineOptionUi?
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

    val canStart: Boolean
        get() = phase == LiveCaptionPhase.IDLE && isSelectedEngineReady

    val isActive: Boolean
        get() = phase != LiveCaptionPhase.IDLE
}
