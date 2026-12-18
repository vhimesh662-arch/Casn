package com.captionstudio.speech.host

import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import com.captionstudio.core.model.CaptionLanguage
import com.captionstudio.speech.api.SpeechMode
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Phone Voice engine using Android's on-device SpeechRecognizer. Runs only in
 * live mode and keeps listening continuously by restarting after each result.
 * SpeechRecognizer calls are confined to the main looper.
 */
internal class AndroidSpeechHostEngine(
    private val context: Context,
    private val language: CaptionLanguage,
    private val mode: String,
    private val callbacks: HostCallbacks,
    private val hostHandler: Handler,
) : HostEngine {

    private val mainHandler = Handler(Looper.getMainLooper())
    private val failed = AtomicBoolean(false)

    @Volatile
    private var cancelled = false

    private var recognizer: SpeechRecognizer? = null
    private var startedSent = false
    private var consecutiveErrors = 0

    private val restartRunnable = Runnable {
        if (!cancelled && !failed.get()) {
            startListeningOnMain()
        }
    }

    override fun start() {
        if (mode != SpeechMode.LIVE) {
            hostHandler.post {
                callbacks.onError(
                    "Phone Voice works for live captions only. Choose Lite Offline for videos.",
                )
            }
            return
        }
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) {
            hostHandler.post {
                callbacks.onError(
                    "Phone Voice isn't available on this phone. Choose another language pack.",
                )
            }
            return
        }
        val available = runCatching {
            SpeechRecognizer.isOnDeviceRecognitionAvailable(context)
        }.getOrDefault(false)
        if (!available) {
            hostHandler.post {
                callbacks.onError(
                    "Phone Voice isn't available on this phone. Choose another language pack.",
                )
            }
            return
        }

        mainHandler.post {
            if (cancelled || failed.get()) return@post
            val created = try {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    SpeechRecognizer.createOnDeviceSpeechRecognizer(context)
                } else {
                    null
                }
            } catch (_: Throwable) {
                null
            }
            if (created == null) {
                fail("Phone Voice isn't available right now. Choose another language pack.")
                return@post
            }
            recognizer = created
            created.setRecognitionListener(listener)
            startListeningOnMain()
        }
    }

    private fun startListeningOnMain() {
        if (cancelled || failed.get()) return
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
            fail("Phone Voice couldn't start listening. Please try again.")
        }
    }

    private val listener = object : RecognitionListener {
        override fun onReadyForSpeech(params: Bundle?) {
            consecutiveErrors = 0
            if (!startedSent) {
                startedSent = true
                hostHandler.post {
                    if (!cancelled) callbacks.onStarted()
                }
            }
        }

        override fun onBeginningOfSpeech() {}
        override fun onRmsChanged(rmsdB: Float) {}
        override fun onBufferReceived(buffer: ByteArray?) {}
        override fun onEndOfSpeech() {}

        override fun onEvent(eventType: Int, params: Bundle?) {}

        override fun onPartialResults(partialResults: Bundle?) {
            val text = firstResult(partialResults)
            if (text.isNotEmpty()) {
                consecutiveErrors = 0
                hostHandler.post {
                    if (!cancelled) callbacks.onPartial(text)
                }
            }
        }

        override fun onResults(results: Bundle?) {
            consecutiveErrors = 0
            val text = firstResult(results)
            if (text.isNotEmpty()) {
                hostHandler.post {
                    if (!cancelled) callbacks.onFinal(text)
                }
            }
            scheduleRestart(220L)
        }

        override fun onError(error: Int) {
            if (cancelled || failed.get()) return
            when (error) {
                SpeechRecognizer.ERROR_NO_MATCH,
                SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> scheduleRestart(150L)

                SpeechRecognizer.ERROR_RECOGNIZER_BUSY,
                SpeechRecognizer.ERROR_CLIENT,
                SpeechRecognizer.ERROR_AUDIO,
                SpeechRecognizer.ERROR_SERVER -> {
                    consecutiveErrors += 1
                    if (consecutiveErrors >= 5) {
                        fail("Phone Voice stopped listening. Please try again.")
                    } else {
                        scheduleRestart(600L)
                    }
                }

                SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS ->
                    fail("Microphone permission is needed for live captions.")

                SpeechRecognizer.ERROR_NETWORK,
                SpeechRecognizer.ERROR_NETWORK_TIMEOUT,
                ERROR_LANGUAGE_NOT_SUPPORTED,
                ERROR_LANGUAGE_UNAVAILABLE -> fail(
                    "Phone Voice doesn't support this language on your phone. Try Lite Offline instead.",
                )

                else -> {
                    consecutiveErrors += 1
                    if (consecutiveErrors >= 5) {
                        fail("Phone Voice stopped listening. Please try again.")
                    } else {
                        scheduleRestart(500L)
                    }
                }
            }
        }
    }

    private fun firstResult(bundle: Bundle?): String {
        val results = bundle?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
            ?: return ""
        return results.firstOrNull { it.isNotBlank() }?.trim().orEmpty()
    }

    private fun scheduleRestart(delayMs: Long) {
        if (cancelled || failed.get()) return
        mainHandler.removeCallbacks(restartRunnable)
        mainHandler.postDelayed(restartRunnable, delayMs)
    }

    private fun fail(message: String) {
        if (cancelled || !failed.compareAndSet(false, true)) return
        cancelled = true
        mainHandler.removeCallbacks(restartRunnable)
        cleanupOnMain()
        hostHandler.post { callbacks.onError(message) }
    }

    private fun cleanupOnMain() {
        val active = recognizer
        recognizer = null
        if (active != null) {
            runCatching { active.setRecognitionListener(null) }
            runCatching { active.destroy() }
        }
    }

    override fun feed(pcm: ByteArray) = Unit

    override fun finish() {
        cancel()
        hostHandler.post { callbacks.onDone() }
    }

    override fun cancel() {
        cancelled = true
        mainHandler.removeCallbacks(restartRunnable)
        mainHandler.post { cleanupOnMain() }
    }

    companion object {
        private const val ERROR_LANGUAGE_NOT_SUPPORTED = 12
        private const val ERROR_LANGUAGE_UNAVAILABLE = 13
    }
}
