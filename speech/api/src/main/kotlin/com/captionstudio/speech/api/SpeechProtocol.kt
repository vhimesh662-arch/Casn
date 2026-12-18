package com.captionstudio.speech.api

/**
 * Wire protocol between the app process and the isolated :speech host process.
 */
object SpeechProtocol {
    const val ACTION_BIND_HOST = "com.captionstudio.speech.action.BIND_HOST"
    const val HOST_SERVICE_CLASS = "com.captionstudio.speech.host.SpeechHostService"

    const val MSG_START_SESSION = 1
    const val MSG_FEED_AUDIO = 2
    const val MSG_END_SESSION = 3
    const val MSG_CANCEL_SESSION = 4
    const val MSG_EVENT = 5
    const val MSG_SHUTDOWN = 6

    const val KEY_SESSION_ID = "session_id"
    const val KEY_ENGINE = "engine"
    const val KEY_LANGUAGE = "language"
    const val KEY_MODEL_PATH = "model_path"
    const val KEY_MODE = "mode"
    const val KEY_AUDIO_PATH = "audio_path"
    const val KEY_AUDIO = "audio"
    const val KEY_EVENT = "event"
    const val KEY_TEXT = "text"
    const val KEY_WORDS = "words"
    const val KEY_SEGMENTS = "segments"
    const val KEY_START_MS = "start_ms"
    const val KEY_END_MS = "end_ms"
    const val KEY_MESSAGE = "message"
    const val KEY_PROGRESS = "progress"

    const val EVENT_STARTED = "started"
    const val EVENT_PARTIAL = "partial"
    const val EVENT_FINAL = "final"
    const val EVENT_PROGRESS = "progress"
    const val EVENT_DONE = "done"
    const val EVENT_ERROR = "error"
    const val EVENT_RELEASED = "released"
    const val EVENT_SKIPPED = "skipped"
}

object SpeechMode {
    const val LIVE = "live"
    const val FILE = "file"
}
