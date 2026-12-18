package com.captionstudio.speech.api

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.core.content.ContextCompat
import com.captionstudio.core.model.CaptionDocument
import com.captionstudio.core.model.CaptionLanguage
import com.captionstudio.core.model.SpeechEngineType
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

enum class VideoCaptionPhase {
    IDLE,
    PROCESSING,
    DONE,
    FAILED,
}

data class VideoCaptionState(
    val phase: VideoCaptionPhase = VideoCaptionPhase.IDLE,
    val engine: SpeechEngineType? = null,
    val progressPercent: Int = 0,
    val document: CaptionDocument? = null,
    val errorMessage: String? = null,
)

internal object VideoCaptionStateStore {
    private val _state = MutableStateFlow(VideoCaptionState())
    val state: StateFlow<VideoCaptionState> = _state.asStateFlow()

    fun set(state: VideoCaptionState) {
        _state.value = state
    }

    fun update(transform: (VideoCaptionState) -> VideoCaptionState) {
        _state.update(transform)
    }
}

object VideoCaptionController {
    val state: StateFlow<VideoCaptionState> = VideoCaptionStateStore.state

    fun start(
        context: Context,
        videoUri: Uri,
        displayName: String,
        engine: SpeechEngineType,
        language: CaptionLanguage,
        modelPath: String?,
    ) {
        val appContext = context.applicationContext
        VideoCaptionStateStore.set(
            VideoCaptionState(
                phase = VideoCaptionPhase.PROCESSING,
                engine = engine,
                progressPercent = 0,
            ),
        )
        val intent = Intent(appContext, VideoCaptionService::class.java).apply {
            action = VideoCaptionService.ACTION_START
            putExtra(VideoCaptionService.EXTRA_VIDEO_URI, videoUri.toString())
            putExtra(VideoCaptionService.EXTRA_DISPLAY_NAME, displayName)
            putExtra(VideoCaptionService.EXTRA_ENGINE, engine.id)
            putExtra(VideoCaptionService.EXTRA_LANGUAGE, language.code)
            putExtra(VideoCaptionService.EXTRA_MODEL_PATH, modelPath)
        }
        runCatching {
            ContextCompat.startForegroundService(appContext, intent)
        }.onFailure {
            VideoCaptionStateStore.set(
                VideoCaptionState(
                    phase = VideoCaptionPhase.FAILED,
                    engine = engine,
                    errorMessage = "Couldn't start making captions. Please try again.",
                ),
            )
        }
    }

    fun cancel(context: Context) {
        val appContext = context.applicationContext
        if (VideoCaptionStateStore.state.value.phase == VideoCaptionPhase.PROCESSING) {
            VideoCaptionStateStore.set(VideoCaptionState())
        }
        val intent = Intent(appContext, VideoCaptionService::class.java)
            .setAction(VideoCaptionService.ACTION_CANCEL)
        runCatching { appContext.startService(intent) }
    }

    fun dismissResult() {
        VideoCaptionStateStore.update { state ->
            if (state.phase == VideoCaptionPhase.PROCESSING) state else VideoCaptionState()
        }
    }

    fun clearError() {
        VideoCaptionStateStore.update { state ->
            if (state.phase == VideoCaptionPhase.FAILED) VideoCaptionState() else state
        }
    }
}
