package com.captionstudio.speech.host

import android.content.Context
import android.content.Intent
import android.media.AudioFormat
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.ParcelFileDescriptor
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import com.captionstudio.core.model.CaptionLanguage
import com.captionstudio.core.model.RecognizedWord
import com.captionstudio.speech.api.SpeechAudio
import com.captionstudio.speech.api.SpeechMode
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Phone Voice engine using Android's on-device SpeechRecognizer.
 *
 * Live mode keeps listening continuously by restarting after each result.
 * File mode (API 33+) feeds the shared decoded PCM file through
 * EXTRA_AUDIO_SOURCE with word timing/confidence requested, guards against
 * unexpected microphone access, and parses RecognitionPart results. All
 * SpeechRecognizer and cleanup calls stay on the main looper.
 */
internal class AndroidSpeechHostEngine(
    private val context: Context,
    private val language: CaptionLanguage,
    private val mode: String,
    private val callbacks: HostCallbacks,
    private val audioPath: String? = null,
) : HostEngine {

    private val mainHandler = Handler(Looper.getMainLooper())
    private val liveMode = mode == SpeechMode.LIVE
    private val releaseRequested = AtomicBoolean(false)
    private val terminalRequested = AtomicBoolean(false)

    @Volatile
    private var stopping = false

    private var recognizer: SpeechRecognizer? = null
    private var audioSourcePfd: ParcelFileDescriptor? = null
    private var micGuard: AndroidSpeechMicGuard? = null
    private var totalAudioDurationMs = 0L
    private var startedSent = false
    private var consecutiveErrors = 0
    private val accumulatedWords = ArrayList<RecognizedWord>()
    private val accumulatedTextParts = ArrayList<String>()

    private val restartRunnable = Runnable {
        if (!stopping && !terminalRequested.get()) {
            startListeningOnMain()
        }
    }

    override fun start() {
        if (mode != SpeechMode.LIVE && mode != SpeechMode.FILE) {
            requestError("Phone Voice couldn't start on this phone. Please try again.")
            return
        }
        mainHandler.post {
            if (stopping || releaseRequested.get()) return@post
            if (liveMode) {
                startLiveOnMain()
            } else {
                startFileOnMain()
            }
        }
    }

    override fun feed(pcm: ByteArray) = Unit

    override fun finish() {
        if (!liveMode) return
        if (!terminalRequested.compareAndSet(false, true)) return
        stopping = true
        mainHandler.post {
            mainHandler.removeCallbacks(restartRunnable)
            runCatching { recognizer?.stopListening() }
        }
        callbacks.onDone()
    }

    override fun release(onReleased: () -> Unit) {
        if (!releaseRequested.compareAndSet(false, true)) return
        stopping = true
        mainHandler.post {
            cleanupOnMain()
            onReleased()
        }
    }

    private fun startLiveOnMain() {
        if (stopping || terminalRequested.get()) return
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) {
            requestError("Phone Voice isn't available on this phone. Choose another language pack.")
            return
        }
        val available = runCatching {
            SpeechRecognizer.isOnDeviceRecognitionAvailable(context)
        }.getOrDefault(false)
        if (!available) {
            requestError("Phone Voice isn't available on this phone. Choose another language pack.")
            return
        }
        val created = try {
            SpeechRecognizer.createOnDeviceSpeechRecognizer(context)
        } catch (_: Throwable) {
            null
        }
        if (created == null) {
            requestError("Phone Voice isn't available right now. Choose another language pack.")
            return
        }
        recognizer = created
        created.setRecognitionListener(listener)
        startListeningOnMain()
    }

    private fun startFileOnMain() {
        if (stopping || terminalRequested.get()) return
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
            requestSkipped("Phone Voice can't read video sound on this phone.")
            return
        }
        val available = runCatching {
            SpeechRecognizer.isOnDeviceRecognitionAvailable(context)
        }.getOrDefault(false)
        if (!available) {
            requestSkipped("Phone Voice isn't available on this phone.")
            return
        }
        val path = audioPath
        if (path.isNullOrBlank()) {
            requestError("Phone Voice couldn't find this video's audio. Please try again.")
            return
        }
        val audioFile = File(path)
        if (!audioFile.isFile) {
            requestError("Phone Voice couldn't read this video's audio. Please try again.")
            return
        }
        val pfd = try {
            ParcelFileDescriptor.open(audioFile, ParcelFileDescriptor.MODE_READ_ONLY)
        } catch (_: Throwable) {
            requestError("Phone Voice couldn't read this video's audio. Please try again.")
            return
        }
        val created = try {
            SpeechRecognizer.createOnDeviceSpeechRecognizer(context)
        } catch (_: Throwable) {
            runCatching { pfd.close() }
            requestError("Phone Voice couldn't start on this phone. Please try again.")
            return
        }
        if (created == null) {
            runCatching { pfd.close() }
            requestError("Phone Voice couldn't start on this phone. Please try again.")
            return
        }

        audioSourcePfd = pfd
        recognizer = created
        totalAudioDurationMs = (audioFile.length() * 1000L) / SpeechAudio.BYTES_PER_SECOND
        created.setRecognitionListener(listener)

        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(
                RecognizerIntent.EXTRA_LANGUAGE_MODEL,
                RecognizerIntent.LANGUAGE_MODEL_FREE_FORM,
            )
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, language.localeTag)
            putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, true)
            putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
            putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
            putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE, pfd)
            putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE_CHANNEL_COUNT, 1)
            putExtra(
                RecognizerIntent.EXTRA_AUDIO_SOURCE_ENCODING,
                AudioFormat.ENCODING_PCM_16BIT,
            )
            putExtra(
                RecognizerIntent.EXTRA_AUDIO_SOURCE_SAMPLING_RATE,
                SpeechAudio.SAMPLE_RATE,
            )
            putExtra(
                RecognizerIntent.EXTRA_SEGMENTED_SESSION,
                RecognizerIntent.EXTRA_AUDIO_SOURCE,
            )
            putExtra(RecognizerIntent.EXTRA_REQUEST_WORD_TIMING, true)
            putExtra(RecognizerIntent.EXTRA_REQUEST_WORD_CONFIDENCE, true)
        }

        installMicGuard()
        try {
            created.startListening(intent)
            markStarted()
        } catch (_: Throwable) {
            requestError("Phone Voice couldn't start listening. Please try again.")
        }
    }

    private fun startListeningOnMain() {
        if (stopping || terminalRequested.get() || !liveMode) return
        val active = recognizer ?: return
        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(
                RecognizerIntent.EXTRA_LANGUAGE_MODEL,
                RecognizerIntent.LANGUAGE_MODEL_FREE_FORM,
            )
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, language.localeTag)
            putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
            putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, true)
            putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
        }
        try {
            active.startListening(intent)
        } catch (_: Throwable) {
            requestError("Phone Voice couldn't start listening. Please try again.")
        }
    }

    private fun installMicGuard() {
        if (liveMode) return
        val guard = AndroidSpeechMicGuard(context, mainHandler) {
            if (!stopping && !terminalRequested.get()) {
                requestSkipped("Phone Voice couldn't read this video safely, so it was skipped.")
            }
        }
        micGuard = guard
        runCatching { guard.install() }
    }

    private fun markStarted() {
        if (startedSent || stopping || terminalRequested.get()) return
        startedSent = true
        callbacks.onStarted()
    }

    private val listener = object : RecognitionListener {
        override fun onReadyForSpeech(params: Bundle?) {
            if (stopping || terminalRequested.get()) return
            if (liveMode) {
                consecutiveErrors = 0
                markStarted()
            } else {
                markStarted()
            }
        }

        override fun onBeginningOfSpeech() {}
        override fun onRmsChanged(rmsdB: Float) {}
        override fun onBufferReceived(buffer: ByteArray?) {}
        override fun onEndOfSpeech() {}

        override fun onEvent(eventType: Int, params: Bundle?) {}

        override fun onPartialResults(partialResults: Bundle?) {
            if (stopping || terminalRequested.get()) return
            val text = firstResult(partialResults)
            if (text.isEmpty()) return
            if (liveMode) {
                consecutiveErrors = 0
                callbacks.onPartial(text)
            } else {
                callbacks.onPartial(text)
            }
        }

        override fun onSegmentResults(segmentResults: Bundle) {
            if (liveMode || stopping || terminalRequested.get()) return
            val fallbackStart = accumulatedWords.lastOrNull()?.endMs ?: 0L
            val parsed = parseRecognition(segmentResults, fallbackStart)
            if (parsed.words.isNotEmpty()) accumulatedWords.addAll(parsed.words)
            if (parsed.text.isNotBlank()) accumulatedTextParts.add(parsed.text)
            val combined = accumulatedTextParts.joinToString(" ").trim().ifBlank {
                accumulatedWords.joinToString(" ") { it.word }
            }
            if (combined.isNotEmpty()) callbacks.onPartial(combined)
        }

        override fun onEndOfSegmentedSession() {
            if (liveMode || stopping || terminalRequested.get()) return
            val words = accumulatedWords.toList()
            val text = accumulatedTextParts.joinToString(" ").trim().ifBlank {
                words.joinToString(" ") { it.word }
            }
            requestDone(text, words)
        }

        override fun onResults(results: Bundle?) {
            if (stopping || terminalRequested.get()) return
            if (liveMode) {
                consecutiveErrors = 0
                val text = firstResult(results)
                if (text.isNotEmpty()) {
                    callbacks.onFinal(text)
                }
                scheduleRestart(220L)
                return
            }
            val parsed = parseRecognition(results, 0L)
            val accumulated = accumulatedWords.toList()
            val accumulatedText = accumulatedTextParts.joinToString(" ").trim()
            val words = parsed.words.ifEmpty { accumulated }
            val text = parsed.text.ifBlank { accumulatedText }.ifBlank {
                words.joinToString(" ") { it.word }
            }
            requestDone(text, words)
        }

        override fun onError(error: Int) {
            if (stopping || terminalRequested.get()) return
            if (liveMode) {
                handleLiveError(error)
            } else {
                handleFileError(error)
            }
        }
    }

    private fun handleLiveError(error: Int) {
        when (error) {
            SpeechRecognizer.ERROR_NO_MATCH,
            SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> scheduleRestart(150L)

            SpeechRecognizer.ERROR_RECOGNIZER_BUSY,
            SpeechRecognizer.ERROR_CLIENT,
            SpeechRecognizer.ERROR_AUDIO,
            SpeechRecognizer.ERROR_SERVER -> {
                consecutiveErrors += 1
                if (consecutiveErrors >= 5) {
                    requestError("Phone Voice stopped listening. Please try again.")
                } else {
                    scheduleRestart(600L)
                }
            }

            SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS ->
                requestError("Microphone permission is needed for live captions.")

            SpeechRecognizer.ERROR_NETWORK,
            SpeechRecognizer.ERROR_NETWORK_TIMEOUT,
            ERROR_LANGUAGE_NOT_SUPPORTED,
            ERROR_LANGUAGE_UNAVAILABLE -> requestError(
                "Phone Voice doesn't support this language on your phone. Try Lite Offline instead.",
            )

            else -> {
                consecutiveErrors += 1
                if (consecutiveErrors >= 5) {
                    requestError("Phone Voice stopped listening. Please try again.")
                } else {
                    scheduleRestart(500L)
                }
            }
        }
    }

    private fun handleFileError(error: Int) {
        when (error) {
            SpeechRecognizer.ERROR_NO_MATCH,
            SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> requestDone("", emptyList())

            SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS ->
                requestError("Phone Voice couldn't read this video. Please try again.")

            ERROR_LANGUAGE_NOT_SUPPORTED,
            ERROR_LANGUAGE_UNAVAILABLE -> requestError(
                "Phone Voice doesn't support this language on your phone. Try another option.",
            )

            else -> requestError(
                "Phone Voice couldn't understand this video's audio. Try another option.",
            )
        }
    }

    private fun parseRecognition(bundle: Bundle?, fallbackStartMs: Long): ParsedSpeech {
        val texts = bundle?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION).orEmpty()
        val firstText = texts.firstOrNull { it.isNotBlank() }?.trim().orEmpty()
        if (bundle != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val wordList = AndroidSpeechRecognitionParts.parse(
                bundle = bundle,
                fallbackStartMs = fallbackStartMs,
                totalAudioDurationMs = totalAudioDurationMs,
            )
            if (wordList.isNotEmpty()) {
                val text = firstText.ifBlank { wordList.joinToString(" ") { it.word } }
                return ParsedSpeech(text, wordList)
            }
        }
        return fallbackFromText(firstText, fallbackStartMs)
    }

    private fun fallbackFromText(text: String, startMs: Long): ParsedSpeech {
        val tokens = text.trim().split(Regex("\\s+")).filter { it.isNotBlank() }
        if (tokens.isEmpty()) return ParsedSpeech("", emptyList())
        val start = startMs.coerceAtLeast(0L)
        val remaining = if (totalAudioDurationMs > start) totalAudioDurationMs - start else 0L
        val perWord = if (remaining > 0L) {
            (remaining / tokens.size).coerceIn(120L, 600L)
        } else {
            300L
        }
        val words = tokens.mapIndexed { index, token ->
            val wordStart = start + index * perWord
            RecognizedWord(token, wordStart, wordStart + perWord, 0.6f)
        }
        return ParsedSpeech(text.trim(), words)
    }

    private fun firstResult(bundle: Bundle?): String {
        val results = bundle?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
            ?: return ""
        return results.firstOrNull { it.isNotBlank() }?.trim().orEmpty()
    }

    private fun scheduleRestart(delayMs: Long) {
        if (stopping || terminalRequested.get()) return
        mainHandler.removeCallbacks(restartRunnable)
        mainHandler.postDelayed(restartRunnable, delayMs)
    }

    private fun requestDone(text: String, words: List<RecognizedWord>) {
        if (!terminalRequested.compareAndSet(false, true)) return
        stopping = true
        mainHandler.removeCallbacks(restartRunnable)
        if (text.isNotBlank() || words.isNotEmpty()) {
            val finalText = text.ifBlank { words.joinToString(" ") { it.word } }
            callbacks.onFinal(finalText, words = words)
        }
        callbacks.onDone()
    }

    private fun requestError(message: String) {
        if (!terminalRequested.compareAndSet(false, true)) return
        stopping = true
        mainHandler.removeCallbacks(restartRunnable)
        runCatching { recognizer?.cancel() }
        callbacks.onError(message)
    }

    private fun requestSkipped(message: String) {
        if (!terminalRequested.compareAndSet(false, true)) return
        stopping = true
        mainHandler.removeCallbacks(restartRunnable)
        runCatching { recognizer?.cancel() }
        callbacks.onSkipped(message)
    }

    private fun cleanupOnMain() {
        mainHandler.removeCallbacks(restartRunnable)
        val guard = micGuard
        micGuard = null
        runCatching { guard?.uninstall() }
        val active = recognizer
        recognizer = null
        if (active != null) {
            runCatching { active.setRecognitionListener(null) }
            runCatching { active.cancel() }
            runCatching { active.destroy() }
        }
        val pfd = audioSourcePfd
        audioSourcePfd = null
        runCatching { pfd?.close() }
    }

    private data class ParsedSpeech(
        val text: String,
        val words: List<RecognizedWord>,
    )

    companion object {
        private const val ERROR_LANGUAGE_NOT_SUPPORTED = 12
        private const val ERROR_LANGUAGE_UNAVAILABLE = 13
    }
}
