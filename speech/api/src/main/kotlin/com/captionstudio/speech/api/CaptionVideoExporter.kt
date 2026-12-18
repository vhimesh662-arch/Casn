package com.captionstudio.speech.api

import android.content.Context
import android.net.Uri
import android.os.Handler
import android.os.Looper
import androidx.media3.common.Effect
import androidx.media3.common.MediaItem
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.util.UnstableApi
import androidx.media3.effect.OverlayEffect
import androidx.media3.effect.TextureOverlay
import androidx.media3.transformer.Composition
import androidx.media3.transformer.EditedMediaItem
import androidx.media3.transformer.Effects
import androidx.media3.transformer.ExportException
import androidx.media3.transformer.ExportResult
import androidx.media3.transformer.ProgressHolder
import androidx.media3.transformer.Transformer
import com.captionstudio.core.model.CaptionDocument
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

internal sealed interface VideoExportOutcome {
    data class Success(val outputFile: File) : VideoExportOutcome
    data class Failure(val message: String) : VideoExportOutcome
    data object Cancelled : VideoExportOutcome
}

/**
 * Burns the final caption document into the original video with Media3
 * Transformer. The output keeps the source resolution, aspect ratio and audio
 * stream (transcoded only when needed), and is written to a temporary cache
 * file before being moved to filesDir/exports.
 *
 * All Transformer calls are marshalled to the main looper. The source video is
 * only read, never modified.
 */
@androidx.annotation.OptIn(UnstableApi::class)
internal class CaptionVideoExporter(
    private val appContext: Context,
    private val sourceUri: Uri,
    private val document: CaptionDocument,
    private val onProgress: (Int) -> Unit,
    private val onOutcome: (VideoExportOutcome) -> Unit,
) {
    private val mainHandler = Handler(Looper.getMainLooper())
    private var transformer: Transformer? = null
    private var tempFile: File? = null
    private var finalFile: File? = null
    private var finished = false
    private var cancelled = false
    private var lastProgress = -1
    private val progressHolder = ProgressHolder()

    private val progressRunnable = object : Runnable {
        override fun run() {
            if (finished || cancelled) return
            val active = transformer ?: return
            runCatching {
                val state = active.getProgress(progressHolder)
                if (state == Transformer.PROGRESS_STATE_AVAILABLE) {
                    val percent = progressHolder.progress.coerceIn(0, 99)
                    if (percent != lastProgress) {
                        lastProgress = percent
                        onProgress(percent)
                    }
                }
            }
            mainHandler.postDelayed(this, PROGRESS_INTERVAL_MS)
        }
    }

    fun start() {
        if (Looper.myLooper() == Looper.getMainLooper()) {
            startOnMain()
        } else {
            mainHandler.post { startOnMain() }
        }
    }

    fun cancel() {
        val block = {
            if (!finished && !cancelled) {
                cancelled = true
                mainHandler.removeCallbacks(progressRunnable)
                val active = transformer
                transformer = null
                if (active != null) {
                    runCatching { active.cancel() }
                }
                tempFile?.delete()
                tempFile = null
                finalFile = null
                finish(VideoExportOutcome.Cancelled)
            }
        }
        if (Looper.myLooper() == Looper.getMainLooper()) {
            block()
        } else {
            mainHandler.post(block)
        }
    }

    private fun startOnMain() {
        if (finished || cancelled) return
        val tempDir = VideoAudioCache.exportTempDir(appContext)
        val outputDir = File(appContext.filesDir, EXPORTS_DIR)
        if (!tempDir.isDirectory && !tempDir.mkdirs()) {
            finish(
                VideoExportOutcome.Failure(
                    "We couldn't prepare a place to save the captioned video. Please try again.",
                ),
            )
            return
        }
        if (!outputDir.isDirectory && !outputDir.mkdirs()) {
            finish(
                VideoExportOutcome.Failure(
                    "There isn't enough free space to save the captioned video. Free up some space and try again.",
                ),
            )
            return
        }
        val temp = File(tempDir, "export-${System.currentTimeMillis()}-${System.nanoTime()}.mp4")
        tempFile = temp
        finalFile = createFinalFile(outputDir)
        try {
            val overlay = CaptionBitmapOverlay(document.cues)
            val overlayEffect = OverlayEffect(listOf<TextureOverlay>(overlay))
            val effects = Effects(
                emptyList<AudioProcessor>(),
                listOf<Effect>(overlayEffect),
            )
            val mediaItem = MediaItem.Builder()
                .setUri(sourceUri)
                .build()
            val editedMediaItem = EditedMediaItem.Builder(mediaItem)
                .setEffects(effects)
                .build()
            val newTransformer = Transformer.Builder(appContext)
                .addListener(
                    object : Transformer.Listener {
                        override fun onCompleted(
                            composition: Composition,
                            exportResult: ExportResult,
                        ) {
                            handleCompleted()
                        }

                        override fun onError(
                            composition: Composition,
                            exportResult: ExportResult,
                            exportException: ExportException,
                        ) {
                            handleError(exportException, null)
                        }
                    },
                )
                .build()
            transformer = newTransformer
            newTransformer.start(editedMediaItem, temp.absolutePath)
            mainHandler.postDelayed(progressRunnable, PROGRESS_INTERVAL_MS)
        } catch (error: Throwable) {
            handleError(null, error)
        }
    }

    private fun handleCompleted() {
        if (finished || cancelled) return
        mainHandler.removeCallbacks(progressRunnable)
        transformer = null
        val temp = tempFile
        val destination = finalFile
        tempFile = null
        finalFile = null
        if (temp == null || destination == null || !temp.isFile || temp.length() <= 0L) {
            temp?.delete()
            finish(
                VideoExportOutcome.Failure(
                    "We couldn't save the captioned video. Your captions are safe; please try again.",
                ),
            )
            return
        }
        val moved = runCatching {
            destination.parentFile?.mkdirs()
            if (destination.exists()) destination.delete()
            temp.renameTo(destination)
        }.getOrDefault(false)
        val saved = if (moved && destination.isFile) {
            true
        } else {
            runCatching {
                temp.copyTo(destination, overwrite = true)
                temp.delete()
                destination.isFile && destination.length() > 0L
            }.getOrDefault(false)
        }
        if (!saved) {
            temp.delete()
            destination.delete()
            finish(
                VideoExportOutcome.Failure(
                    "There isn't enough free space to save the captioned video. Free up some space and try again.",
                ),
            )
            return
        }
        lastProgress = 100
        onProgress(100)
        finish(VideoExportOutcome.Success(destination))
    }

    private fun handleError(exportException: ExportException?, fallback: Throwable?) {
        if (finished || cancelled) return
        mainHandler.removeCallbacks(progressRunnable)
        transformer = null
        tempFile?.delete()
        tempFile = null
        finalFile = null
        finish(VideoExportOutcome.Failure(friendlyError(exportException, fallback)))
    }

    private fun finish(outcome: VideoExportOutcome) {
        if (finished) return
        finished = true
        mainHandler.removeCallbacks(progressRunnable)
        if (outcome is VideoExportOutcome.Failure) {
            tempFile?.delete()
            tempFile = null
            finalFile = null
        }
        onOutcome(outcome)
    }

    private fun friendlyError(
        exception: ExportException?,
        fallback: Throwable?,
    ): String {
        val details = buildString {
            var current: Throwable? = exception ?: fallback
            var depth = 0
            while (current != null && depth < 6) {
                append(current.message.orEmpty()).append(' ')
                current = current.cause
                depth += 1
            }
        }.lowercase(Locale.US)
        val code = exception?.errorCode
        return when {
            details.contains("no space") ||
                details.contains("enospc") ||
                details.contains("disk full") ||
                details.contains("insufficient storage") ->
                "There isn't enough free space to save the captioned video. Free up some space and try again."

            code == ExportException.ERROR_CODE_IO_FILE_NOT_FOUND ||
                code == ExportException.ERROR_CODE_IO_NO_PERMISSION ||
                code == ExportException.ERROR_CODE_IO_UNSPECIFIED ||
                code == ExportException.ERROR_CODE_IO_READ_POSITION_OUT_OF_RANGE ->
                "We couldn't read this video anymore. Please pick it again."

            code == ExportException.ERROR_CODE_DECODING_FORMAT_UNSUPPORTED ||
                code == ExportException.ERROR_CODE_ENCODING_FORMAT_UNSUPPORTED ||
                code == ExportException.ERROR_CODE_DECODER_INIT_FAILED ||
                code == ExportException.ERROR_CODE_ENCODER_INIT_FAILED ||
                code == ExportException.ERROR_CODE_DECODING_FAILED ||
                code == ExportException.ERROR_CODE_ENCODING_FAILED ->
                "This video can't be saved with captions on this phone. Your captions are safe; you can share the SRT file instead."

            else ->
                "We couldn't save the captioned video. Your captions are safe; please try again or share the SRT file."
        }
    }

    private fun createFinalFile(outputDir: File): File {
        val base = sanitizeName(document.title)
        val stamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
        var candidate = File(outputDir, "captioned_${base}_$stamp.mp4")
        var counter = 2
        while (candidate.exists()) {
            candidate = File(outputDir, "captioned_${base}_${stamp}_$counter.mp4")
            counter += 1
        }
        return candidate
    }

    private fun sanitizeName(name: String): String {
        val withoutExtension = name.substringBeforeLast('.', name).trim()
        val cleaned = withoutExtension
            .replace(Regex("[^A-Za-z0-9._-]+"), "_")
            .trim('_', '.', '-')
            .take(40)
        return cleaned.ifBlank { "video" }
    }

    companion object {
        const val EXPORTS_DIR = "exports"
        private const val PROGRESS_INTERVAL_MS = 400L
    }
}
