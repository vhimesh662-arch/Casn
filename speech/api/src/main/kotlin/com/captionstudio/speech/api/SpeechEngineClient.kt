package com.captionstudio.speech.api

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.Message
import android.os.Messenger
import android.os.RemoteException
import com.captionstudio.core.model.CaptionLanguage
import com.captionstudio.core.model.SpeechEngineType
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.util.ArrayDeque
import kotlin.coroutines.resume

/**
 * Binds to the isolated speech host process and runs a single active session.
 * Engine memory lives in the host process and is released on session end.
 */
class SpeechEngineClient private constructor(context: Context) {

    private val appContext = context.applicationContext
    private val mainHandler = Handler(Looper.getMainLooper())
    private val incomingMessenger = Messenger(
        Handler(Looper.getMainLooper()) { message ->
            handleIncoming(message)
            true
        },
    )

    private val bindWaiters = ArrayDeque<kotlinx.coroutines.CancellableContinuation<Boolean>>()
    private var connectionRequested = false

    @Volatile
    private var hostMessenger: Messenger? = null

    @Volatile
    private var bound = false

    @Volatile
    private var activeSession: SpeechSession? = null

    private var nextSessionId = 1

    private val connection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName?, service: IBinder?) {
            val messenger = service?.let { Messenger(it) }
            hostMessenger = messenger
            bound = messenger != null
            connectionRequested = false
            resolveBindWaiters(bound)
        }

        override fun onServiceDisconnected(name: ComponentName?) {
            hostMessenger = null
            bound = false
            connectionRequested = false
            notifyHostLost()
        }

        override fun onBindingDied(name: ComponentName?) {
            hostMessenger = null
            bound = false
            connectionRequested = false
            runCatching { appContext.unbindService(this) }
            notifyHostLost()
        }
    }

    private fun resolveBindWaiters(result: Boolean) {
        val waiters = bindWaiters.toList()
        bindWaiters.clear()
        waiters.forEach { waiter ->
            if (waiter.isActive) waiter.resume(result)
        }
    }

    private fun notifyHostLost() {
        val session = activeSession ?: return
        activeSession = null
        val listener = session.listener
        session.listener = null
        listener?.onError("The caption engine stopped unexpectedly. Please try again.")
    }

    private suspend fun ensureBound(): Boolean {
        val immediate = withContext(Dispatchers.Main.immediate) {
            if (bound && hostMessenger != null) true else null
        }
        if (immediate == true) return true

        return withTimeoutOrNull(8_000L) {
            suspendCancellableCoroutine { continuation ->
                mainHandler.post {
                    if (bound && hostMessenger != null) {
                        if (continuation.isActive) continuation.resume(true)
                        return@post
                    }
                    bindWaiters.addLast(continuation)
                    if (!connectionRequested) {
                        connectionRequested = true
                        val intent = Intent(SpeechProtocol.ACTION_BIND_HOST).setClassName(
                            appContext.packageName,
                            SpeechProtocol.HOST_SERVICE_CLASS,
                        )
                        val started = runCatching {
                            appContext.bindService(intent, connection, Context.BIND_AUTO_CREATE)
                        }.getOrDefault(false)
                        if (!started) {
                            connectionRequested = false
                            resolveBindWaiters(false)
                        }
                    }
                }
            }
        } ?: false
    }

    suspend fun startSession(
        engine: SpeechEngineType,
        language: CaptionLanguage,
        modelPath: String?,
        mode: String,
        listener: SpeechSessionListener,
    ): SpeechSession? {
        if (!ensureBound()) {
            listener.onError("Caption engine isn't available right now. Please try again.")
            return null
        }

        return withContext(Dispatchers.Main.immediate) {
            if (activeSession != null) {
                listener.onError("Another caption session is already running. Please stop it first.")
                return@withContext null
            }
            val messenger = hostMessenger
            if (messenger == null) {
                listener.onError("Caption engine isn't available right now. Please try again.")
                return@withContext null
            }

            val sessionId = nextSessionId++
            val session = SpeechSession(this@SpeechEngineClient, sessionId, listener)
            activeSession = session

            val data = Bundle().apply {
                putInt(SpeechProtocol.KEY_SESSION_ID, sessionId)
                putString(SpeechProtocol.KEY_ENGINE, engine.id)
                putString(SpeechProtocol.KEY_LANGUAGE, language.code)
                putString(SpeechProtocol.KEY_MODEL_PATH, modelPath)
                putString(SpeechProtocol.KEY_MODE, mode)
            }
            val message = Message.obtain(null, SpeechProtocol.MSG_START_SESSION).apply {
                this.data = data
                replyTo = incomingMessenger
            }
            try {
                messenger.send(message)
            } catch (_: RemoteException) {
                activeSession = null
                listener.onError("Caption engine isn't available right now. Please try again.")
                return@withContext null
            }
            session
        }
    }

    private fun sendToHost(what: Int, session: SpeechSession, configure: Bundle.() -> Unit = {}) {
        val messenger = hostMessenger ?: return
        val data = Bundle().apply {
            putInt(SpeechProtocol.KEY_SESSION_ID, session.sessionId)
            configure()
        }
        val message = Message.obtain(null, what).apply { this.data = data }
        try {
            messenger.send(message)
        } catch (_: RemoteException) {
            // Host died; onServiceDisconnected reports the failure to the listener.
        }
    }

    internal fun feed(session: SpeechSession, pcm: ByteArray) {
        if (activeSession !== session) return
        sendToHost(SpeechProtocol.MSG_FEED_AUDIO, session) {
            putByteArray(SpeechProtocol.KEY_AUDIO, pcm)
        }
    }

    internal fun finish(session: SpeechSession) {
        if (activeSession !== session) return
        sendToHost(SpeechProtocol.MSG_END_SESSION, session)
    }

    internal fun cancel(session: SpeechSession) {
        mainHandler.post {
            if (activeSession === session) {
                activeSession = null
                session.listener = null
                sendToHost(SpeechProtocol.MSG_CANCEL_SESSION, session)
            }
        }
    }

    private fun handleIncoming(message: Message) {
        if (message.what != SpeechProtocol.MSG_EVENT) return
        val data = message.data ?: return
        val sessionId = data.getInt(SpeechProtocol.KEY_SESSION_ID)
        val session = activeSession?.takeIf { it.sessionId == sessionId } ?: return
        val listener = session.listener ?: return

        when (data.getString(SpeechProtocol.KEY_EVENT)) {
            SpeechProtocol.EVENT_STARTED -> listener.onStarted()
            SpeechProtocol.EVENT_PARTIAL -> listener.onPartial(data.getString(SpeechProtocol.KEY_TEXT).orEmpty())
            SpeechProtocol.EVENT_PROGRESS -> listener.onProgress(data.getInt(SpeechProtocol.KEY_PROGRESS, 0))
            SpeechProtocol.EVENT_FINAL -> {
                val result = FinalSpeechResult(
                    text = data.getString(SpeechProtocol.KEY_TEXT).orEmpty(),
                    words = SpeechPayloadCodec.decodeWords(data.getString(SpeechProtocol.KEY_WORDS)),
                    segments = SpeechPayloadCodec.decodeSegments(
                        data.getString(SpeechProtocol.KEY_SEGMENTS),
                    ),
                    startMs = if (data.containsKey(SpeechProtocol.KEY_START_MS)) {
                        data.getLong(SpeechProtocol.KEY_START_MS)
                    } else {
                        null
                    },
                    endMs = if (data.containsKey(SpeechProtocol.KEY_END_MS)) {
                        data.getLong(SpeechProtocol.KEY_END_MS)
                    } else {
                        null
                    },
                )
                listener.onFinal(result)
            }

            SpeechProtocol.EVENT_DONE -> {
                activeSession = null
                session.listener = null
                listener.onDone()
            }

            SpeechProtocol.EVENT_ERROR -> {
                activeSession = null
                session.listener = null
                val messageText = data.getString(SpeechProtocol.KEY_MESSAGE)
                    ?: "Something went wrong while creating captions. Please try again."
                listener.onError(messageText)
            }
        }
    }

    fun shutdownHost() {
        mainHandler.post {
            val messenger = hostMessenger
            if (messenger != null) {
                runCatching { messenger.send(Message.obtain(null, SpeechProtocol.MSG_SHUTDOWN)) }
            }
        }
    }

    companion object {
        @Volatile
        private var instance: SpeechEngineClient? = null

        fun getInstance(context: Context): SpeechEngineClient {
            return instance ?: synchronized(this) {
                instance ?: SpeechEngineClient(context.applicationContext).also { instance = it }
            }
        }
    }
}

class SpeechSession internal constructor(
    private val client: SpeechEngineClient,
    val sessionId: Int,
    internal var listener: SpeechSessionListener?,
) {
    fun feed(pcm: ByteArray) = client.feed(this, pcm)

    fun finish() = client.finish(this)

    fun cancel() = client.cancel(this)
}
