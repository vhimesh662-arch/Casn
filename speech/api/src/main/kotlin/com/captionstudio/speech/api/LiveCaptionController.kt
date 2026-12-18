package com.captionstudio.speech.api

import android.content.Context
import android.content.Intent
import androidx.core.content.ContextCompat
import com.captionstudio.core.model.CaptionLanguage
import com.captionstudio.core.model.SpeechEngineType
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

enum class LiveCaptionPhase {
    IDLE,
    STARTING,
    LISTENING,
}

data class LiveCaptionLine(
    val id: Long,
    val text: String,
)

data class LiveCaptionState(
    val phase: LiveCaptionPhase = LiveCaptionPhase.IDLE,
    val engine: SpeechEngineType? = null,
    val partialText: String = "",
    val lines: List<LiveCaptionLine> = emptyList(),
    val errorMessage: String? = null,
)

internal object LiveCaptionStateStore {
    private val _state = MutableStateFlow(LiveCaptionState())
    val state: StateFlow<LiveCaptionState> = _state.asStateFlow()

    fun set(state: LiveCaptionState) {
        _state.value = state
    }

    fun update(transform: (LiveCaptionState) -> LiveCaptionState) {
        _state.update(transform)
    }
}

object LiveCaptionController {
    val state: StateFlow<LiveCaptionState> = LiveCaptionStateStore.state

    fun start(
        context: Context,
        engine: SpeechEngineType,
        language: CaptionLanguage,
        modelPath: String?,
    ) {
        val appContext = context.applicationContext
        LiveCaptionStateStore.set(
            LiveCaptionState(
                phase = LiveCaptionPhase.STARTING,
                engine = engine,
            ),
        )
        val intent = Intent(appContext, LiveCaptionService::class.java).apply {
            action = LiveCaptionService.ACTION_START
            putExtra(LiveCaptionService.EXTRA_ENGINE, engine.id)
            putExtra(LiveCaptionService.EXTRA_LANGUAGE, language.code)
            putExtra(LiveCaptionService.EXTRA_MODEL_PATH, modelPath)
        }
        runCatching {
            ContextCompat.startForegroundService(appContext, intent)
        }.onFailure {
            LiveCaptionStateStore.set(
                LiveCaptionState(
                    phase = LiveCaptionPhase.IDLE,
                    errorMessage = "Couldn't start live captions. Please try again.",
                ),
            )
        }
    }

    fun stop(context: Context) {
        val appContext = context.applicationContext
        runCatching {
            appContext.stopService(Intent(appContext, LiveCaptionService::class.java))
        }
        LiveCaptionStateStore.update { state ->
            if (state.phase == LiveCaptionPhase.IDLE) {
                state
            } else {
                state.copy(phase = LiveCaptionPhase.IDLE, partialText = "")
            }
        }
    }

    fun clearError() {
        LiveCaptionStateStore.update { it.copy(errorMessage = null) }
    }

    fun clearLines() {
        LiveCaptionStateStore.update {
            if (it.phase == LiveCaptionPhase.IDLE) {
                it.copy(lines = emptyList(), partialText = "", errorMessage = null)
            } else {
                it
            }
        }
    }
}
