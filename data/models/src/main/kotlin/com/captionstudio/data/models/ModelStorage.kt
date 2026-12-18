package com.captionstudio.data.models

import android.content.Context
import java.io.File

/**
 * Owns the on-disk layout for downloaded speech models:
 *
 * filesDir/models/<modelId>/...             extracted model files
 * filesDir/models/<modelId>/.verified       marker containing the verified sha256
 * filesDir/model-downloads/<modelId>.part   resumable download
 */
class ModelStorage(context: Context) {

    private val appContext = context.applicationContext
    private val modelsRoot = File(appContext.filesDir, "models")
    private val downloadsRoot = File(appContext.filesDir, "model-downloads")

    init {
        modelsRoot.mkdirs()
        downloadsRoot.mkdirs()
    }

    fun modelDir(modelId: String): File = File(modelsRoot, modelId)

    fun markerFile(modelId: String): File = File(modelDir(modelId), MARKER_NAME)

    fun partFile(modelId: String): File = File(downloadsRoot, "$modelId.part")

    fun stagingDir(modelId: String): File = File(downloadsRoot, "$modelId-staging")

    fun markerMatches(spec: SpeechModelSpec): Boolean {
        val marker = markerFile(spec.id)
        if (!marker.isFile) return false
        val stored = runCatching { marker.readText().trim() }.getOrNull() ?: return false
        return stored == spec.sha256
    }

    /**
     * Returns the directory/file path the speech engine should load, or null if
     * the model is missing or its integrity marker does not match the catalog.
     */
    fun installedModelPath(spec: SpeechModelSpec): File? {
        if (!markerMatches(spec)) return null
        return when (spec.fileKind) {
            ModelFileKind.VOSK_ZIP -> findVoskRoot(modelDir(spec.id))
            ModelFileKind.WHISPER_FILE -> File(modelDir(spec.id), WHISPER_FILE_NAME)
                .takeIf { it.isFile && it.length() > 0L }
        }
    }

    fun isInstalled(spec: SpeechModelSpec): Boolean = installedModelPath(spec) != null

    fun writeMarker(spec: SpeechModelSpec) {
        val dir = modelDir(spec.id)
        if (!dir.isDirectory) error("Model directory is missing")
        markerFile(spec.id).writeText(spec.sha256)
    }

    fun deleteModel(modelId: String) {
        modelDir(modelId).deleteRecursively()
        partFile(modelId).delete()
        stagingDir(modelId).deleteRecursively()
    }

    fun cleanupDownloadArtifacts(modelId: String) {
        partFile(modelId).delete()
        stagingDir(modelId).deleteRecursively()
    }

    /**
     * Deletes leftover partial files only when there is no active worker using
     * them (called from the silent compatibility check).
     */
    fun verifyMarkersSilently() {
        for (spec in SpeechModelCatalog.models) {
            val marker = markerFile(spec.id)
            if (marker.exists() && installedModelPath(spec) == null) {
                deleteModel(spec.id)
            }
        }
    }

    companion object {
        const val MARKER_NAME = ".verified"
        const val WHISPER_FILE_NAME = "model.bin"

        fun findVoskRoot(dir: File): File? {
            if (!dir.isDirectory) return null
            if (File(dir, "am/final.mdl").isFile) return dir
            return dir.walkTopDown()
                .maxDepth(4)
                .filter { it.isFile && it.name == "final.mdl" && it.parentFile?.name == "am" }
                .mapNotNull { it.parentFile?.parentFile }
                .firstOrNull { File(it, "conf").isDirectory }
        }
    }
}
