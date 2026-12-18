package com.captionstudio.feature.live

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.captionstudio.core.model.CaptionLanguage
import com.captionstudio.core.model.SpeechEngineType
import com.captionstudio.data.models.DeviceProfile
import com.captionstudio.data.models.DeviceProfiler
import com.captionstudio.data.models.EngineAdvisor
import com.captionstudio.data.models.ModelRepository
import com.captionstudio.data.models.ModelStatus
import com.captionstudio.data.models.SpeechModelCatalog
import com.captionstudio.speech.api.LiveCaptionController
import com.captionstudio.speech.api.LiveCaptionPhase
import com.captionstudio.speech.api.LiveCaptionState
import com.captionstudio.speech.api.SystemSpeechSupport
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import java.util.Locale

private data class LiveSetupSnapshot(
    val deviceProfile: DeviceProfile,
    val language: CaptionLanguage,
    val engine: SpeechEngineType,
    val states: Map<String, ModelStatus>,
    val localError: String?,
)

class LiveCaptionsViewModel(application: Application) : AndroidViewModel(application) {

    private val appContext = application.applicationContext
    private val repository = ModelRepository.getInstance(appContext)
    private val builtInVoiceAvailable = SystemSpeechSupport.isBuiltInAvailable(appContext)

    private val initialProfile = DeviceProfiler.read(appContext)
    private val profile = MutableStateFlow(initialProfile)
    private val initialLanguage = CaptionLanguage.defaultForLocale(Locale.getDefault().language)
    private val selectedLanguage = MutableStateFlow(initialLanguage)
    private val selectedEngine = MutableStateFlow(
        LiveCaptionController.state.value
            .takeIf { it.phase != LiveCaptionPhase.IDLE }
            ?.engine
            ?: EngineAdvisor.initialSelection(
                profile = initialProfile,
                isLive = true,
                builtInVoiceAvailable = builtInVoiceAvailable,
                language = initialLanguage,
                states = repository.states.value,
            ),
    )
    private val localError = MutableStateFlow<String?>(null)

    private val setupFlow: Flow<LiveSetupSnapshot> = combine(
        profile,
        selectedLanguage,
        selectedEngine,
        repository.states,
        localError,
    ) { deviceProfile, language, engine, states, localError ->
        LiveSetupSnapshot(
            deviceProfile = deviceProfile,
            language = language,
            engine = engine,
            states = states,
            localError = localError,
        )
    }

    val uiState: StateFlow<LiveCaptionsUiState> = combine(
        setupFlow,
        LiveCaptionController.state,
    ) { setup, captionState ->
        buildUiState(setup, captionState)
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = buildUiState(
            setup = LiveSetupSnapshot(
                deviceProfile = profile.value,
                language = selectedLanguage.value,
                engine = selectedEngine.value,
                states = repository.states.value,
                localError = localError.value,
            ),
            captionState = LiveCaptionController.state.value,
        ),
    )

    fun onRefresh() {
        val newProfile = DeviceProfiler.read(appContext)
        profile.value = newProfile
        repository.refresh()
        if (LiveCaptionController.state.value.phase != LiveCaptionPhase.IDLE) return
        val advice = EngineAdvisor.choices(
            profile = newProfile,
            isLive = true,
            builtInVoiceAvailable = builtInVoiceAvailable,
            language = selectedLanguage.value,
            states = repository.states.value,
        )
        val current = selectedEngine.value
        if (advice.none { it.engine == current && it.selectable }) {
            selectedEngine.value = EngineAdvisor.initialSelection(
                profile = newProfile,
                isLive = true,
                builtInVoiceAvailable = builtInVoiceAvailable,
                language = selectedLanguage.value,
                states = repository.states.value,
            )
        }
    }

    fun onLanguageSelected(language: CaptionLanguage) {
        if (LiveCaptionController.state.value.phase != LiveCaptionPhase.IDLE) return
        selectedLanguage.value = language
    }

    fun onEngineSelected(engine: SpeechEngineType) {
        if (LiveCaptionController.state.value.phase != LiveCaptionPhase.IDLE) return
        val advice = EngineAdvisor.choices(
            profile = profile.value,
            isLive = true,
            builtInVoiceAvailable = builtInVoiceAvailable,
            language = selectedLanguage.value,
            states = repository.states.value,
        ).firstOrNull { it.engine == engine } ?: return
        if (!advice.selectable) return
        selectedEngine.value = engine
        localError.value = null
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

    fun onStartRequested() {
        val state = uiState.value
        if (!state.canStart) return
        val engine = state.selectedEngine ?: return
        val option = state.selectedOption ?: return
        val modelPath = option.modelSpec?.let { spec -> repository.installedPath(spec.id) }
        if (option.modelSpec != null && modelPath.isNullOrBlank()) {
            localError.value = "Download the selected pack before starting live captions."
            return
        }
        localError.value = null
        LiveCaptionController.start(
            context = appContext,
            engine = engine,
            language = state.selectedLanguage,
            modelPath = modelPath,
        )
    }

    fun onStopRequested() {
        localError.value = null
        LiveCaptionController.stop(appContext)
    }

    fun onMicrophonePermissionDenied() {
        localError.value = "Microphone permission is needed for live captions."
    }

    fun onDismissError() {
        localError.value = null
        LiveCaptionController.clearError()
    }

    fun onClearTranscript() {
        LiveCaptionController.clearLines()
    }

    private fun buildUiState(
        setup: LiveSetupSnapshot,
        captionState: LiveCaptionState,
    ): LiveCaptionsUiState {
        val adviceList = EngineAdvisor.choices(
            profile = setup.deviceProfile,
            isLive = true,
            builtInVoiceAvailable = builtInVoiceAvailable,
            language = setup.language,
            states = setup.states,
        )
        val options = adviceList.map { advice ->
            val spec = advice.modelSpec
            LiveEngineOptionUi(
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
        return LiveCaptionsUiState(
            selectedLanguage = setup.language,
            selectedEngine = setup.engine,
            engineOptions = options,
            phase = captionState.phase,
            lines = captionState.lines,
            partialText = captionState.partialText,
            errorMessage = setup.localError
                ?: captionState.errorMessage.takeIf { captionState.phase == LiveCaptionPhase.IDLE },
            warmNotice = if (setup.deviceProfile.isOverheating) {
                "Your phone is warm. Let it cool before starting live captions."
            } else {
                null
            },
        )
    }
}
