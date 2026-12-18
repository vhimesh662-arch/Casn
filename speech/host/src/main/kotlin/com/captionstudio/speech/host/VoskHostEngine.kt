package com.captionstudio.speech.host

import com.captionstudio.core.model.RecognizedWord
import com.captionstudio.speech.api.SpeechAudio
import org.json.JSONObject
import org.vosk.Model
import org.vosk.Recognizer
import java.io.File

internal class VoskHostEngine(
    private val modelPath: String,
    private val callbacks: HostCallbacks,
) : HostEngine {

    private var model: Model? = null
    private var recognizer: Recognizer? = null
    private var ended = false
    private var totalBytes = 0L
    private var lastWordEndMs = 0L
    private var lastPartialAt = 0L
    private var lastPartialText = ""

    override fun start() {
        try {
            val directory = File(modelPath)
            if (!directory.isDirectory) {
                throw IllegalStateException("Model folder is missing")
            }
            val loadedModel = Model(modelPath)
            val loadedRecognizer = try {
                Recognizer(loadedModel, SpeechAudio.SAMPLE_RATE.toFloat())
            } catch (error: Throwable) {
                runCatching { loadedModel.close() }
                throw error
            }
            loadedRecognizer.setWords(true)
            model = loadedModel
            recognizer = loadedRecognizer
            callbacks.onStarted()
        } catch (_: Throwable) {
            release()
            if (!ended) {
                ended = true
                callbacks.onError(
                    "This language pack couldn't be loaded. Remove it and download it again from Language packs.",
                )
            }
        }
    }

    override fun feed(pcm: ByteArray) {
        if (ended) return
        val active = recognizer ?: return
        totalBytes += pcm.size.toLong()
        try {
            val endpoint = active.acceptWaveForm(pcm, pcm.size)
            if (endpoint) {
                val (text, words) = parseResult(active.result)
                emitFinal(text, words)
                lastPartialText = ""
            } else {
                val now = System.currentTimeMillis()
                if (now - lastPartialAt >= 150L) {
                    val partial = parsePartial(active.partialResult)
                    if (partial.isNotEmpty() && partial != lastPartialText) {
                        lastPartialAt = now
                        lastPartialText = partial
                        callbacks.onPartial(partial)
                    }
                }
            }
        } catch (_: Throwable) {
            fail("Couldn't recognise speech from this audio. Please try again.")
        }
    }

    override fun finish() {
        if (ended) return
        ended = true
        try {
            val active = recognizer
            if (active != null) {
                val (text, words) = parseResult(active.finalResult)
                emitFinal(text, words)
            }
        } catch (_: Throwable) {
            // Keep whatever captions were already produced.
        }
        release()
        callbacks.onDone()
    }

    override fun cancel() {
        ended = true
        release()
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
                val confidence = item.optDouble("conf", 1.0).toFloat()
                words += RecognizedWord(word, start, end, confidence)
            }
        }
        return text to words
    }

    private fun parsePartial(json: String): String {
        val root = runCatching { JSONObject(json) }.getOrNull() ?: return ""
        return root.optString("partial").trim()
    }

    private fun fail(message: String) {
        if (ended) return
        ended = true
        release()
        callbacks.onError(message)
    }

    private fun release() {
        val activeRecognizer = recognizer
        recognizer = null
        runCatching { activeRecognizer?.close() }
        val activeModel = model
        model = null
        runCatching { activeModel?.close() }
    }
}
