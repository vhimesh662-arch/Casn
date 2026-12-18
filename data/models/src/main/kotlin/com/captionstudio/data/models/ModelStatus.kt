package com.captionstudio.data.models

enum class DownloadPhase {
    DOWNLOADING,
    VERIFYING,
    EXTRACTING,
}

sealed interface ModelStatus {
    data object NotInstalled : ModelStatus
    data class Downloading(val phase: DownloadPhase, val percent: Int? = null) : ModelStatus
    data class Failed(val message: String) : ModelStatus
    data object Installed : ModelStatus
}
