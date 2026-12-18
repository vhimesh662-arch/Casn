package com.captionstudio.feature.video

import android.app.Application
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Build
import android.provider.OpenableColumns
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.captionstudio.core.model.CaptionLanguage
import com.captionstudio.core.model.SpeechEngineType
import com.captionstudio.core.model.VideoAssetInfo
import com.captionstudio.data.models.DeviceProfile
import com.captionstudio.data.models.DeviceProfiler
import com.captionstudio.data.models.ModelRepository
import com.captionstudio.data.models.ModelStatus
import com.captionstudio.data.models.SpeechModelCatalog
import com.captionstudio.speech.api.SystemSpeechSupport
import com.captionstudio.speech.api.VideoCaptionController
import com.captionstudio.speech.api.VideoCaptionPhase
import com.captionstudio.speech.api.VideoCaptionState
import com.captionstudio.speech.api.VideoExportState
import com.captionstudio.speech.api.VideoStageId
import com.captionstudio.speech.api.VideoStageStatus
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Locale

private data class VideoPickState(
    val video: VideoAssetInfo? = null,
    val isLoading: Boolean = false,
    val errorMessage: String? = null,
    val setupErrorMessage: String? = null,
)

private data class VideoSetupSnapshot(
    val pick: VideoPickState,
    val language: CaptionLanguage,
    val deviceProfile: DeviceProfile,
    val states: Map<String, ModelStatus>,
)

class VideoCaptionsViewModel(application: Application) : AndroidViewModel(application) {

    private val appContext = application.applicationContext
    private val repository = ModelRepository.getInstance(appContext)
    private val builtInVoiceAvailableForVideo =
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            SystemSpeechSupport.isBuiltInAvailable(appContext)

    private val initialProfile = DeviceProfiler.read(appContext)
    private val profile = MutableStateFlow(initialProfile)
    private val selectedLanguage = MutableStateFlow(
        CaptionLanguage.defaultForLocale(Locale.getDefault().language),
    )
    private val pickState = MutableStateFlow(VideoPickState())

    private val setupFlow: Flow<VideoSetupSnapshot> = combine(
        pickState,
        selectedLanguage,
        profile,
        repository.states,
    ) { pick, language, deviceProfile, states ->
        VideoSetupSnapshot(
            pick = pick,
            language = language,
            deviceProfile = deviceProfile,
            states = states,
        )
    }

    val uiState: StateFlow<VideoCaptionsUiState> = combine(
        setupFlow,
        VideoCaptionController.state,
    ) { setup, captionState ->
        buildUiState(setup, captionState)
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = buildUiState(
            setup = VideoSetupSnapshot(
                pick = pickState.value,
                language = selectedLanguage.value,
                deviceProfile = profile.value,
                states = repository.states.value,
            ),
            captionState = VideoCaptionController.state.value,
        ),
    )

    fun onRefresh() {
        profile.value = DeviceProfiler.read(appContext)
        repository.refresh()
    }

    fun onVideoPicked(uri: Uri?) {
        if (uri == null) return

        val captionState = VideoCaptionController.state.value
        if (captionState.phase == VideoCaptionPhase.PROCESSING) {
            VideoCaptionController.cancel(appContext)
        }
        VideoCaptionController.dismissResult(appContext)

        pickState.update {
            it.copy(isLoading = true, errorMessage = null, setupErrorMessage = null)
        }
        viewModelScope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching { readVideoInfo(uri) }
            }
            result.onSuccess { video ->
                pickState.update {
                    it.copy(
                        video = video,
                        isLoading = false,
                        errorMessage = if (video.hasAudio) {
                            null
                        } else {
                            "This video has no audio track to caption."
                        },
                    )
                }
            }.onFailure {
                pickState.update {
                    it.copy(
                        isLoading = false,
                        errorMessage = "We couldn't read that video. Please try another file.",
                    )
                }
            }
        }
    }

    fun onLanguageSelected(language: CaptionLanguage) {
        if (VideoCaptionController.state.value.phase == VideoCaptionPhase.PROCESSING) return
        selectedLanguage.value = language
    }

    fun onDownloadPack(modelId: String) {
        repository.download(modelId)
    }

    fun onCancelDownload(modelId: String) {
        repository.cancelDownload(modelId)
    }

    fun onGenerateRequested() {
        val state = uiState.value
        if (!state.canGenerate) return
        val video = state.selectedVideo ?: return
        val whisperSpec = SpeechModelCatalog.whisperModel()
        val voskSpec = SpeechModelCatalog.modelFor(
            engine = SpeechEngineType.VOSK,
            language = state.selectedLanguage,
        ) ?: return
        val whisperPath = repository.installedPath(whisperSpec.id)
        val voskPath = repository.installedPath(voskSpec.id)
        if (whisperPath.isNullOrBlank() || voskPath.isNullOrBlank()) {
            repository.refresh()
            pickState.update {
                it.copy(
                    setupErrorMessage =
                        "The language packs aren't ready. Download them again and try.",
                )
            }
            return
        }
        pickState.update { it.copy(setupErrorMessage = null) }

        VideoCaptionController.start(
            context = appContext,
            videoUri = Uri.parse(video.uri),
            displayName = video.displayName,
            language = state.selectedLanguage,
            whisperModelPath = whisperPath,
            voskModelPath = voskPath,
        )
    }

    fun onCancelProcessing() {
        VideoCaptionController.cancel(appContext)
    }

    fun onDismissProcessingError() {
        VideoCaptionController.clearError()
    }

    fun onDismissVideoError() {
        pickState.update { it.copy(errorMessage = null) }
    }

    fun onDismissSetupError() {
        pickState.update { it.copy(setupErrorMessage = null) }
    }

    fun onCancelExport() {
        VideoCaptionController.cancelExport(appContext)
    }

    fun onRetryExport() {
        VideoCaptionController.retryExport(appContext)
    }

    fun onDismissResult() {
        VideoCaptionController.dismissResult(appContext)
    }

    private fun buildUiState(
        setup: VideoSetupSnapshot,
        captionState: VideoCaptionState,
    ): VideoCaptionsUiState {
        val whisperSpec = SpeechModelCatalog.whisperModel()
        val voskSpec = SpeechModelCatalog.modelFor(
            engine = SpeechEngineType.VOSK,
            language = setup.language,
        )
        val requiredPacks = buildList {
            add(
                RequiredPackUi(
                    roleName = "Studio Accuracy",
                    spec = whisperSpec,
                    status = setup.states[whisperSpec.id] ?: ModelStatus.NotInstalled,
                ),
            )
            if (voskSpec != null) {
                add(
                    RequiredPackUi(
                        roleName = "Lite Offline (${setup.language.displayName})",
                        spec = voskSpec,
                        status = setup.states[voskSpec.id] ?: ModelStatus.NotInstalled,
                    ),
                )
            }
        }

        val stageStates = captionState.stages.associateBy { it.id }
        val stages = VideoStageId.entries.map { id ->
            val stage = stageStates[id]
            VideoStageUi(
                id = id,
                title = id.displayName,
                description = stageDescription(id),
                status = stage?.status ?: VideoStageStatus.PENDING,
                progressPercent = stage?.progressPercent ?: 0,
                message = stage?.message,
            )
        }

        val profile = setup.deviceProfile
        val lowRam = profile.totalRamBytes in 1L until SIX_GIB

        return VideoCaptionsUiState(
            selectedVideo = setup.pick.video,
            selectedLanguage = setup.language,
            requiredPacks = requiredPacks,
            isLoadingVideo = setup.pick.isLoading,
            videoErrorMessage = setup.pick.errorMessage,
            setupErrorMessage = setup.pick.setupErrorMessage,
            warmNotice = if (profile.isOverheating) {
                "Your phone is warm. Studio Accuracy will be skipped to help it cool down; the other steps will still make your captions."
            } else {
                null
            },
            lowRamNotice = if (lowRam) {
                "This phone has less memory, so Studio Accuracy may take longer or struggle on long videos."
            } else {
                null
            },
            phoneVoiceNotice = if (builtInVoiceAvailableForVideo) {
                null
            } else {
                "Phone Voice isn't available for videos on this phone. The other steps will still make your captions."
            },
            isProcessing = captionState.phase == VideoCaptionPhase.PROCESSING,
            cancelling = captionState.cancelling,
            progressPercent = captionState.progressPercent.coerceIn(0, 100),
            stages = stages,
            processingErrorMessage = if (captionState.phase == VideoCaptionPhase.FAILED) {
                captionState.errorMessage
                    ?: "Something went wrong while making captions. Please try again."
            } else {
                null
            },
            document = if (captionState.phase == VideoCaptionPhase.DONE) {
                captionState.document
            } else {
                null
            },
            export = if (captionState.phase == VideoCaptionPhase.DONE) {
                captionState.export
            } else {
                VideoExportState()
            },
        )
    }

    private fun stageDescription(id: VideoStageId): String = when (id) {
        VideoStageId.PHONE_VOICE -> "Quick pass with your phone's built-in voice."
        VideoStageId.STUDIO_ACCURACY -> "More accurate pass for tricky words."
        VideoStageId.LITE_OFFLINE -> "Fast offline pass to double-check the words."
        VideoStageId.TRANSCRIPT_COMPARISON -> "Compare the results and agree on the best words."
        VideoStageId.FINAL_CAPTIONS -> "Tidy the captions and mark anything uncertain."
        VideoStageId.VIDEO_EXPORT -> "Save captions into a new copy of your video."
    }

    private fun readVideoInfo(uri: Uri): VideoAssetInfo {
        val application = getApplication<Application>()
        val resolver = application.contentResolver

        var displayName = uri.lastPathSegment?.substringAfterLast('/') ?: "Selected video"
        var sizeBytes: Long? = null

        runCatching {
            resolver.query(
                uri,
                arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE),
                null,
                null,
                null,
            )?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val nameIndex = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    if (nameIndex >= 0 && !cursor.isNull(nameIndex)) {
                        displayName = cursor.getString(nameIndex)
                    }
                    val sizeIndex = cursor.getColumnIndex(OpenableColumns.SIZE)
                    if (sizeIndex >= 0 && !cursor.isNull(sizeIndex)) {
                        sizeBytes = cursor.getLong(sizeIndex)
                    }
                }
            }
        }

        val mimeType = runCatching { resolver.getType(uri) }.getOrNull()
        val retriever = MediaMetadataRetriever()
        return try {
            retriever.setDataSource(application, uri)
            val durationMs = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)
                ?.toLongOrNull()
                ?.coerceAtLeast(0L)
                ?: 0L
            val width = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)
                ?.toIntOrNull()
                ?.takeIf { it > 0 }
            val height = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)
                ?.toIntOrNull()
                ?.takeIf { it > 0 }
            val hasAudio = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_HAS_AUDIO)
                ?.equals("yes", ignoreCase = true)
                ?: true

            VideoAssetInfo(
                uri = uri.toString(),
                displayName = displayName,
                durationMs = durationMs,
                sizeBytes = sizeBytes,
                width = width,
                height = height,
                mimeType = mimeType,
                hasAudio = hasAudio,
            )
        } catch (_: Exception) {
            VideoAssetInfo(
                uri = uri.toString(),
                displayName = displayName,
                sizeBytes = sizeBytes,
                mimeType = mimeType,
                hasAudio = true,
            )
        } finally {
            runCatching { retriever.release() }
        }
    }

    companion object {
        private const val SIX_GIB = 6L * 1024L * 1024L * 1024L
    }
}
