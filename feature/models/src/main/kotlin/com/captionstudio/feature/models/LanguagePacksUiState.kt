package com.captionstudio.feature.models

import com.captionstudio.data.models.ModelStatus
import com.captionstudio.data.models.SpeechModelSpec

data class ModelRowUi(
    val spec: SpeechModelSpec,
    val status: ModelStatus,
    val badge: String?,
    val note: String?,
)

data class LanguagePacksUiState(
    val rows: List<ModelRowUi> = emptyList(),
    val deviceSummary: String = "",
    val warmNotice: String? = null,
)
