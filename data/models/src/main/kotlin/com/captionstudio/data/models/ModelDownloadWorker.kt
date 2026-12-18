package com.captionstudio.data.models

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.pm.ServiceInfo
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.work.CoroutineWorker
import androidx.work.Data
import androidx.work.ForegroundInfo
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import java.util.zip.ZipInputStream

/**
 * Resumable, integrity-checked model download.
 *
 * Steps: download to a .part file (HTTP Range resume) -> verify pinned SHA-256
 * -> extract/install into filesDir/models/<id> -> write .verified marker.
 * A pack that is already verified is never downloaded again.
 */
class ModelDownloadWorker(
    appContext: Context,
    params: WorkerParameters,
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        val modelId = inputData.getString(KEY_MODEL_ID)
            ?: return Result.failure(errorData("Pack information was missing."))
        val spec = SpeechModelCatalog.byId(modelId)
            ?: return Result.failure(errorData("This pack isn't available."))
        val storage = ModelStorage(applicationContext)

        if (storage.isInstalled(spec)) {
            storage.cleanupDownloadArtifacts(spec.id)
            return Result.success()
        }

        createNotificationChannel()
        return try {
            setForeground(foregroundInfo(spec, 0, "Starting download…"))
            setProgress(progressData(DownloadPhase.DOWNLOADING, 0))

            val part = storage.partFile(spec.id)
            part.parentFile?.mkdirs()

            downloadResumable(spec, part) { percent ->
                setProgress(progressData(DownloadPhase.DOWNLOADING, percent))
                setForeground(
                    foregroundInfo(
                        spec,
                        percent,
                        if (percent >= 100) "Checking pack…" else "Downloading… $percent%",
                    ),
                )
            }

            currentCoroutineContext().ensureActive()
            if (part.length() != spec.sizeBytes) {
                storage.cleanupDownloadArtifacts(spec.id)
                return Result.failure(
                    errorData("The pack didn't download completely. Tap download to try again."),
                )
            }

            setProgress(progressData(DownloadPhase.VERIFYING, null))
            setForeground(foregroundInfo(spec, null, "Checking pack…"))
            val digest = sha256(part)
            if (!digest.equals(spec.sha256, ignoreCase = true)) {
                storage.cleanupDownloadArtifacts(spec.id)
                return Result.failure(
                    errorData("The pack didn't pass its safety check. Tap download to try again."),
                )
            }

            currentCoroutineContext().ensureActive()
            setProgress(progressData(DownloadPhase.EXTRACTING, null))
            setForeground(foregroundInfo(spec, null, "Finishing pack…"))
            install(spec, part, storage)
            storage.cleanupDownloadArtifacts(spec.id)
            Result.success()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: IOException) {
            if (runAttemptCount < MAX_NETWORK_ATTEMPTS) {
                Result.retry()
            } else {
                Result.failure(
                    errorData("Download couldn't finish. Check your connection and try again."),
                )
            }
        } catch (_: Throwable) {
            Result.failure(errorData("Couldn't set up this pack. Tap download to try again."))
        }
    }

    private suspend fun downloadResumable(
        spec: SpeechModelSpec,
        part: File,
        onProgress: suspend (Int) -> Unit,
    ): Unit = withContext<Unit>(Dispatchers.IO) {
        if (part.exists() && part.length() > spec.sizeBytes) {
            part.delete()
        }
        if (part.exists() && part.length() == spec.sizeBytes) {
            return@withContext
        }

        var restarted = 0
        while (true) {
            currentCoroutineContext().ensureActive()
            val existing = if (part.exists()) part.length() else 0L
            val connection = (URL(spec.downloadUrl).openConnection() as HttpURLConnection).apply {
                connectTimeout = 15_000
                readTimeout = 30_000
                instanceFollowRedirects = true
                setRequestProperty("User-Agent", "CaptionStudio/1.0")
                setRequestProperty("Accept", "*/*")
                if (existing > 0L) {
                    setRequestProperty("Range", "bytes=$existing-")
                }
            }

            try {
                val code = connection.responseCode
                if (code == 416) {
                    part.delete()
                    if (++restarted > 2) throw IOException("Server rejected resume range")
                    continue
                }
                if (code != HttpURLConnection.HTTP_OK && code != HttpURLConnection.HTTP_PARTIAL) {
                    throw IOException("Unexpected HTTP $code")
                }

                val append = code == HttpURLConnection.HTTP_PARTIAL && existing > 0L
                if (!append && part.exists()) {
                    part.delete()
                }
                var downloaded = if (append) existing else 0L
                var lastPercent = -1
                var lastNotifyAt = 0L

                connection.inputStream.use { input ->
                    FileOutputStream(part, append).use { output ->
                        val buffer = ByteArray(64 * 1024)
                        while (true) {
                            currentCoroutineContext().ensureActive()
                            val read = input.read(buffer)
                            if (read < 0) break
                            output.write(buffer, 0, read)
                            downloaded += read
                            val percent = ((downloaded * 100L) / spec.sizeBytes.coerceAtLeast(1L))
                                .toInt()
                                .coerceIn(0, 99)
                            val now = System.currentTimeMillis()
                            if (percent != lastPercent && now - lastNotifyAt > 350L) {
                                lastPercent = percent
                                lastNotifyAt = now
                                onProgress(percent)
                            }
                        }
                    }
                }

                if (downloaded < spec.sizeBytes) {
                    throw IOException("Connection ended early")
                }
                onProgress(100)
                return@withContext
            } finally {
                connection.disconnect()
            }
        }
    }

    private fun install(spec: SpeechModelSpec, part: File, storage: ModelStorage) {
        val target = storage.modelDir(spec.id)
        target.deleteRecursively()
        target.parentFile?.mkdirs()

        when (spec.fileKind) {
            ModelFileKind.VOSK_ZIP -> {
                val staging = storage.stagingDir(spec.id)
                staging.deleteRecursively()
                staging.mkdirs()
                val extracted = File(staging, "extracted").apply { mkdirs() }
                unzipSafely(part, extracted)
                val root = ModelStorage.findVoskRoot(extracted)
                    ?: throw IOException("Pack layout not recognised")
                if (!root.renameTo(target)) {
                    root.copyRecursively(target, overwrite = true)
                }
                staging.deleteRecursively()
            }

            ModelFileKind.WHISPER_FILE -> {
                target.mkdirs()
                val modelFile = File(target, ModelStorage.WHISPER_FILE_NAME)
                if (!part.renameTo(modelFile)) {
                    part.copyTo(modelFile, overwrite = true)
                }
            }
        }

        storage.writeMarker(spec)
        if (storage.installedModelPath(spec) == null) {
            throw IOException("Pack install failed")
        }
    }

    private fun unzipSafely(zipFile: File, destination: File) {
        val root = destination.canonicalFile
        ZipInputStream(zipFile.inputStream().buffered()).use { zip ->
            while (true) {
                val entry = zip.nextEntry ?: break
                val outFile = File(destination, entry.name)
                val canonical = outFile.canonicalFile
                val inside = canonical == root ||
                    canonical.path.startsWith(root.path + File.separator)
                if (!inside) {
                    throw IOException("Unsafe archive entry")
                }
                if (entry.isDirectory) {
                    canonical.mkdirs()
                } else {
                    canonical.parentFile?.mkdirs()
                    FileOutputStream(canonical).use { output ->
                        zip.copyTo(output)
                    }
                }
                zip.closeEntry()
            }
        }
    }

    private fun sha256(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().buffered().use { input ->
            val buffer = ByteArray(64 * 1024)
            while (true) {
                val read = input.read(buffer)
                if (read < 0) break
                digest.update(buffer, 0, read)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val manager = applicationContext
                .getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            val channel = NotificationChannel(
                CHANNEL_ID,
                "Language pack downloads",
                NotificationManager.IMPORTANCE_LOW,
            ).apply {
                description = "Progress for offline caption packs"
                setShowBadge(false)
            }
            manager.createNotificationChannel(channel)
        }
    }

    private fun foregroundInfo(
        spec: SpeechModelSpec,
        percent: Int?,
        status: String,
    ): ForegroundInfo {
        val context = applicationContext
        val builder = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.stat_sys_download)
            .setContentTitle(spec.title)
            .setContentText(status)
            .setOnlyAlertOnce(true)
            .setOngoing(true)
            .setSilent(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
        val launchIntent = context.packageManager.getLaunchIntentForPackage(context.packageName)
        if (launchIntent != null) {
            builder.setContentIntent(
                PendingIntent.getActivity(
                    context,
                    0,
                    launchIntent,
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
                ),
            )
        }
        if (percent != null) {
            builder.setProgress(100, percent, false)
        } else {
            builder.setProgress(0, 0, true)
        }
        val serviceType = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
        } else {
            0
        }
        return ForegroundInfo(
            notificationIdFor(spec.id),
            builder.build(),
            serviceType,
        )
    }

    private fun progressData(phase: DownloadPhase, percent: Int?): Data = workDataOf(
        KEY_PHASE to phase.name,
        KEY_PROGRESS to (percent ?: -1),
    )

    companion object {
        const val KEY_MODEL_ID = "model_id"
        const val KEY_PHASE = "phase"
        const val KEY_PROGRESS = "progress"
        const val KEY_ERROR = "error"
        private const val CHANNEL_ID = "caption_pack_downloads"
        private const val MAX_NETWORK_ATTEMPTS = 3

        fun workName(modelId: String): String = "model_download_$modelId"

        private fun errorData(message: String): Data = workDataOf(KEY_ERROR to message)

        private fun notificationIdFor(modelId: String): Int =
            4100 + (modelId.hashCode() and 0x0FFF)
    }
}
