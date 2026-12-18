package com.captionstudio.speech.api

import android.Manifest
import android.app.Notification
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.media.AudioRecord
import android.media.MediaRecorder
import android.os.Build
import android.os.IBinder
import androidx.core.content.ContextCompat
import com.captionstudio.core.model.CaptionLanguage
import com.captionstudio.core.model.SpeechEngineType
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

class LiveCaptionService : Service() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var startJob: Job? = null
    private var captureJob: Job? = null

    @Volatile
    private var stopping = false

    @Volatile
    private var session: SpeechSession? = null

    @Volatile
    private var recorder: AudioRecord? = null

    private var lineCounter = 0L

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        SpeechNotifications.ensureChannels(this)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                stopSelf()
                return START_NOT_STICKY
            }

            ACTION_START -> {
                val engine = SpeechEngineType.fromId(intent.getStringExtra(EXTRA_ENGINE))
                val language = CaptionLanguage.fromCode(intent.getStringExtra(EXTRA_LANGUAGE))
                val modelPath = intent.getStringExtra(EXTRA_MODEL_PATH)

                if (engine == null || language == null) {
                    fail("Couldn't start live captions. Please try again.")
                    return START_NOT_STICKY
                }
                if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) !=
                    PackageManager.PERMISSION_GRANTED
                ) {
                    fail("Microphone permission is needed for live captions.")
                    return START_NOT_STICKY
                }
                if (!promoteToForeground(
                        SpeechNotifications.liveNotification(this, "Starting…"),
                    )
                ) {
                    fail("Live captions couldn't start on this phone. Please try again.")
                    return START_NOT_STICKY
                }

                if (session != null || startJob?.isActive == true) {
                    return START_NOT_STICKY
                }

                stopping = false
                lineCounter = 0L
                LiveCaptionStateStore.set(
                    LiveCaptionState(
                        phase = LiveCaptionPhase.STARTING,
                        engine = engine,
                    ),
                )
                startJob = scope.launch {
                    beginSession(engine, language, modelPath)
                }
            }

            else -> stopSelf()
        }
        return START_NOT_STICKY
    }

    private fun promoteToForeground(notification: Notification): Boolean {
        return try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                startForeground(
                    NOTIFICATION_ID,
                    notification,
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE,
                )
            } else {
                startForeground(NOTIFICATION_ID, notification)
            }
            true
        } catch (_: Throwable) {
            false
        }
    }

    private suspend fun beginSession(
        engine: SpeechEngineType,
        language: CaptionLanguage,
        modelPath: String?,
    ) {
        val listener = object : SpeechSessionListener {
            override fun onStarted() {
                if (stopping) return
                LiveCaptionStateStore.update { state ->
                    state.copy(phase = LiveCaptionPhase.LISTENING, errorMessage = null)
                }
                updateNotification("Listening…")
            }

            override fun onPartial(text: String) {
                if (stopping) return
                LiveCaptionStateStore.update { state ->
                    if (state.phase == LiveCaptionPhase.IDLE) {
                        state
                    } else {
                        state.copy(partialText = text.trim())
                    }
                }
            }

            override fun onFinal(result: FinalSpeechResult) {
                if (stopping) return
                val text = result.text.trim().ifEmpty {
                    result.words.joinToString(" ") { it.word }.trim()
                }
                if (text.isEmpty()) return
                lineCounter += 1L
                val line = LiveCaptionLine(id = lineCounter, text = text)
                LiveCaptionStateStore.update { state ->
                    if (state.phase == LiveCaptionPhase.IDLE) {
                        state
                    } else {
                        state.copy(lines = state.lines + line, partialText = "")
                    }
                }
            }

            override fun onDone() {
                if (stopping) return
                LiveCaptionStateStore.update { state ->
                    state.copy(phase = LiveCaptionPhase.IDLE, partialText = "")
                }
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf()
            }

            override fun onError(message: String) {
                fail(message)
            }

            override fun onSkipped(message: String) {
                fail(
                    message.ifBlank {
                        "This caption option couldn't be used on this phone. Try another one."
                    },
                )
            }
        }

        val client = SpeechEngineClient.getInstance(applicationContext)
        val newSession = try {
            client.startSession(engine, language, modelPath, SpeechMode.LIVE, listener)
        } catch (_: CancellationException) {
            null
        }
        if (newSession == null) {
            if (!stopping && LiveCaptionStateStore.state.value.phase != LiveCaptionPhase.IDLE) {
                fail("Couldn't start live captions. Please try again.")
            }
            return
        }
        if (stopping) {
            newSession.cancel()
            return
        }
        session = newSession
        if (engine != SpeechEngineType.ANDROID_SPEECH) {
            startMicrophone(newSession)
        }
    }

    private fun startMicrophone(activeSession: SpeechSession) {
        captureJob?.cancel()
        captureJob = scope.launch {
            var record: AudioRecord? = null
            try {
                val minBuffer = AudioRecord.getMinBufferSize(
                    SpeechAudio.SAMPLE_RATE,
                    SpeechAudio.CHANNEL_CONFIG,
                    SpeechAudio.ENCODING,
                )
                if (minBuffer <= 0) {
                    throw IllegalStateException("Unsupported audio record configuration")
                }
                val bufferSize = maxOf(minBuffer * 2, 4096)
                record = AudioRecord(
                    MediaRecorder.AudioSource.VOICE_RECOGNITION,
                    SpeechAudio.SAMPLE_RATE,
                    SpeechAudio.CHANNEL_CONFIG,
                    SpeechAudio.ENCODING,
                    bufferSize,
                ).also { recorder = it }

                if (record.state != AudioRecord.STATE_INITIALIZED) {
                    throw IllegalStateException("Microphone not ready")
                }
                record.startRecording()
                if (record.recordingState != AudioRecord.RECORDSTATE_RECORDING) {
                    throw IllegalStateException("Microphone could not start")
                }

                val buffer = ByteArray(3200)
                while (isActive && !stopping) {
                    val read = record.read(buffer, 0, buffer.size)
                    if (read > 0) {
                        activeSession.feed(buffer.copyOf(read))
                    } else if (read < 0) {
                        throw IllegalStateException("Microphone read failed")
                    }
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: SecurityException) {
                fail("Microphone permission is needed for live captions.")
            } catch (_: Throwable) {
                if (!stopping) {
                    fail("The microphone isn't available right now. Please try again.")
                }
            } finally {
                runCatching { record?.stop() }
                runCatching { record?.release() }
                if (recorder === record) recorder = null
            }
        }
    }

    private fun updateNotification(status: String) {
        val manager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        runCatching {
            manager.notify(NOTIFICATION_ID, SpeechNotifications.liveNotification(this, status))
        }
    }

    private fun fail(message: String) {
        stopping = true
        LiveCaptionStateStore.update { state ->
            state.copy(
                phase = LiveCaptionPhase.IDLE,
                partialText = "",
                errorMessage = message,
            )
        }
        cleanupSession()
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    private fun cleanupSession() {
        captureJob?.cancel()
        captureJob = null
        startJob?.cancel()
        startJob = null
        val active = session
        session = null
        runCatching { active?.cancel() }
        val record = recorder
        recorder = null
        runCatching { record?.stop() }
        runCatching { record?.release() }
    }

    override fun onDestroy() {
        stopping = true
        cleanupSession()
        scope.cancel()
        stopForeground(STOP_FOREGROUND_REMOVE)
        LiveCaptionStateStore.update { state ->
            if (state.phase == LiveCaptionPhase.IDLE) {
                state
            } else {
                state.copy(phase = LiveCaptionPhase.IDLE, partialText = "")
            }
        }
        super.onDestroy()
    }

    companion object {
        const val ACTION_START = "com.captionstudio.speech.action.START_LIVE"
        const val ACTION_STOP = "com.captionstudio.speech.action.STOP_LIVE"
        const val EXTRA_ENGINE = "engine"
        const val EXTRA_LANGUAGE = "language"
        const val EXTRA_MODEL_PATH = "model_path"
        private const val NOTIFICATION_ID = 4201
    }
}
