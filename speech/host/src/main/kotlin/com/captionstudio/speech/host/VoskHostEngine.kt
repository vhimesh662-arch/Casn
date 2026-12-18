package com.captionstudio.speech.host

import com.captionstudio.core.model.RecognizedWord
import com.captionstudio.speech.api.SpeechAudio
import com.captionstudio.speech.api.SpeechMode
import org.json.JSONObject
import org.vosk.Model
import org.vosk.Recognizer
import java.io.File
import java.io.FileInputStream
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Lite Offline engine backed by Vosk. Live mode consumes PCM chunks fed by
 * the app process. File mode reads the shared decoded PCM cache on a worker
 * thread, reports progress/finals, closes the model and recognizer before
 * signalling completion, and always releases them before the host barrier.
 */
internal class VoskHostEngine(
    private val modelPath: String,
    private val mode: String,
    private val callbacks: HostCallbacks,
    private val audioPath: String? = null,
) : HostEngine {

    private val lock = Any()
    private val releaseRequested = AtomicBoolean(false)
    private val fileMode = mode == SpeechMode.FILE

    @Volatile
    private var stopped = false

    private var workerRunning = false
    private var releaseCallback: (() -> Unit)? = null
    private var model: Model? = null
    private var recognizer: Recognizer? = null
    private var finishRequested = false
    private var totalBytes = 0L
    private var lastWordEndMs = 0L
    private var lastPartialAt = 0L
    private var lastPartialText = ""

    override fun start() {
        val directory = File(modelPath)
        if (!directory.isDirectory) {
            callbacks.onError(
                "This language pack couldn't be loaded. Remove it and download it again from Language packs.",
            )
            return
        }
        val audioFile: File? = if (fileMode) {
            val file = audioPath?.let { File(it) }
            if (file == null || !file.isFile) {
                callbacks.onError("We couldn't read the audio from this video. Please try again.")
                return
            }
            file
        } else {
            null
        }

        val loadedModel = try {
            Model(modelPath)
        } catch (_: Throwable) {
            callbacks.onError(
                "This language pack couldn't be loaded. Remove it and download it again from Language packs.",
            )
            return
        }
        val loadedRecognizer = try {
            Recognizer(loadedModel, SpeechAudio.SAMPLE_RATE.toFloat()).also { it.setWords(true) }
        } catch (_: Throwable) {
            runCatching { loadedModel.close() }
            callbacks.onError(
                "This language pack couldn't be loaded. Remove it and download it again from Language packs.",
            )
            return
        }

        var startWorker = false
        synchronized(lock) {
            if (stopped) {
                runCatching { loadedRecognizer.close() }
                runCatching { loadedModel.close() }
                return
            }
            model = loadedModel
            recognizer = loadedRecognizer
            if (audioFile != null) {
                totalBytes = audioFile.length()
                workerRunning = true
                startWorker = true
            }
        }
        callbacks.onStarted()

        if (startWorker && audioFile != null) {
            try {
                Thread({ fileWorker(audioFile) }, "vosk-file").start()
            } catch (_: Throwable) {
                synchronized(lock) {
                    workerRunning = false
                    closeLocked()
                    stopped = true
                }
                callbacks.onError("Couldn't recognise speech from this audio. Please try again.")
            }
        }
    }

    override fun feed(pcm: ByteArray) {
        if (fileMode) return
        var failure: String? = null
        var partial: String? = null
        var finalText: String? = null
        var finalWords: List<RecognizedWord> = emptyList()

        synchronized(lock) {
            if (stopped || finishRequested) return
            val active = recognizer ?: return
            totalBytes += pcm.size.toLong()
            try {
                val endpoint = active.acceptWaveForm(pcm, pcm.size)
                if (endpoint) {
                    val parsed = parseResult(active.result)
                    finalText = parsed.first
                    finalWords = parsed.second
                    lastPartialText = ""
                } else {
                    val now = System.currentTimeMillis()
                    if (now - lastPartialAt >= 150L) {
                        val text = parsePartial(active.partialResult)
                        if (text.isNotEmpty() && text != lastPartialText) {
                            lastPartialAt = now
                            lastPartialText = text
                            partial = text
                        }
                    }
                }
            } catch (_: Throwable) {
                failure = "Couldn't recognise speech from this audio. Please try again."
                stopped = true
            }
        }

        if (failure != null) {
            callbacks.onError(failure!!)
            return
        }
        if (finalText != null || finalWords.isNotEmpty()) {
            emitFinal(finalText.orEmpty(), finalWords)
        }
        partial?.let { callbacks.onPartial(it) }
    }

    override fun finish() {
        if (fileMode) return
        var finalText: String? = null
        var finalWords: List<RecognizedWord> = emptyList()
        synchronized(lock) {
            if (stopped || finishRequested) return
            finishRequested = true
            val active = recognizer
            if (active != null) {
                runCatching { parseResult(active.finalResult) }.getOrNull()?.let { parsed ->
                    finalText = parsed.first
                    finalWords = parsed.second
                }
            }
        }
        if (finalText != null || finalWords.isNotEmpty()) {
            emitFinal(finalText.orEmpty(), finalWords)
        }
        callbacks.onDone()
    }

    override fun release(onReleased: () -> Unit) {
        if (!releaseRequested.compareAndSet(false, true)) return
        stopped = true
        var callbackNow = false
        synchronized(lock) {
            stopped = true
            if (workerRunning) {
                releaseCallback = onReleased
            } else {
                closeLocked()
                callbackNow = true
            }
        }
        if (callbackNow) onReleased()
    }

    private fun fileWorker(file: File) {
        var errorMessage: String? = null
        val totalFileBytes = file.length().coerceAtLeast(1L)
        try {
            FileInputStream(file).use { input ->
                val buffer = ByteArray(CHUNK_BYTES)
                var processed = 0L
                var lastPercent = -1
                while (!stopped) {
                    val read = readChunk(input, buffer)
                    if (read <= 0) break
                    processed += read.toLong()
                    val chunk = if (read == buffer.size) buffer else buffer.copyOf(read)

                    var failed = false
                    var endpointText: String? = null
                    var endpointWords: List<RecognizedWord> = emptyList()
                    var percentToReport = -1

                    synchronized(lock) {
                        if (stopped) return@synchronized
                        val active = recognizer
                        if (active == null) {
                            failed = true
                            errorMessage = "Couldn't recognise speech from this audio. Please try again."
                        } else {
                            try {
                                if (active.acceptWaveForm(chunk, chunk.size)) {
                                    val parsed = parseResult(active.result)
                                    endpointText = parsed.first
                                    endpointWords = parsed.second
                                    lastPartialText = ""
                                }
                                val percent = ((processed * 100L) / totalFileBytes)
                                    .toInt()
                                    .coerceIn(0, 100)
                                if (percent != lastPercent) {
                                    lastPercent = percent
                                    percentToReport = percent
                                }
                            } catch (_: Throwable) {
                                failed = true
                                errorMessage =
                                    "Couldn't recognise speech from this audio. Please try again."
                            }
                        }
                    }

                    if (failed) break
                    if (endpointText != null || endpointWords.isNotEmpty()) {
                        emitFinal(endpointText.orEmpty(), endpointWords)
                    }
                    if (percentToReport >= 0) callbacks.onProgress(percentToReport)
                    if (stopped) break
                }

                if (!stopped && errorMessage == null) {
                    var finalText: String? = null
                    var finalWords: List<RecognizedWord> = emptyList()
                    synchronized(lock) {
                        val active = recognizer
                        if (active != null) {
                            runCatching { parseResult(active.finalResult) }.getOrNull()?.let { parsed ->
                                finalText = parsed.first
                                finalWords = parsed.second
                            }
                        }
                    }
                    if (finalText != null || finalWords.isNotEmpty()) {
                        emitFinal(finalText.orEmpty(), finalWords)
                    }
                }
            }
        } catch (_: Throwable) {
            if (!stopped) {
                errorMessage = "Couldn't recognise speech from this audio. Please try again."
            }
        } finally {
            var releaseCb: (() -> Unit)? = null
            var notifyError: String? = null
            var notifyDone = false
            synchronized(lock) {
                workerRunning = false
                closeLocked()
                releaseCb = releaseCallback
                releaseCallback = null
                if (!stopped) {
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

    private fun emitFinal(text: String, words: List<RecognizedWord>) {
        val trimmedText = text.trim()
        val finalWords = if (words.isNotEmpty()) {
            words
        } else if (trimmedText.isNotEmpty()) {
            val endMs = maxOf(audioDurationMs(), lastWordEndMs)
            val startMs = maxOf(0L, endMs - 1_500L)
            listOf(RecognizedWord(trimmedText, startMs, endMs, 1f))
        } else {
            emptyList()
        }
        if (finalWords.isEmpty()) return
        lastWordEndMs = maxOf(lastWordEndMs, finalWords.maxOf { it.endMs })
        val finalText = trimmedText.ifEmpty {
            finalWords.joinToString(" ") { it.word }
        }
        callbacks.onFinal(finalText, words = finalWords)
    }

    private fun audioDurationMs(): Long =
        (totalBytes * 1000L) / SpeechAudio.BYTES_PER_SECOND

    private fun parseResult(json: String): Pair<String, List<RecognizedWord>> {
        val root = runCatching { JSONObject(json) }.getOrNull()
            ?: return "" to emptyList()
        val text = root.optString("text").trim()
        val resultArray = root.optJSONArray("result")
        val words = ArrayList<RecognizedWord>()
        if (resultArray != null) {
            for (index in 0 until resultArray.length()) {
                val item = resultArray.optJSONObject(index) ?: continue
                val word = item.optString("word").trim()
                if (word.isEmpty()) continue
                val start = (item.optDouble("start", 0.0) * 1000.0)
                    .toLong()
                    .coerceAtLeast(0L)
                val rawEnd = item.optDouble("end", item.optDouble("start", 0.0)) * 1000.0
                val end = rawEnd.toLong().coerceAtLeast(start)
                val confidence = item.optDouble("conf", 1.0).toFloat().coerceIn(0f, 1f)
                words += RecognizedWord(word, start, end, confidence)
            }
        }
        return text to words
    }

    private fun parsePartial(json: String): String {
        val root = runCatching { JSONObject(json) }.getOrNull() ?: return ""
        return root.optString("partial").trim()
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

    private fun closeLocked() {
        val activeRecognizer = recognizer
        recognizer = null
        runCatching { activeRecognizer?.close() }
        val activeModel = model
        model = null
        runCatching { activeModel?.close() }
    }

    companion object {
        private const val CHUNK_BYTES = 16_000
    }
}
