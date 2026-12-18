package com.captionstudio.speech.host

import android.app.Service
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.HandlerThread
import android.os.IBinder
import android.os.Message
import android.os.Messenger
import android.os.RemoteException
import com.captionstudio.core.model.CaptionLanguage
import com.captionstudio.core.model.RecognizedSegment
import com.captionstudio.core.model.RecognizedWord
import com.captionstudio.core.model.SpeechEngineType
import com.captionstudio.speech.api.SpeechMode
import com.captionstudio.speech.api.SpeechPayloadCodec
import com.captionstudio.speech.api.SpeechProtocol
import com.captionstudio.speech.api.SystemSpeechSupport

/**
 * Runs in the isolated `:speech` process. Owns the one active speech engine,
 * feeds PCM audio to it, forwards results over Messenger, and releases the
 * engine/model as soon as a session ends or is cancelled.
 */
class SpeechHostService : Service() {

    private lateinit var handlerThread: HandlerThread
    private lateinit var handler: Handler
    private lateinit var messenger: Messenger
    private var active: HostSession? = null

    override fun onCreate() {
        super.onCreate()
        handlerThread = HandlerThread("speech-host")
        handlerThread.start()
        handler = Handler(handlerThread.looper) { message ->
            handleMessage(message)
            true
        }
        messenger = Messenger(handler)
    }

    override fun onBind(intent: Intent?): IBinder = messenger.binder

    override fun onDestroy() {
        if (::handler.isInitialized) {
            handler.post { cleanupActive() }
            handlerThread.quitSafely()
        }
        super.onDestroy()
    }

    private fun handleMessage(message: Message) {
        when (message.what) {
            SpeechProtocol.MSG_START_SESSION -> handleStart(message)
            SpeechProtocol.MSG_FEED_AUDIO -> handleFeed(message)
            SpeechProtocol.MSG_END_SESSION -> handleEnd(message)
            SpeechProtocol.MSG_CANCEL_SESSION -> handleCancel(message)
            SpeechProtocol.MSG_SHUTDOWN -> {
                cleanupActive()
                stopSelf()
            }
        }
    }

    private fun handleStart(message: Message) {
        val data = message.data ?: return
        val sessionId = data.getInt(SpeechProtocol.KEY_SESSION_ID, 0)
        val replyTo = message.replyTo ?: return
        if (active != null) {
            sendEventTo(
                replyTo,
                sessionId,
                SpeechProtocol.EVENT_ERROR,
            ) {
                putString(
                    SpeechProtocol.KEY_MESSAGE,
                    "Another caption session is already running. Please stop it first.",
                )
            }
            return
        }

        val engineType = SpeechEngineType.fromId(data.getString(SpeechProtocol.KEY_ENGINE))
        if (engineType == null) {
            sendEventTo(
                replyTo,
                sessionId,
                SpeechProtocol.EVENT_ERROR,
            ) {
                putString(
                    SpeechProtocol.KEY_MESSAGE,
                    "This caption option isn't available. Please try another.",
                )
            }
            return
        }

        val language = CaptionLanguage.fromCode(data.getString(SpeechProtocol.KEY_LANGUAGE))
            ?: CaptionLanguage.ENGLISH
        val modelPath = data.getString(SpeechProtocol.KEY_MODEL_PATH)
        val mode = data.getString(SpeechProtocol.KEY_MODE) ?: SpeechMode.FILE

        if (engineType == SpeechEngineType.ANDROID_SPEECH) {
            if (mode != SpeechMode.LIVE) {
                sendEventTo(replyTo, sessionId, SpeechProtocol.EVENT_ERROR) {
                    putString(
                        SpeechProtocol.KEY_MESSAGE,
                        "Phone Voice works for live captions only. Choose Lite Offline for videos.",
                    )
                }
                return
            }
            if (!SystemSpeechSupport.isBuiltInAvailable(applicationContext)) {
                sendEventTo(replyTo, sessionId, SpeechProtocol.EVENT_ERROR) {
                    putString(
                        SpeechProtocol.KEY_MESSAGE,
                        "Phone Voice isn't available on this phone. Choose another option.",
                    )
                }
                return
            }
        } else if (modelPath.isNullOrBlank()) {
            sendEventTo(replyTo, sessionId, SpeechProtocol.EVENT_ERROR) {
                putString(
                    SpeechProtocol.KEY_MESSAGE,
                    "The language pack isn't ready. Download it from Language packs and try again.",
                )
            }
            return
        }

        val callbacks = SessionCallbacks(sessionId)
        val engine = try {
            when (engineType) {
                SpeechEngineType.VOSK -> VoskHostEngine(modelPath!!, callbacks)
                SpeechEngineType.WHISPER -> WhisperHostEngine(
                    context = applicationContext,
                    modelPath = modelPath!!,
                    language = language,
                    mode = mode,
                    callbacks = callbacks,
                    hostHandler = handler,
                )
                SpeechEngineType.ANDROID_SPEECH -> AndroidSpeechHostEngine(
                    context = applicationContext,
                    language = language,
                    mode = mode,
                    callbacks = callbacks,
                    hostHandler = handler,
                )
            }
        } catch (_: Throwable) {
            sendEventTo(replyTo, sessionId, SpeechProtocol.EVENT_ERROR) {
                putString(
                    SpeechProtocol.KEY_MESSAGE,
                    "Something went wrong while starting captions. Please try again.",
                )
            }
            return
        }

        val session = HostSession(sessionId, replyTo, engine)
        active = session
        try {
            engine.start()
        } catch (_: Throwable) {
            if (active === session) {
                active = null
                runCatching { engine.cancel() }
                sendEvent(session, SpeechProtocol.EVENT_ERROR) {
                    putString(
                        SpeechProtocol.KEY_MESSAGE,
                        "Something went wrong while starting captions. Please try again.",
                    )
                }
            }
        }
    }

    private fun handleFeed(message: Message) {
        val data = message.data ?: return
        val sessionId = data.getInt(SpeechProtocol.KEY_SESSION_ID, 0)
        val bytes = data.getByteArray(SpeechProtocol.KEY_AUDIO) ?: return
        val session = active?.takeIf { it.sessionId == sessionId } ?: return
        try {
            session.engine.feed(bytes)
        } catch (_: Throwable) {
            failSession(session, "Something went wrong while making captions. Please try again.")
        }
    }

    private fun handleEnd(message: Message) {
        val data = message.data ?: return
        val sessionId = data.getInt(SpeechProtocol.KEY_SESSION_ID, 0)
        val session = active?.takeIf { it.sessionId == sessionId } ?: return
        try {
            session.engine.finish()
        } catch (_: Throwable) {
            failSession(session, "Something went wrong while making captions. Please try again.")
        }
    }

    private fun handleCancel(message: Message) {
        val data = message.data ?: return
        val sessionId = data.getInt(SpeechProtocol.KEY_SESSION_ID, 0)
        val session = active?.takeIf { it.sessionId == sessionId } ?: return
        active = null
        runCatching { session.engine.cancel() }
    }

    private fun failSession(session: HostSession, message: String) {
        if (active !== session) return
        active = null
        runCatching { session.engine.cancel() }
        sendEvent(session, SpeechProtocol.EVENT_ERROR) {
            putString(SpeechProtocol.KEY_MESSAGE, message)
        }
    }

    private fun cleanupActive() {
        val session = active
        active = null
        runCatching { session?.engine?.cancel() }
    }

    private fun sendEvent(
        session: HostSession,
        event: String,
        configure: Bundle.() -> Unit = {},
    ) {
        sendEventTo(session.replyTo, session.sessionId, event, configure)
    }

    private fun sendEventTo(
        replyTo: Messenger,
        sessionId: Int,
        event: String,
        configure: Bundle.() -> Unit = {},
    ) {
        val data = Bundle().apply {
            putInt(SpeechProtocol.KEY_SESSION_ID, sessionId)
            putString(SpeechProtocol.KEY_EVENT, event)
            configure()
        }
        val message = Message.obtain(null, SpeechProtocol.MSG_EVENT).apply {
            this.data = data
        }
        try {
            replyTo.send(message)
        } catch (_: RemoteException) {
        } catch (_: Throwable) {
        }
    }

    private inner class SessionCallbacks(private val sessionId: Int) : HostCallbacks {

        private fun current(): HostSession? =
            active?.takeIf { it.sessionId == sessionId }

        override fun onStarted() {
            val session = current() ?: return
            sendEvent(session, SpeechProtocol.EVENT_STARTED)
        }

        override fun onPartial(text: String) {
            val session = current() ?: return
            sendEvent(session, SpeechProtocol.EVENT_PARTIAL) {
                putString(SpeechProtocol.KEY_TEXT, text)
            }
        }

        override fun onFinal(
            text: String,
            words: List<RecognizedWord>,
            segments: List<RecognizedSegment>,
        ) {
            val session = current() ?: return
            sendEvent(session, SpeechProtocol.EVENT_FINAL) {
                putString(SpeechProtocol.KEY_TEXT, text)
                if (words.isNotEmpty()) {
                    putString(SpeechProtocol.KEY_WORDS, SpeechPayloadCodec.encodeWords(words))
                }
                if (segments.isNotEmpty()) {
                    putString(
                        SpeechProtocol.KEY_SEGMENTS,
                        SpeechPayloadCodec.encodeSegments(segments),
                    )
                }
            }
        }

        override fun onProgress(percent: Int) {
            val session = current() ?: return
            sendEvent(session, SpeechProtocol.EVENT_PROGRESS) {
                putInt(SpeechProtocol.KEY_PROGRESS, percent)
            }
        }

        override fun onDone() {
            val session = current() ?: return
            active = null
            sendEvent(session, SpeechProtocol.EVENT_DONE)
        }

        override fun onError(message: String) {
            val session = current() ?: return
            active = null
            sendEvent(session, SpeechProtocol.EVENT_ERROR) {
                putString(SpeechProtocol.KEY_MESSAGE, message)
            }
        }
    }

    private class HostSession(
        val sessionId: Int,
        val replyTo: Messenger,
        val engine: HostEngine,
    )
}
