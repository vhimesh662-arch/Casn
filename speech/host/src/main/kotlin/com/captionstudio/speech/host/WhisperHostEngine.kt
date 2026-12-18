package com.captionstudio.speech.host

import android.content.Context
import com.captionstudio.core.model.CaptionLanguage
import com.captionstudio.core.model.RecognizedSegment
import com.captionstudio.core.model.RecognizedWord
import com.captionstudio.speech.api.SpeechAudio
import com.captionstudio.speech.api.SpeechMode
import org.json.JSONArray
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileInputStream
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.sqrt

/**
 * Studio Accuracy engine backed by whisper.cpp via JNI.
 *
 * File mode reads the shared decoded PCM cache on a worker thread in
 * 25-second windows and emits timed words and segments. Live mode transcribes
 * 5-second chunks while audio keeps arriving. The native context is always
 * freed before the host release barrier completes.
 */
internal class WhisperHostEngine(
    @Suppress("unused")
    private val context: Context,
    private val modelPath: String,
    private val language: CaptionLanguage,
    private val mode: String,
    private val callbacks: HostCallbacks,
    private val audioPath: String? = null,
) : HostEngine {

    private val lock = Any()
    private val liveMode = mode == SpeechMode.LIVE
    private val releaseRequested = AtomicBoolean(false)

    @Volatile
    private var cancelled = false

    private var workerRunning = false
    private var contextPtr = 0L
    private var releaseCallback: (() -> Unit)? = null
    private var failureMessage: String? = null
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
        val audioFile: File? = if (liveMode) {
            null
        } else {
            val file = audioPath?.let { File(it) }
            if (file == null || !file.isFile) {
                callbacks.onError("We couldn't read the audio from this video. Please try again.")
                return
            }
            file
        }

        val pointer = try {
            WhisperNative.nativeInit(modelPath)
        } catch (_: UnsatisfiedLinkError) {
            callbacks.onError(
                "Studio Accuracy isn't available in this build. Choose Lite Offline instead.",
            )
            return
        } catch (_: Throwable) {
            callbacks.onError(
                "Studio Accuracy couldn't start on this phone. Try Lite Offline instead.",
            )
            return
        }
        if (pointer == 0L) {
            callbacks.onError(
                "The Studio Accuracy pack couldn't be loaded. Remove it and download it again from Language packs.",
            )
            return
        }

        var startFileThread = false
        synchronized(lock) {
            if (cancelled) {
                runCatching { WhisperNative.nativeFree(pointer) }
                return
            }
            contextPtr = pointer
            if (audioFile != null) {
                workerRunning = true
                startFileThread = true
            }
        }
        callbacks.onStarted()
        if (startFileThread && audioFile != null) {
            try {
                Thread({ transcribeFileWorker(audioFile) }, "whisper-file").start()
            } catch (_: Throwable) {
                var releaseCb: (() -> Unit)? = null
                synchronized(lock) {
                    workerRunning = false
                    releaseContextLocked()
                    releaseCb = releaseCallback
                    releaseCallback = null
                }
                val callback = releaseCb
                if (callback != null) {
                    callback.invoke()
                } else {
                    callbacks.onError(
                        "Studio Accuracy couldn't start on this phone. Try Lite Offline instead.",
                    )
                }
            }
        }
    }

    override fun feed(pcm: ByteArray) {
        if (!liveMode || cancelled || pcm.isEmpty()) return
        var startWorker = false
        synchronized(lock) {
            if (cancelled || failureMessage != null || contextPtr == 0L) return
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
        if (!liveMode || cancelled) return
        callbacks.onDone()
    }

    override fun release(onReleased: () -> Unit) {
        if (!releaseRequested.compareAndSet(false, true)) return
        cancelled = true
        var callbackNow = false
        synchronized(lock) {
            if (workerRunning) {
                releaseCallback = onReleased
            } else {
                releaseContextLocked()
                callbackNow = true
            }
        }
        if (callbackNow) onReleased()
    }

    private fun startLiveWorker() {
        try {
            Thread({ runLiveWorker() }, "whisper-live").start()
        } catch (_: Throwable) {
            var releaseCb: (() -> Unit)? = null
            var notifyError: String? = null
            synchronized(lock) {
                workerRunning = false
                releaseContextLocked()
                releaseCb = releaseCallback
                releaseCallback = null
                if (!cancelled) {
                    failureMessage =
                        "Studio Accuracy couldn't start on this phone. Try Lite Offline instead."
                    notifyError = failureMessage
                }
            }
            val callback = releaseCb
            if (callback != null) {
                callback.invoke()
            } else {
                val error = notifyError
                if (error != null) callbacks.onError(error)
            }
        }
    }

    private fun runLiveWorker() {
        var errorMessage: String? = null
        try {
            while (true) {
                val chunk: LiveChunk? = synchronized(lock) {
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
                }
                if (chunk == null) break
                if (cancelled) break
                val pointer = synchronized(lock) { if (cancelled) 0L else contextPtr }
                if (pointer == 0L) break

                if (!isSilent(chunk.bytes)) {
                    val result = transcribeChunk(pointer, chunk.bytes)
                    if (result == null) {
                        errorMessage =
                            "Studio Accuracy ran into a problem on this phone. Try Lite Offline instead."
                        synchronized(lock) { failureMessage = errorMessage }
                        break
                    }
                    if (result.segments.isNotEmpty() || result.words.isNotEmpty()) {
                        val shiftedSegments = shiftSegments(result.segments, chunk.offsetMs)
                        val shiftedWords = shiftWords(result.words, chunk.offsetMs)
                        if (!cancelled) {
                            callbacks.onFinal(
                                text = joinText(shiftedSegments, shiftedWords),
                                words = shiftedWords,
                                segments = shiftedSegments,
                            )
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
            var releaseCb: (() -> Unit)? = null
            var notifyError: String? = null
            synchronized(lock) {
                workerRunning = false
                if (cancelled || failureMessage != null) {
                    releaseContextLocked()
                }
                releaseCb = releaseCallback
                releaseCallback = null
                if (!cancelled) {
                    notifyError = failureMessage
                }
            }
            val callback = releaseCb
            if (callback != null) {
                callback.invoke()
            } else {
                val error = notifyError
                if (error != null) callbacks.onError(error)
            }
        }
    }

    private fun transcribeFileWorker(file: File) {
        var errorMessage: String? = null
        val totalBytes = file.length().coerceAtLeast(1L)
        try {
            FileInputStream(file).use { input ->
                val buffer = ByteArray(FILE_CHUNK_BYTES)
                var processedBytes = 0L
                var offsetMs = 0L
                var lastPercent = -1
                while (!cancelled) {
                    val read = readChunk(input, buffer)
                    if (read <= 0) break
                    processedBytes += read.toLong()
                    val bytes = if (read == buffer.size) buffer else buffer.copyOf(read)
                    val durationMs = durationMs(bytes)
                    if (durationMs >= 200L && !isSilent(bytes)) {
                        val pointer = synchronized(lock) { if (cancelled) 0L else contextPtr }
                        if (pointer == 0L) break
                        val result = transcribeChunk(pointer, bytes)
                        if (result == null) {
                            if (!cancelled) {
                                errorMessage =
                                    "Studio Accuracy ran into a problem on this phone. Try Lite Offline instead."
                            }
                            break
                        }
                        if (result.segments.isNotEmpty() || result.words.isNotEmpty()) {
                            val shiftedSegments = shiftSegments(result.segments, offsetMs)
                            val shiftedWords = shiftWords(result.words, offsetMs)
                            if (!cancelled) {
                                callbacks.onFinal(
                                    text = joinText(shiftedSegments, shiftedWords),
                                    words = shiftedWords,
                                    segments = shiftedSegments,
                                )
                            }
                        }
                    }
                    offsetMs += durationMs
                    if (cancelled) break
                    val percent = ((processedBytes * 100L) / totalBytes)
                        .toInt()
                        .coerceIn(0, 100)
                    if (percent != lastPercent) {
                        lastPercent = percent
                        callbacks.onProgress(percent)
                    }
                }
            }
        } catch (_: Throwable) {
            if (!cancelled) {
                errorMessage =
                    "Studio Accuracy ran into a problem on this phone. Try Lite Offline instead."
            }
        } finally {
            var releaseCb: (() -> Unit)? = null
            var notifyError: String? = null
            var notifyDone = false
            synchronized(lock) {
                workerRunning = false
                releaseContextLocked()
                releaseCb = releaseCallback
                releaseCallback = null
                if (!cancelled) {
                    if (errorMessage != null) {
                        notifyError = errorMessage
                    } else {
                        notifyDone = true
                    }
                }
            }
            val callback = releaseCb
            if (callback != null) {
                callback.invoke()
            } else {
                val error = notifyError
                if (error != null) {
                    callbacks.onError(error)
                } else if (notifyDone) {
                    callbacks.onDone()
                }
            }
        }
    }

    private fun transcribeChunk(pointer: Long, pcm: ByteArray): WhisperChunkResult? {
        val sampleCount = pcm.size / 2
        if (sampleCount <= 0) return WhisperChunkResult(emptyList(), emptyList())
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
        return parseResult(json)
    }

    private fun parseResult(json: String): WhisperChunkResult? {
        return try {
            val array = JSONArray(json)
            val segments = ArrayList<RecognizedSegment>(array.length())
            val words = ArrayList<RecognizedWord>()
            for (index in 0 until array.length()) {
                val item = array.optJSONObject(index) ?: continue
                val rawText = item.optString("t").trim()
                val start = item.optLong("s", 0L).coerceAtLeast(0L)
                val end = item.optLong("e", start).coerceAtLeast(start)
                if (rawText.isNotEmpty()) {
                    segments += RecognizedSegment(rawText, start, end)
                }
                val wordsArray = item.optJSONArray("words")
                var parsedWords = 0
                if (wordsArray != null) {
                    for (wordIndex in 0 until wordsArray.length()) {
                        val wordObject = wordsArray.optJSONObject(wordIndex) ?: continue
                        val text = wordObject.optString("w").trim()
                        if (text.isEmpty()) continue
                        val wordStart = wordObject.optLong("s", start).coerceAtLeast(0L)
                        val wordEnd = wordObject.optLong("e", wordStart).coerceAtLeast(wordStart)
                        val confidence = wordObject.optDouble("c", 0.8)
                            .toFloat()
                            .coerceIn(0f, 1f)
                        words += RecognizedWord(text, wordStart, wordEnd, confidence)
                        parsedWords += 1
                    }
                }
                if (parsedWords == 0 && rawText.isNotEmpty()) {
                    words += fallbackWords(rawText, start, end)
                }
            }
            WhisperChunkResult(segments, words)
        } catch (_: Throwable) {
            null
        }
    }

    private fun fallbackWords(text: String, startMs: Long, endMs: Long): List<RecognizedWord> {
        val tokens = text.split(Regex("\\s+")).filter { it.isNotBlank() }
        if (tokens.isEmpty()) return emptyList()
        val start = startMs.coerceAtLeast(0L)
        val span = (endMs - start).coerceAtLeast(tokens.size * 60L)
        val perWord = (span / tokens.size).coerceAtLeast(1L)
        return tokens.mapIndexed { index, token ->
            val wordStart = start + index * perWord
            val wordEnd = start + (index + 1) * perWord
            RecognizedWord(token, wordStart, wordEnd, 0.7f)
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

    private fun shiftWords(
        words: List<RecognizedWord>,
        offsetMs: Long,
    ): List<RecognizedWord> = words.map { word ->
        word.copy(
            startMs = word.startMs + offsetMs,
            endMs = word.endMs + offsetMs,
        )
    }

    private fun joinText(
        segments: List<RecognizedSegment>,
        words: List<RecognizedWord>,
    ): String = segments.joinToString(" ") { it.text }.trim().ifEmpty {
        words.joinToString(" ") { it.word }
    }

    private fun drainPendingLocked(): ByteArray {
        val bytes = pendingLive.toByteArray()
        pendingLive = ByteArrayOutputStream()
        return bytes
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

    private fun releaseContextLocked() {
        val pointer = contextPtr
        contextPtr = 0L
        if (pointer != 0L) {
            runCatching { WhisperNative.nativeFree(pointer) }
        }
    }

    private class LiveChunk(
        val bytes: ByteArray,
        val offsetMs: Long,
    )

    private class WhisperChunkResult(
        val segments: List<RecognizedSegment>,
        val words: List<RecognizedWord>,
    )

    companion object {
        private const val FILE_CHUNK_BYTES = 25 * SpeechAudio.BYTES_PER_SECOND
        private const val LIVE_CHUNK_BYTES = 5 * SpeechAudio.BYTES_PER_SECOND
    }
}
