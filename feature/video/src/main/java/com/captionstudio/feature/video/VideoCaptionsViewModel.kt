package com.captionstudio.feature.video

import android.app.Application
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.provider.OpenableColumns
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.captionstudio.core.model.CaptionLanguage
import com.captionstudio.core.model.SpeechEngineType
import com.captionstudio.core.model.VideoAssetInfo
import com.captionstudio.data.models.DeviceProfile
import com.captionstudio.data.models.DeviceProfiler
import com.captionstudio.data.models.EngineAdvisor
import com.captionstudio.data.models.ModelRepository
import com.captionstudio.data.models.ModelStatus
import com.captionstudio.data.models.SpeechModelCatalog
import com.captionstudio.speech.api.SystemSpeechSupport
import com.captionstudio.speech.api.VideoCaptionController
import com.captionstudio.speech.api.VideoCaptionPhase
import com.captionstudio.speech.api.VideoCaptionState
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
)

private data class VideoSetupSnapshot(
    val pick: VideoPickState,
    val language: CaptionLanguage,
    val engine: SpeechEngineType,
    val deviceProfile: DeviceProfile,
    val states: Map<String, ModelStatus>,
)

class VideoCaptionsViewModel(application: Application) : AndroidViewModel(application) {

    private val appContext = application.applicationContext
    private val repository = ModelRepository.getInstance(appContext)
    private val builtInVoiceAvailable = SystemSpeechSupport.isBuiltInAvailable(appContext)

    private val initialProfile = DeviceProfiler.read(appContext)
    private val profile = MutableStateFlow(initialProfile)
    private val selectedLanguage = MutableStateFlow(
        CaptionLanguage.defaultForLocale(Locale.getDefault().language),
    )
    private val selectedEngine = MutableStateFlow(
        EngineAdvisor.initialSelection(
            profile = initialProfile,
            isLive = false,
            builtInVoiceAvailable = builtInVoiceAvailable,
            language = selectedLanguage.value,
            states = repository.states.value,
        ),
    )
    private val pickState = MutableStateFlow(VideoPickState())

    private val setupFlow: Flow<VideoSetupSnapshot> = combine(
        pickState,
        selectedLanguage,
        selectedEngine,
        profile,
        repository.states,
    ) { pick, language, engine, deviceProfile, states ->
        VideoSetupSnapshot(
            pick = pick,
            language = language,
            engine = engine,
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
                engine = selectedEngine.value,
                deviceProfile = profile.value,
                states = repository.states.value,
            ),
            captionState = VideoCaptionController.state.value,
        ),
    )

    fun onRefresh() {
        val newProfile = DeviceProfiler.read(appContext)
        profile.value = newProfile
        repository.refresh()
        val advice = EngineAdvisor.choices(
            profile = newProfile,
            isLive = false,
            builtInVoiceAvailable = builtInVoiceAvailable,
            language = selectedLanguage.value,
            states = repository.states.value,
        )
        val current = selectedEngine.value
        if (advice.none { it.engine == current && it.selectable }) {
            selectedEngine.value = EngineAdvisor.initialSelection(
                profile = newProfile,
                isLive = false,
                builtInVoiceAvailable = builtInVoiceAvailable,
                language = selectedLanguage.value,
                states = repository.states.value,
            )
        }
    }

    fun onVideoPicked(uri: Uri?) {
        if (uri == null) return

        if (VideoCaptionController.state.value.phase == VideoCaptionPhase.PROCESSING) {
            VideoCaptionController.cancel(appContext)
        }
        VideoCaptionController.dismissResult()

        pickState.update { it.copy(isLoading = true, errorMessage = null) }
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

    fun onEngineSelected(engine: SpeechEngineType) {
        if (VideoCaptionController.state.value.phase == VideoCaptionPhase.PROCESSING) return
        val advice = EngineAdvisor.choices(
            profile = profile.value,
            isLive = false,
            builtInVoiceAvailable = builtInVoiceAvailable,
            language = selectedLanguage.value,
            states = repository.states.value,
        ).firstOrNull { it.engine == engine } ?: return
        if (!advice.selectable) return
        selectedEngine.value = engine
    }

    fun onDownloadPack() {
        val spec = SpeechModelCatalog.modelFor(
            engine = selectedEngine.value,
            language = selectedLanguage.value,
        ) ?: return
        repository.download(spec.id)
    }

    fun onCancelDownload() {
        val spec = SpeechModelCatalog.modelFor(
            engine = selectedEngine.value,
            language = selectedLanguage.value,
        ) ?: return
        repository.cancelDownload(spec.id)
    }

    fun onGenerateRequested() {
        val state = uiState.value
        if (!state.canGenerate) return
        val video = state.selectedVideo ?: return
        val engine = state.selectedEngine ?: return
        val option = state.selectedOption ?: return
        val modelPath = option.modelSpec?.let { spec -> repository.installedPath(spec.id) }
        if (option.modelSpec != null && modelPath.isNullOrBlank()) return

        VideoCaptionController.start(
            context = appContext,
            videoUri = Uri.parse(video.uri),
            displayName = video.displayName,
            engine = engine,
            language = state.selectedLanguage,
            modelPath = modelPath,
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

    fun onDismissResult() {
        VideoCaptionController.dismissResult()
    }

    private fun buildUiState(
        setup: VideoSetupSnapshot,
        captionState: VideoCaptionState,
    ): VideoCaptionsUiState {
        val adviceList = EngineAdvisor.choices(
            profile = setup.deviceProfile,
            isLive = false,
            builtInVoiceAvailable = builtInVoiceAvailable,
            language = setup.language,
            states = setup.states,
        )
        val options = adviceList.map { advice ->
            val spec = advice.modelSpec
            VideoEngineOptionUi(
                engine = advice.engine,
                recommended = advice.recommended,
                selectable = advice.selectable,
                selected = advice.engine == setup.engine,
                warning = advice.warning,
                modelSpec = spec,
                modelStatus = if (spec == null) {
                    null
                } else {
                    setup.states[spec.id] ?: ModelStatus.NotInstalled
                },
            )
        }
        return VideoCaptionsUiState(
            selectedVideo = setup.pick.video,
            selectedLanguage = setup.language,
            selectedEngine = setup.engine,
            engineOptions = options,
            isLoadingVideo = setup.pick.isLoading,
            videoErrorMessage = setup.pick.errorMessage,
            warmNotice = if (setup.deviceProfile.isOverheating) {
                "Your phone is warm. Let it cool before generating captions."
            } else {
                null
            },
            isProcessing = captionState.phase == VideoCaptionPhase.PROCESSING,
            progressPercent = captionState.progressPercent.coerceIn(0, 100),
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
        )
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
}
