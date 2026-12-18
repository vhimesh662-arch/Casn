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
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Runs in the isolated `:speech` process. Owns the one active speech engine,
 * feeds PCM audio to it, forwards results over Messenger, and releases the
 * engine/model before reporting completion or cancellation. A new session is
 * rejected until the previous engine's release callback has fired.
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
            sendImmediateTerminal(
                replyTo = replyTo,
                sessionId = sessionId,
                event = SpeechProtocol.EVENT_ERROR,
                message = "Another caption session is already running. Please stop it first.",
            )
            return
        }

        val engineType = SpeechEngineType.fromId(data.getString(SpeechProtocol.KEY_ENGINE))
        if (engineType == null) {
            sendImmediateTerminal(
                replyTo = replyTo,
                sessionId = sessionId,
                event = SpeechProtocol.EVENT_ERROR,
                message = "This caption option isn't available. Please try another.",
            )
            return
        }

        val language = CaptionLanguage.fromCode(data.getString(SpeechProtocol.KEY_LANGUAGE))
            ?: CaptionLanguage.ENGLISH
        val modelPath = data.getString(SpeechProtocol.KEY_MODEL_PATH)
        val mode = data.getString(SpeechProtocol.KEY_MODE) ?: SpeechMode.FILE
        val audioPath = data.getString(SpeechProtocol.KEY_AUDIO_PATH)

        if (engineType == SpeechEngineType.ANDROID_SPEECH &&
            mode == SpeechMode.LIVE &&
            !SystemSpeechSupport.isBuiltInAvailable(applicationContext)
        ) {
            sendImmediateTerminal(
                replyTo = replyTo,
                sessionId = sessionId,
                event = SpeechProtocol.EVENT_ERROR,
                message = "Phone Voice isn't available on this phone. Choose another option.",
            )
            return
        }
        if (engineType != SpeechEngineType.ANDROID_SPEECH && modelPath.isNullOrBlank()) {
            sendImmediateTerminal(
                replyTo = replyTo,
                sessionId = sessionId,
                event = SpeechProtocol.EVENT_ERROR,
                message = "The language pack isn't ready. Download it from Language packs and try again.",
            )
            return
        }

        val callbacks = SessionCallbacks(sessionId)
        val engine = try {
            when (engineType) {
                SpeechEngineType.VOSK -> VoskHostEngine(
                    modelPath = modelPath!!,
                    mode = mode,
                    callbacks = callbacks,
                    audioPath = audioPath,
                )
                SpeechEngineType.WHISPER -> WhisperHostEngine(
                    context = applicationContext,
                    modelPath = modelPath!!,
                    language = language,
                    mode = mode,
                    callbacks = callbacks,
                    audioPath = audioPath,
                )
                SpeechEngineType.ANDROID_SPEECH -> AndroidSpeechHostEngine(
                    context = applicationContext,
                    language = language,
                    mode = mode,
                    callbacks = callbacks,
                    audioPath = audioPath,
                )
            }
        } catch (_: Throwable) {
            sendImmediateTerminal(
                replyTo = replyTo,
                sessionId = sessionId,
                event = SpeechProtocol.EVENT_ERROR,
                message = "Something went wrong while starting captions. Please try again.",
            )
            return
        }

        val session = HostSession(sessionId, replyTo, engine)
        active = session
        try {
            engine.start()
        } catch (_: Throwable) {
            finishSession(
                session = session,
                terminalEvent = SpeechProtocol.EVENT_ERROR,
                message = "Something went wrong while starting captions. Please try again.",
            )
        }
    }

    private fun handleFeed(message: Message) {
        val data = message.data ?: return
        val sessionId = data.getInt(SpeechProtocol.KEY_SESSION_ID, 0)
        val bytes = data.getByteArray(SpeechProtocol.KEY_AUDIO) ?: return
        val session = active?.takeIf { it.sessionId == sessionId && !it.finishing } ?: return
        try {
            session.engine.feed(bytes)
        } catch (_: Throwable) {
            finishSession(
                session = session,
                terminalEvent = SpeechProtocol.EVENT_ERROR,
                message = "Something went wrong while making captions. Please try again.",
            )
        }
    }

    private fun handleEnd(message: Message) {
        val data = message.data ?: return
        val sessionId = data.getInt(SpeechProtocol.KEY_SESSION_ID, 0)
        val session = active?.takeIf { it.sessionId == sessionId && !it.finishing } ?: return
        try {
            session.engine.finish()
        } catch (_: Throwable) {
            finishSession(
                session = session,
                terminalEvent = SpeechProtocol.EVENT_ERROR,
                message = "Something went wrong while making captions. Please try again.",
            )
        }
    }

    private fun handleCancel(message: Message) {
        val data = message.data ?: return
        val sessionId = data.getInt(SpeechProtocol.KEY_SESSION_ID, 0)
        val replyTo = message.replyTo
        val session = active?.takeIf { it.sessionId == sessionId }
        if (session == null) {
            // The session already finished and its engine is released. Still
            // acknowledge the barrier so the client never waits forever.
            if (replyTo != null) {
                sendEventTo(replyTo, sessionId, SpeechProtocol.EVENT_RELEASED)
            }
            return
        }
        if (session.finishing) return
        finishSession(session, SpeechProtocol.EVENT_DONE, null)
    }

    private fun finishSession(
        session: HostSession,
        terminalEvent: String,
        message: String?,
    ) {
        if (active !== session || session.finishing) return
        session.finishing = true
        val delivered = AtomicBoolean(false)
        val onReleased = {
            if (delivered.compareAndSet(false, true)) {
                handler.post {
                    deliverReleasedAndTerminal(session, terminalEvent, message)
                }
            }
        }
        try {
            session.engine.release(onReleased)
        } catch (_: Throwable) {
            onReleased()
        }
    }

    private fun deliverReleasedAndTerminal(
        session: HostSession,
        terminalEvent: String,
        message: String?,
    ) {
        if (session.releasedHandled) return
        session.releasedHandled = true
        if (active === session) active = null
        sendEvent(session, SpeechProtocol.EVENT_RELEASED)
        sendEvent(session, terminalEvent) {
            if (message != null) putString(SpeechProtocol.KEY_MESSAGE, message)
        }
    }

    private fun sendImmediateTerminal(
        replyTo: Messenger,
        sessionId: Int,
        event: String,
        message: String?,
    ) {
        sendEventTo(replyTo, sessionId, SpeechProtocol.EVENT_RELEASED)
        sendEventTo(replyTo, sessionId, event) {
            if (message != null) putString(SpeechProtocol.KEY_MESSAGE, message)
        }
    }

    private fun cleanupActive() {
        val session = active
        active = null
        if (session != null) {
            session.finishing = true
            runCatching { session.engine.release { } }
        }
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

        private fun withActive(block: (HostSession) -> Unit) {
            handler.post {
                val session = active?.takeIf { it.sessionId == sessionId } ?: return@post
                if (session.finishing) return@post
                block(session)
            }
        }

        override fun onStarted() = withActive { session ->
            sendEvent(session, SpeechProtocol.EVENT_STARTED)
        }

        override fun onPartial(text: String) = withActive { session ->
            sendEvent(session, SpeechProtocol.EVENT_PARTIAL) {
                putString(SpeechProtocol.KEY_TEXT, text)
            }
        }

        override fun onFinal(
            text: String,
            words: List<RecognizedWord>,
            segments: List<RecognizedSegment>,
        ) = withActive { session ->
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

        override fun onProgress(percent: Int) = withActive { session ->
            sendEvent(session, SpeechProtocol.EVENT_PROGRESS) {
                putInt(SpeechProtocol.KEY_PROGRESS, percent)
            }
        }

        override fun onDone() = withActive { session ->
            finishSession(session, SpeechProtocol.EVENT_DONE, null)
        }

        override fun onError(message: String) = withActive { session ->
            finishSession(session, SpeechProtocol.EVENT_ERROR, message)
        }

        override fun onSkipped(message: String) = withActive { session ->
            finishSession(session, SpeechProtocol.EVENT_SKIPPED, message)
        }
    }

    private class HostSession(
        val sessionId: Int,
        val replyTo: Messenger,
        val engine: HostEngine,
    ) {
        var finishing = false
        var releasedHandled = false
    }
}
