package com.captionstudio.speech.api

import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.Uri
import android.os.Build
import android.os.IBinder
import com.captionstudio.core.model.CaptionDocument
import com.captionstudio.core.model.CaptionLanguage
import com.captionstudio.core.model.RecognizedSegment
import com.captionstudio.core.model.RecognizedWord
import com.captionstudio.core.model.SpeechEngineType
import com.captionstudio.core.model.buildCuesFromSegments
import com.captionstudio.core.model.buildCuesFromWords
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

class VideoCaptionService : Service() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var processingJob: Job? = null

    @Volatile
    private var stopping = false

    @Volatile
    private var session: SpeechSession? = null

    private var displayName: String = "Video"
    private var currentEngine: SpeechEngineType? = null
    private var lastNotifiedProgress = -1

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        SpeechNotifications.ensureChannels(this)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_CANCEL -> {
                cancelNow()
                return START_NOT_STICKY
            }

            ACTION_START -> {
                val uriText = intent.getStringExtra(EXTRA_VIDEO_URI)
                val name = intent.getStringExtra(EXTRA_DISPLAY_NAME)
                    ?.takeIf { it.isNotBlank() }
                    ?: "Video"
                val engine = SpeechEngineType.fromId(intent.getStringExtra(EXTRA_ENGINE))
                val language = CaptionLanguage.fromCode(intent.getStringExtra(EXTRA_LANGUAGE))
                val modelPath = intent.getStringExtra(EXTRA_MODEL_PATH)

                if (!promoteToForeground(
                        SpeechNotifications.videoNotification(
                            context = this,
                            title = "$name · Making captions",
                            status = "Preparing…",
                            progressPercent = 0,
                        ),
                    )
                ) {
                    fail("Couldn't start making captions. Please try again.")
                    return START_NOT_STICKY
                }

                if (processingJob?.isActive == true || session != null) {
                    return START_NOT_STICKY
                }
                if (uriText == null || engine == null || language == null) {
                    fail("Couldn't start making captions. Please try again.")
                    return START_NOT_STICKY
                }

                stopping = false
                displayName = name
                currentEngine = engine
                lastNotifiedProgress = -1
                VideoCaptionStateStore.update { state ->
                    state.copy(
                        phase = VideoCaptionPhase.PROCESSING,
                        engine = engine,
                        progressPercent = 0,
                        document = null,
                        errorMessage = null,
                    )
                }
                processingJob = scope.launch {
                    process(Uri.parse(uriText), engine, language, modelPath)
                }
            }

            else -> stopSelf()
        }
        return START_NOT_STICKY
    }

    private fun promoteToForeground(notification: android.app.Notification): Boolean {
        return try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                startForeground(
                    NOTIFICATION_ID,
                    notification,
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC,
                )
            } else {
                startForeground(NOTIFICATION_ID, notification)
            }
            true
        } catch (_: Throwable) {
            false
        }
    }

    private suspend fun process(
        uri: Uri,
        engine: SpeechEngineType,
        language: CaptionLanguage,
        modelPath: String?,
    ) {
        val words = mutableListOf<RecognizedWord>()
        val segments = mutableListOf<RecognizedSegment>()
        val listener = object : SpeechSessionListener {
            override fun onFinal(result: FinalSpeechResult) {
                if (stopping) return
                if (result.words.isNotEmpty()) words += result.words
                if (result.segments.isNotEmpty()) segments += result.segments
            }

            override fun onDone() {
                if (stopping) return
                complete(words, segments, language)
            }

            override fun onError(message: String) {
                if (!stopping) fail(message)
            }

            override fun onProgress(percent: Int) {
                updateProgress(percent)
            }
        }

        val client = SpeechEngineClient.getInstance(applicationContext)
        val newSession = try {
            client.startSession(engine, language, modelPath, SpeechMode.FILE, listener)
        } catch (_: CancellationException) {
            null
        }
        if (newSession == null) {
            if (!stopping &&
                VideoCaptionStateStore.state.value.phase == VideoCaptionPhase.PROCESSING
            ) {
                fail("Couldn't start making captions. Please try again.")
            }
            return
        }
        if (stopping) {
            newSession.cancel()
            return
        }
        session = newSession

        try {
            decodeVideoAudioToPcm(
                context = applicationContext,
                uri = uri,
                onPcm = { bytes -> newSession.feed(bytes) },
                onProgress = { percent -> updateProgress(percent) },
            )
            if (!stopping) {
                updateProgress(85)
                newSession.finish()
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (decodeError: CaptionDecodeException) {
            if (!stopping) {
                fail(decodeError.message ?: "We couldn't read the audio from this video.")
            }
        } catch (_: Throwable) {
            if (!stopping) {
                fail("We couldn't read the audio from this video. Please try another file.")
            }
        }
    }

    private fun complete(
        words: List<RecognizedWord>,
        segments: List<RecognizedSegment>,
        language: CaptionLanguage,
    ) {
        val cues = when {
            words.isNotEmpty() -> buildCuesFromWords(words)
            segments.isNotEmpty() -> buildCuesFromSegments(segments)
            else -> emptyList()
        }
        if (cues.isEmpty()) {
            fail("No speech was clear enough to caption. Try a clearer video or another language.")
            return
        }
        stopping = true
        val document = CaptionDocument(
            title = displayName,
            language = language,
            cues = cues,
        )
        VideoCaptionStateStore.set(
            VideoCaptionState(
                phase = VideoCaptionPhase.DONE,
                engine = currentEngine,
                progressPercent = 100,
                document = document,
            ),
        )
        cleanupSession()
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    private fun updateProgress(percent: Int) {
        val clamped = percent.coerceIn(0, 100)
        if (stopping) return
        val state = VideoCaptionStateStore.state.value
        if (state.phase != VideoCaptionPhase.PROCESSING) return
        if (clamped <= state.progressPercent && clamped != 99) return
        VideoCaptionStateStore.update { current ->
            if (current.phase == VideoCaptionPhase.PROCESSING) {
                current.copy(progressPercent = clamped)
            } else {
                current
            }
        }
        if (clamped != lastNotifiedProgress) {
            lastNotifiedProgress = clamped
            val manager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            runCatching {
                manager.notify(
                    NOTIFICATION_ID,
                    SpeechNotifications.videoNotification(
                        context = this,
                        title = "$displayName · Making captions",
                        status = "Making captions… $clamped%",
                        progressPercent = clamped,
                    ),
                )
            }
        }
    }

    private fun cancelNow() {
        stopping = true
        cleanupSession()
        processingJob?.cancel()
        processingJob = null
        stopForeground(STOP_FOREGROUND_REMOVE)
        VideoCaptionStateStore.update { state ->
            if (state.phase == VideoCaptionPhase.PROCESSING) {
                VideoCaptionState()
            } else {
                state
            }
        }
        stopSelf()
    }

    private fun fail(message: String) {
        stopping = true
        VideoCaptionStateStore.set(
            VideoCaptionState(
                phase = VideoCaptionPhase.FAILED,
                engine = currentEngine,
                errorMessage = message,
            ),
        )
        cleanupSession()
        processingJob?.cancel()
        processingJob = null
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    private fun cleanupSession() {
        val active = session
        session = null
        runCatching { active?.cancel() }
    }

    override fun onDestroy() {
        stopping = true
        cleanupSession()
        processingJob?.cancel()
        processingJob = null
        scope.cancel()
        stopForeground(STOP_FOREGROUND_REMOVE)
        VideoCaptionStateStore.update { state ->
            if (state.phase == VideoCaptionPhase.PROCESSING) {
                VideoCaptionState()
            } else {
                state
            }
        }
        super.onDestroy()
    }

    companion object {
        const val ACTION_START = "com.captionstudio.speech.action.START_VIDEO"
        const val ACTION_CANCEL = "com.captionstudio.speech.action.CANCEL_VIDEO"
        const val EXTRA_VIDEO_URI = "video_uri"
        const val EXTRA_DISPLAY_NAME = "display_name"
        const val EXTRA_ENGINE = "engine"
        const val EXTRA_LANGUAGE = "language"
        const val EXTRA_MODEL_PATH = "model_path"
        private const val NOTIFICATION_ID = 4202
    }
}
