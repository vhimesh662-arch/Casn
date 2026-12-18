package com.captionstudio.feature.models

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.captionstudio.core.model.SpeechEngineType
import com.captionstudio.core.model.formatFileSize
import com.captionstudio.data.models.DeviceProfile
import com.captionstudio.data.models.DeviceProfiler
import com.captionstudio.data.models.ModelRepository
import com.captionstudio.data.models.ModelStatus
import com.captionstudio.data.models.SpeechModelCatalog
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn

class LanguagePacksViewModel(application: Application) : AndroidViewModel(application) {

    private val repository = ModelRepository.getInstance(application)
    private val profile = MutableStateFlow(DeviceProfiler.read(application))

    val uiState: StateFlow<LanguagePacksUiState> = combine(
        repository.states,
        profile,
    ) { states, deviceProfile ->
        buildState(states, deviceProfile)
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = buildState(repository.states.value, profile.value),
    )

    fun onDownload(modelId: String) = repository.download(modelId)

    fun onCancel(modelId: String) = repository.cancelDownload(modelId)

    fun onDelete(modelId: String) = repository.delete(modelId)

    fun onRefresh() {
        profile.value = DeviceProfiler.read(getApplication<Application>())
        repository.refresh()
    }

    private fun buildState(
        states: Map<String, ModelStatus>,
        deviceProfile: DeviceProfile,
    ): LanguagePacksUiState {
        val rows = SpeechModelCatalog.models.map { spec ->
            val status = states[spec.id] ?: ModelStatus.NotInstalled
            val badge = when {
                spec.engine == SpeechEngineType.VOSK -> "Recommended"
                spec.engine == SpeechEngineType.WHISPER && deviceProfile.canRunHeavyEngine -> "Best accuracy"
                else -> null
            }
            val note = when {
                spec.engine == SpeechEngineType.WHISPER && deviceProfile.isOverheating ->
                    "Phone is warm. Let it cool before using this pack."
                spec.engine == SpeechEngineType.WHISPER && !deviceProfile.canRunHeavyEngine ->
                    "Needs 6 GB+ RAM. Lite packs are recommended for this phone."
                else -> null
            }
            ModelRowUi(spec = spec, status = status, badge = badge, note = note)
        }

        val summary = buildString {
            if (deviceProfile.totalRamBytes > 0L) {
                append("This phone: ")
                append(formatFileSize(deviceProfile.totalRamBytes) ?: "—")
                append(" RAM · ")
                append(formatFileSize(deviceProfile.freeStorageBytes) ?: "—")
                append(" free")
            }
        }

        return LanguagePacksUiState(
            rows = rows,
            deviceSummary = summary,
            warmNotice = if (deviceProfile.isOverheating) {
                "Your phone is warm. Let it cool before generating captions."
            } else {
                null
            },
        )
    }
}
