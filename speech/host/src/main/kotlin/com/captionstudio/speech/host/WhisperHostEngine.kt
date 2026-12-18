package com.captionstudio.speech.host

import android.content.Context
import android.os.Handler
import com.captionstudio.core.model.CaptionLanguage
import com.captionstudio.core.model.RecognizedSegment
import com.captionstudio.speech.api.SpeechAudio
import com.captionstudio.speech.api.SpeechMode
import org.json.JSONArray
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import kotlin.math.sqrt

/**
 * Studio Accuracy engine backed by whisper.cpp via JNI.
 *
 * File mode streams incoming PCM to a temporary file and transcribes it in
 * 25-second windows on a worker thread. Live mode transcribes 5-second chunks
 * while audio keeps arriving. Cancel can interrupt between windows and always
 * releases the native context.
 */
internal class WhisperHostEngine(
    private val context: Context,
    private val modelPath: String,
    private val language: CaptionLanguage,
    private val mode: String,
    private val callbacks: HostCallbacks,
    private val hostHandler: Handler,
) : HostEngine {

    private val lock = Any()
    private val liveMode = mode == SpeechMode.LIVE

    @Volatile
    private var cancelled = false

    private var workerRunning = false
    private var contextPtr = 0L
    private var failureMessage: String? = null
    private var tempFile: File? = null
    private var fileOutput: FileOutputStream? = null
    private var pendingLive = ByteArrayOutputStream()
    private var liveOffsetMs = 0L

    override fun start() {
        val modelFile = File(modelPath)
        if (!modelFile.isFile || modelFile.length() <= 0L) {
            callbacks.onError(
                "The Studio Accuracy pack isn't ready. Download it from Language packs and try again.",
            )
            return
        }
        try {
            val pointer = WhisperNative.nativeInit(modelPath)
            if (pointer == 0L) {
                callbacks.onError(
                    "The Studio Accuracy pack couldn't be loaded. Remove it and download it again from Language packs.",
                )
                return
            }
            var freeImmediately = false
            synchronized(lock) {
                if (cancelled) {
                    freeImmediately = true
                } else {
                    contextPtr = pointer
                    if (!liveMode) {
                        val file = File(context.cacheDir, "whisper_${System.nanoTime()}.pcm")
                        tempFile = file
                        fileOutput = FileOutputStream(file)
                    }
                }
            }
            if (freeImmediately) {
                runCatching { WhisperNative.nativeFree(pointer) }
                return
            }
            callbacks.onStarted()
        } catch (_: UnsatisfiedLinkError) {
            runCatching { cancel() }
            callbacks.onError(
                "Studio Accuracy isn't available in this build. Choose Lite Offline instead.",
            )
        } catch (_: Throwable) {
            runCatching { cancel() }
            callbacks.onError(
                "Studio Accuracy couldn't start on this phone. Try Lite Offline instead.",
            )
        }
    }

    override fun feed(pcm: ByteArray) {
        if (cancelled || pcm.isEmpty()) return
        if (liveMode) {
            feedLive(pcm)
        } else {
            feedFile(pcm)
        }
    }

    private fun feedFile(pcm: ByteArray) {
        val output = synchronized(lock) {
            if (cancelled || contextPtr == 0L) null else fileOutput
        } ?: return
        try {
            synchronized(lock) {
                if (cancelled) return
                output.write(pcm)
            }
        } catch (_: Throwable) {
            failImmediately("We couldn't prepare this audio for captions. Please try again.")
        }
    }

    private fun feedLive(pcm: ByteArray) {
        var startWorker = false
        synchronized(lock) {
            if (cancelled || contextPtr == 0L || failureMessage != null) return
            pendingLive.write(pcm)
            if (!workerRunning && pendingLive.size() >= LIVE_CHUNK_BYTES) {
                workerRunning = true
                startWorker = true
            }
        }
        if (startWorker) {
            startLiveWorker()
        }
    }

    override fun finish() {
        if (liveMode) {
            cancel()
            return
        }
        val fileToProcess: File
        synchronized(lock) {
            if (cancelled || workerRunning) return
            runCatching { fileOutput?.flush() }
            runCatching { fileOutput?.close() }
            fileOutput = null
            val file = tempFile ?: return
            fileToProcess = file
            workerRunning = true
        }
        try {
            Thread({ transcribeFileWorker(fileToProcess) }, "whisper-file").start()
        } catch (_: Throwable) {
            synchronized(lock) { workerRunning = false }
            failImmediately("Studio Accuracy couldn't start on this phone. Try Lite Offline instead.")
        }
    }

    override fun cancel() {
        var freePointer = 0L
        var fileToDelete: File? = null
        synchronized(lock) {
            cancelled = true
            runCatching { fileOutput?.close() }
            fileOutput = null
            if (!workerRunning) {
                freePointer = contextPtr
                contextPtr = 0L
                fileToDelete = tempFile
                tempFile = null
            }
        }
        if (freePointer != 0L) {
            runCatching { WhisperNative.nativeFree(freePointer) }
        }
        runCatching { fileToDelete?.delete() }
    }

    private fun failImmediately(message: String) {
        cancelled = true
        var freePointer = 0L
        var fileToDelete: File? = null
        synchronized(lock) {
            runCatching { fileOutput?.close() }
            fileOutput = null
            if (!workerRunning) {
                freePointer = contextPtr
                contextPtr = 0L
                fileToDelete = tempFile
                tempFile = null
            }
        }
        if (freePointer != 0L) {
            runCatching { WhisperNative.nativeFree(freePointer) }
        }
        runCatching { fileToDelete?.delete() }
        hostHandler.post { callbacks.onError(message) }
    }

    private fun transcribeFileWorker(file: File) {
        var errorMessage: String? = null
        val pointer = synchronized(lock) { if (cancelled) 0L else contextPtr }
        try {
            if (pointer == 0L) throw IllegalStateException("Engine was released")
            FileInputStream(file).use { input ->
                val buffer = ByteArray(FILE_CHUNK_BYTES)
                val totalBytes = file.length().coerceAtLeast(1L)
                var processedBytes = 0L
                var offsetMs = 0L
                while (!cancelled) {
                    val read = readChunk(input, buffer)
                    if (read <= 0) break
                    processedBytes += read.toLong()
                    val bytes = if (read == buffer.size) buffer else buffer.copyOf(read)
                    val durationMs = durationMs(bytes)
                    if (durationMs >= 200L && !isSilent(bytes)) {
                        val segments = transcribeChunk(pointer, bytes)
                        if (segments == null) {
                            errorMessage =
                                "Studio Accuracy ran into a problem on this phone. Try Lite Offline instead."
                            break
                        }
                        if (segments.isNotEmpty()) {
                            val shifted = shiftSegments(segments, offsetMs)
                            val text = shifted.joinToString(" ") { it.text }
                            hostHandler.post {
                                if (!cancelled) {
                                    callbacks.onFinal(text, segments = shifted)
                                }
                            }
                        }
                    }
                    offsetMs += durationMs
                    if (!cancelled) {
                        val percent = 85 + (
                            (processedBytes * 14L) / totalBytes
                            ).toInt().coerceIn(0, 14)
                        hostHandler.post {
                            if (!cancelled) callbacks.onProgress(percent)
                        }
                    }
                }
            }
        } catch (_: Throwable) {
            if (!cancelled) {
                errorMessage =
                    "Studio Accuracy ran into a problem on this phone. Try Lite Offline instead."
            }
        } finally {
            var freePointer = 0L
            var fileToDelete: File? = null
            synchronized(lock) {
                workerRunning = false
                freePointer = contextPtr
                contextPtr = 0L
                fileToDelete = tempFile
                tempFile = null
            }
            if (freePointer != 0L) {
                runCatching { WhisperNative.nativeFree(freePointer) }
            }
            runCatching { fileToDelete?.delete() }
            if (!cancelled) {
                val message = errorMessage
                hostHandler.post {
                    if (!cancelled) {
                        if (message != null) {
                            callbacks.onError(message)
                        } else {
                            callbacks.onDone()
                        }
                    }
                }
            }
        }
    }

    private fun startLiveWorker() {
        try {
            Thread({
                liveWorkerLoop()
            }, "whisper-live").start()
        } catch (_: Throwable) {
            failImmediately("Studio Accuracy couldn't start on this phone. Try Lite Offline instead.")
        }
    }

    private fun liveWorkerLoop() {
        var errorMessage: String? = null
        try {
            while (!cancelled) {
                val chunk: LiveChunk = synchronized(lock) {
                    if (cancelled || failureMessage != null) {
                        null
                    } else if (pendingLive.size() >= LIVE_CHUNK_BYTES) {
                        val bytes = drainPendingLocked()
                        val offset = liveOffsetMs
                        liveOffsetMs += durationMs(bytes)
                        LiveChunk(bytes, offset)
                    } else {
                        workerRunning = false
                        null
                    }
                } ?: break

                val pointer = synchronized(lock) {
                    if (cancelled) 0L else contextPtr
                }
                if (pointer == 0L) break

                if (!isSilent(chunk.bytes)) {
                    val segments = transcribeChunk(pointer, chunk.bytes)
                    if (segments == null) {
                        errorMessage =
                            "Studio Accuracy ran into a problem on this phone. Try Lite Offline instead."
                        synchronized(lock) { failureMessage = errorMessage }
                        break
                    }
                    if (segments.isNotEmpty()) {
                        val shifted = shiftSegments(segments, chunk.offsetMs)
                        val text = shifted.joinToString(" ") { it.text }
                        hostHandler.post {
                            if (!cancelled) {
                                callbacks.onFinal(text, segments = shifted)
                            }
                        }
                    }
                }
            }
        } catch (_: Throwable) {
            if (!cancelled) {
                errorMessage =
                    "Studio Accuracy ran into a problem on this phone. Try Lite Offline instead."
                synchronized(lock) { failureMessage = errorMessage }
            }
        } finally {
            var freePointer = 0L
            synchronized(lock) {
                workerRunning = false
                if (cancelled || failureMessage != null) {
                    freePointer = contextPtr
                    contextPtr = 0L
                }
            }
            if (freePointer != 0L) {
                runCatching { WhisperNative.nativeFree(freePointer) }
            }
            val message = synchronized(lock) {
                if (cancelled) null else failureMessage
            }
            if (message != null) {
                hostHandler.post {
                    callbacks.onError(message)
                }
            }
        }
    }

    private fun drainPendingLocked(): ByteArray {
        val bytes = pendingLive.toByteArray()
        pendingLive = ByteArrayOutputStream()
        return bytes
    }

    private fun transcribeChunk(pointer: Long, pcm: ByteArray): List<RecognizedSegment>? {
        val sampleCount = pcm.size / 2
        if (sampleCount <= 0) return emptyList()
        val floats = FloatArray(sampleCount)
        var byteIndex = 0
        for (index in 0 until sampleCount) {
            val lo = pcm[byteIndex].toInt() and 0xFF
            val hi = pcm[byteIndex + 1].toInt() shl 8
            floats[index] = (lo or hi).toShort() / 32768f
            byteIndex += 2
        }
        val json = try {
            WhisperNative.nativeTranscribe(pointer, floats, languageTag(language))
        } catch (_: Throwable) {
            null
        } ?: return null
        return parseSegments(json)
    }

    private fun parseSegments(json: String): List<RecognizedSegment>? {
        return try {
            val array = JSONArray(json)
            val segments = ArrayList<RecognizedSegment>(array.length())
            for (index in 0 until array.length()) {
                val item = array.optJSONObject(index) ?: continue
                val text = item.optString("t").trim()
                if (text.isEmpty()) continue
                val start = item.optLong("s", 0L).coerceAtLeast(0L)
                val end = item.optLong("e", start).coerceAtLeast(start)
                segments += RecognizedSegment(text, start, end)
            }
            segments
        } catch (_: Throwable) {
            null
        }
    }

    private fun shiftSegments(
        segments: List<RecognizedSegment>,
        offsetMs: Long,
    ): List<RecognizedSegment> = segments.map { segment ->
        segment.copy(
            startMs = segment.startMs + offsetMs,
            endMs = segment.endMs + offsetMs,
        )
    }

    private fun readChunk(input: FileInputStream, buffer: ByteArray): Int {
        var total = 0
        while (total < buffer.size) {
            val read = input.read(buffer, total, buffer.size - total)
            if (read < 0) break
            total += read
        }
        return total
    }

    private fun durationMs(bytes: ByteArray): Long =
        (bytes.size.toLong() * 1000L) / SpeechAudio.BYTES_PER_SECOND

    private fun isSilent(pcm: ByteArray): Boolean {
        if (pcm.size < 2) return true
        var sumSquares = 0.0
        var count = 0
        var index = 0
        while (index + 1 < pcm.size) {
            val lo = pcm[index].toInt() and 0xFF
            val hi = pcm[index + 1].toInt() shl 8
            val sample = (lo or hi).toShort().toDouble()
            sumSquares += sample * sample
            count += 1
            index += 2
        }
        if (count == 0) return true
        return sqrt(sumSquares / count) < 120.0
    }

    private class LiveChunk(
        val bytes: ByteArray,
        val offsetMs: Long,
    )

    companion object {
        private const val FILE_CHUNK_BYTES = 25 * SpeechAudio.BYTES_PER_SECOND
        private const val LIVE_CHUNK_BYTES = 5 * SpeechAudio.BYTES_PER_SECOND
    }
}
