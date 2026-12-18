package com.captionstudio.data.models

import android.content.Context
import androidx.work.Constraints
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkInfo
import androidx.work.WorkManager
import androidx.work.workDataOf
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.util.concurrent.TimeUnit

/**
 * Single source of truth for speech packs. Download state is driven by
 * WorkManager flows, installation state by integrity-checked files on disk.
 */
class ModelRepository private constructor(context: Context) {

    private val appContext = context.applicationContext
    private val storage = ModelStorage(appContext)
    private val workManager = WorkManager.getInstance(appContext)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    private val _states = MutableStateFlow(initialStates())
    val states: StateFlow<Map<String, ModelStatus>> = _states.asStateFlow()

    init {
        for (spec in SpeechModelCatalog.models) {
            scope.launch {
                workManager.getWorkInfosForUniqueWorkFlow(ModelDownloadWorker.workName(spec.id))
                    .collect { infos -> handleWorkInfos(spec, infos) }
            }
        }
    }

    private fun initialStates(): Map<String, ModelStatus> =
        SpeechModelCatalog.models.associate { spec ->
            spec.id to if (storage.isInstalled(spec)) ModelStatus.Installed else ModelStatus.NotInstalled
        }

    private fun handleWorkInfos(spec: SpeechModelSpec, infos: List<WorkInfo>) {
        if (storage.isInstalled(spec)) {
            update(spec.id, ModelStatus.Installed)
            return
        }

        val active = infos.lastOrNull {
            it.state == WorkInfo.State.ENQUEUED ||
                it.state == WorkInfo.State.RUNNING ||
                it.state == WorkInfo.State.BLOCKED
        }
        if (active != null) {
            if (active.state == WorkInfo.State.RUNNING) {
                val phase = runCatching {
                    DownloadPhase.valueOf(
                        active.progress.getString(ModelDownloadWorker.KEY_PHASE)
                            ?: DownloadPhase.DOWNLOADING.name,
                    )
                }.getOrDefault(DownloadPhase.DOWNLOADING)
                val progress = active.progress.getInt(ModelDownloadWorker.KEY_PROGRESS, -1)
                update(spec.id, ModelStatus.Downloading(phase, progress.takeIf { it >= 0 }))
            } else if (_states.value[spec.id] !is ModelStatus.Downloading) {
                update(spec.id, ModelStatus.Downloading(DownloadPhase.DOWNLOADING, null))
            }
            return
        }

        val latest = infos.lastOrNull()
        when (latest?.state) {
            WorkInfo.State.FAILED -> {
                val message = latest.outputData.getString(ModelDownloadWorker.KEY_ERROR)
                    ?: "Download didn't finish. Tap download to try again."
                update(spec.id, ModelStatus.Failed(message))
            }

            WorkInfo.State.SUCCEEDED -> {
                update(
                    spec.id,
                    if (storage.isInstalled(spec)) {
                        ModelStatus.Installed
                    } else {
                        ModelStatus.Failed("This pack needs to be set up again. Tap download to try again.")
                    },
                )
            }

            WorkInfo.State.CANCELLED -> update(spec.id, ModelStatus.NotInstalled)
            else -> Unit
        }
    }

    fun download(modelId: String) {
        val spec = SpeechModelCatalog.byId(modelId) ?: return
        if (storage.isInstalled(spec)) {
            update(modelId, ModelStatus.Installed)
            return
        }
        val current = _states.value[modelId]
        if (current is ModelStatus.Downloading) return

        update(modelId, ModelStatus.Downloading(DownloadPhase.DOWNLOADING, null))

        val request = OneTimeWorkRequestBuilder<ModelDownloadWorker>()
            .setInputData(workDataOf(ModelDownloadWorker.KEY_MODEL_ID to spec.id))
            .setConstraints(
                Constraints.Builder()
                    .setRequiredNetworkType(NetworkType.CONNECTED)
                    .build(),
            )
            .setBackoffCriteria(
                androidx.work.BackoffPolicy.EXPONENTIAL,
                15,
                TimeUnit.SECONDS,
            )
            .addTag(TAG_MODEL_DOWNLOAD)
            .build()

        workManager.enqueueUniqueWork(
            ModelDownloadWorker.workName(spec.id),
            ExistingWorkPolicy.KEEP,
            request,
        )
    }

    fun cancelDownload(modelId: String) {
        val spec = SpeechModelCatalog.byId(modelId) ?: return
        workManager.cancelUniqueWork(ModelDownloadWorker.workName(spec.id))
        update(modelId, ModelStatus.NotInstalled)
    }

    fun delete(modelId: String) {
        val spec = SpeechModelCatalog.byId(modelId) ?: return
        workManager.cancelUniqueWork(ModelDownloadWorker.workName(spec.id))
        storage.deleteModel(spec.id)
        update(modelId, ModelStatus.NotInstalled)
    }

    fun refresh() {
        val current = _states.value
        val refreshed = current.toMutableMap()
        for (spec in SpeechModelCatalog.models) {
            if (current[spec.id] !is ModelStatus.Downloading) {
                refreshed[spec.id] = if (storage.isInstalled(spec)) {
                    ModelStatus.Installed
                } else {
                    ModelStatus.NotInstalled
                }
            }
        }
        _states.value = refreshed
    }

    fun installedPath(modelId: String): String? {
        val spec = SpeechModelCatalog.byId(modelId) ?: return null
        return storage.installedModelPath(spec)?.absolutePath
    }

    fun isInstalled(modelId: String): Boolean {
        val spec = SpeechModelCatalog.byId(modelId) ?: return false
        return storage.isInstalled(spec)
    }

    fun verifyAllSilently() {
        storage.verifyMarkersSilently()
        refresh()
    }

    private fun update(modelId: String, status: ModelStatus) {
        _states.update { it + (modelId to status) }
    }

    companion object {
        const val TAG_MODEL_DOWNLOAD = "model_download"

        @Volatile
        private var instance: ModelRepository? = null

        fun getInstance(context: Context): ModelRepository {
            return instance ?: synchronized(this) {
                instance ?: ModelRepository(context.applicationContext).also { instance = it }
            }
        }
    }
}
