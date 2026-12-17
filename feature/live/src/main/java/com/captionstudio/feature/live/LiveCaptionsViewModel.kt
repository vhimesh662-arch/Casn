package com.captionstudio.feature.live

import androidx.lifecycle.ViewModel
import com.captionstudio.core.model.CaptionLanguage
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import java.util.Locale

class LiveCaptionsViewModel : ViewModel() {

    private val _uiState = MutableStateFlow(
        LiveCaptionsUiState(
            selectedLanguage = CaptionLanguage.defaultForLocale(Locale.getDefault().language),
        ),
    )
    val uiState: StateFlow<LiveCaptionsUiState> = _uiState.asStateFlow()

    fun onLanguageSelected(language: CaptionLanguage) {
        _uiState.update { it.copy(selectedLanguage = language) }
    }

    /**
     * Entry point for starting a live session. Microphone capture and the
     * on-device speech engine are connected in the live-engine phase; until
     * then this shows a clear, non-technical explanation instead of pretending
     * to listen.
     */
    fun onStartRequested() {
        _uiState.update { it.copy(showEngineNotice = true) }
    }

    fun onEngineNoticeDismissed() {
        _uiState.update { it.copy(showEngineNotice = false) }
    }
}
