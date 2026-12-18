package com.captionstudio.speech.api

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.core.content.ContextCompat
import com.captionstudio.core.model.CaptionDocument
import com.captionstudio.core.model.CaptionLanguage
import com.captionstudio.core.model.EngineTranscript
import com.captionstudio.core.model.FusionResult
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlin.math.roundToInt

enum class VideoCaptionPhase {
    IDLE,
    PROCESSING,
    DONE,
    FAILED,
}

enum class VideoStageId(
    val displayName: String,
    val weightPercent: Int,
) {
    PHONE_VOICE("Phone Voice", 20),
    STUDIO_ACCURACY("Studio Accuracy", 30),
    LITE_OFFLINE("Lite Offline", 20),
    TRANSCRIPT_COMPARISON("Compare the results", 5),
    FINAL_CAPTIONS("Prepare captions", 5),
    VIDEO_EXPORT("Save captioned video", 20),
}

enum class VideoStageStatus {
    PENDING,
    RUNNING,
    DONE,
    SKIPPED,
    FAILED,
}

data class VideoStageState(
    val id: VideoStageId,
    val status: VideoStageStatus = VideoStageStatus.PENDING,
    val progressPercent: Int = 0,
    val message: String? = null,
)

enum class VideoExportStatus {
    NOT_STARTED,
    RUNNING,
    DONE,
    FAILED,
}

data class VideoExportState(
    val status: VideoExportStatus = VideoExportStatus.NOT_STARTED,
    val progressPercent: Int = 0,
    val outputPath: String? = null,
    val errorMessage: String? = null,
    val mimeType: String? = "video/mp4",
)

data class VideoCaptionState(
    val phase: VideoCaptionPhase = VideoCaptionPhase.IDLE,
    val sourceUri: String? = null,
    val displayName: String = "",
    val language: CaptionLanguage = CaptionLanguage.ENGLISH,
    val progressPercent: Int = 0,
    val stages: List<VideoStageState> = emptyList(),
    val transcripts: List<EngineTranscript> = emptyList(),
    val fusion: FusionResult? = null,
    val document: CaptionDocument? = null,
    val export: VideoExportState = VideoExportState(),
    val cancelling: Boolean = false,
    val errorMessage: String? = null,
)

internal fun initialVideoStages(): List<VideoStageState> =
    VideoStageId.entries.map { VideoStageState(id = it) }

internal fun computeOverallProgress(stages: List<VideoStageState>): Int {
    if (stages.isEmpty()) return 0
    var total = 0.0
    for (stage in stages) {
        val factor = when (stage.status) {
            VideoStageStatus.PENDING -> 0.0
            VideoStageStatus.RUNNING -> stage.progressPercent.coerceIn(0, 100) / 100.0
            VideoStageStatus.DONE,
            VideoStageStatus.SKIPPED,
            VideoStageStatus.FAILED -> 1.0
        }
        total += stage.id.weightPercent * factor
    }
    return total.roundToInt().coerceIn(0, 100)
}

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

    /**
     * Starts the fixed video pipeline: Phone Voice, Studio Accuracy, Lite
     * Offline, result comparison, caption preparation and video export.
     */
    fun start(
        context: Context,
        videoUri: Uri,
        displayName: String,
        language: CaptionLanguage,
        whisperModelPath: String?,
        voskModelPath: String?,
    ) {
        val appContext = context.applicationContext
        val safeName = displayName.trim().ifBlank { "Video" }
        VideoCaptionStateStore.set(
            VideoCaptionState(
                phase = VideoCaptionPhase.PROCESSING,
                sourceUri = videoUri.toString(),
                displayName = safeName,
                language = language,
                progressPercent = 0,
                stages = initialVideoStages(),
                export = VideoExportState(),
            ),
        )
        val intent = Intent(appContext, VideoCaptionService::class.java).apply {
            action = VideoCaptionService.ACTION_START
            putExtra(VideoCaptionService.EXTRA_VIDEO_URI, videoUri.toString())
            putExtra(VideoCaptionService.EXTRA_DISPLAY_NAME, safeName)
            putExtra(VideoCaptionService.EXTRA_LANGUAGE, language.code)
            putExtra(VideoCaptionService.EXTRA_WHISPER_MODEL_PATH, whisperModelPath)
            putExtra(VideoCaptionService.EXTRA_VOSK_MODEL_PATH, voskModelPath)
        }
        val started = runCatching {
            ContextCompat.startForegroundService(appContext, intent)
        }.isSuccess
        if (!started) {
            VideoCaptionStateStore.set(
                VideoCaptionState(
                    phase = VideoCaptionPhase.FAILED,
                    sourceUri = videoUri.toString(),
                    displayName = safeName,
                    language = language,
                    stages = initialVideoStages(),
                    errorMessage = "Couldn't start making captions. Please try again.",
                ),
            )
        }
    }

    /**
     * Cancels the full processing run. The state stays in PROCESSING with
     * [VideoCaptionState.cancelling] until the service has released the active
     * engine and removed cached audio, then it resets to IDLE.
     */
    fun cancel(context: Context) {
        val appContext = context.applicationContext
        val current = VideoCaptionStateStore.state.value
        if (current.phase != VideoCaptionPhase.PROCESSING) return
        VideoCaptionStateStore.update { state ->
            if (state.phase == VideoCaptionPhase.PROCESSING) {
                state.copy(cancelling = true)
            } else {
                state
            }
        }
        val intent = Intent(appContext, VideoCaptionService::class.java)
            .setAction(VideoCaptionService.ACTION_CANCEL)
        val sent = runCatching { appContext.startService(intent) }.isSuccess
        if (!sent) {
            VideoCaptionStateStore.update { state ->
                if (state.phase == VideoCaptionPhase.PROCESSING) VideoCaptionState() else state
            }
        }
    }

    /**
     * Stops only the video save step. The finished caption document stays in
     * the result state so the user can retry or share the SRT.
     */
    fun cancelExport(context: Context) {
        val appContext = context.applicationContext
        val current = VideoCaptionStateStore.state.value
        if (current.phase != VideoCaptionPhase.DONE) return
        if (current.export.status != VideoExportStatus.RUNNING &&
            current.export.status != VideoExportStatus.NOT_STARTED
        ) {
            return
        }
        val intent = Intent(appContext, VideoCaptionService::class.java)
            .setAction(VideoCaptionService.ACTION_CANCEL_EXPORT)
        runCatching { appContext.startService(intent) }
    }

    /**
     * Retries saving the video from the stored finished captions without
     * re-running the speech engines.
     */
    fun retryExport(context: Context) {
        val appContext = context.applicationContext
        val current = VideoCaptionStateStore.state.value
        if (current.phase != VideoCaptionPhase.DONE) return
        if (current.document == null || current.sourceUri.isNullOrBlank()) return
        if (current.export.status == VideoExportStatus.RUNNING ||
            current.export.status == VideoExportStatus.DONE
        ) {
            return
        }
        VideoCaptionStateStore.update { state ->
            if (state.phase == VideoCaptionPhase.DONE && state.document != null) {
                val stages = state.stages.map { stage ->
                    if (stage.id == VideoStageId.VIDEO_EXPORT) {
                        stage.copy(
                            status = VideoStageStatus.RUNNING,
                            progressPercent = 0,
                            message = "Saving captioned video…",
                        )
                    } else {
                        stage
                    }
                }
                state.copy(
                    stages = stages,
                    progressPercent = computeOverallProgress(stages),
                    export = VideoExportState(
                        status = VideoExportStatus.RUNNING,
                        progressPercent = 0,
                        errorMessage = null,
                    ),
                )
            } else {
                state
            }
        }
        val intent = Intent(appContext, VideoCaptionService::class.java)
            .setAction(VideoCaptionService.ACTION_RETRY_EXPORT)
        val started = runCatching {
            ContextCompat.startForegroundService(appContext, intent)
        }.isSuccess
        if (!started) {
            val message = "Couldn't start saving the video. Please try again."
            VideoCaptionStateStore.update { state ->
                if (state.phase == VideoCaptionPhase.DONE && state.document != null) {
                    val stages = state.stages.map { stage ->
                        if (stage.id == VideoStageId.VIDEO_EXPORT) {
                            stage.copy(status = VideoStageStatus.FAILED, message = message)
                        } else {
                            stage
                        }
                    }
                    state.copy(
                        stages = stages,
                        progressPercent = computeOverallProgress(stages),
                        export = state.export.copy(
                            status = VideoExportStatus.FAILED,
                            errorMessage = message,
                        ),
                    )
                } else {
                    state
                }
            }
        }
    }

    /**
     * Clears a finished result or an error. If the video save is still
     * running, it is cancelled first and the state resets immediately so late
     * export callbacks cannot overwrite the cleared screen.
     */
    fun dismissResult(context: Context) {
        val appContext = context.applicationContext
        val current = VideoCaptionStateStore.state.value
        if (current.phase == VideoCaptionPhase.PROCESSING) return
        if (current.phase == VideoCaptionPhase.DONE &&
            (current.export.status == VideoExportStatus.RUNNING ||
                current.export.status == VideoExportStatus.NOT_STARTED)
        ) {
            val intent = Intent(appContext, VideoCaptionService::class.java)
                .setAction(VideoCaptionService.ACTION_CANCEL_EXPORT)
            runCatching { appContext.startService(intent) }
        }
        VideoCaptionStateStore.set(VideoCaptionState())
    }

    fun clearError() {
        VideoCaptionStateStore.update { state ->
            if (state.phase == VideoCaptionPhase.FAILED) VideoCaptionState() else state
        }
    }
}
