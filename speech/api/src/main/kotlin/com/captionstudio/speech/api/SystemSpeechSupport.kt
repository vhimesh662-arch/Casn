package com.captionstudio.speech.api

import android.content.Context
import android.os.Build
import android.speech.SpeechRecognizer

object SystemSpeechSupport {
    /**
     * True only when the phone's built-in on-device recognizer is available.
     * Older devices fall back to downloadable offline packs instead of using a
     * network recognizer.
     */
    fun isBuiltInAvailable(context: Context): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return false
        return runCatching {
            SpeechRecognizer.isOnDeviceRecognitionAvailable(context)
        }.getOrDefault(false)
    }
}
