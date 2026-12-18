package com.captionstudio.speech.host

import android.content.Context
import android.media.AudioManager
import android.media.AudioRecordingConfiguration
import android.media.MediaRecorder
import android.os.Handler

/**
 * Watches for microphone captures that appear while Phone Voice is supposed to
 * be reading a decoded audio file. Some recognizers ignore the audio-source
 * extra and open the microphone instead; in that case the stage is skipped
 * rather than letting the recognizer listen to the room.
 *
 * Kept in its own class because [AudioManager.AudioRecordingCallback] only
 * exists on API 29+, while the host must still load on API 26+.
 */
internal class AndroidSpeechMicGuard(
    context: Context,
    private val handler: Handler,
    private val onUnexpectedMic: () -> Unit,
) {
    private val manager = context.applicationContext
        .getSystemService(Context.AUDIO_SERVICE) as? AudioManager
    private var initialSessionIds: Set<Int> = emptySet()
    private var registered = false

    private val callback = object : AudioManager.AudioRecordingCallback() {
        override fun onRecordingConfigChanged(configs: MutableList<AudioRecordingConfiguration>?) {
            val current = configs ?: return
            val unexpected = current.any { config ->
                isMicSource(config.getClientAudioSource()) &&
                    config.getClientAudioSessionId() !in initialSessionIds
            }
            if (unexpected) onUnexpectedMic()
        }
    }

    fun install() {
        val activeManager = manager ?: return
        val snapshot = runCatching {
            activeManager.getActiveRecordingConfigurations()
                .orEmpty()
                .filter { isMicSource(it.getClientAudioSource()) }
                .map { it.getClientAudioSessionId() }
                .toSet()
        }.getOrDefault(emptySet())
        initialSessionIds = snapshot
        try {
            activeManager.registerAudioRecordingCallback(callback, handler)
            registered = true
        } catch (_: Throwable) {
            registered = false
        }
    }

    fun uninstall() {
        if (!registered) return
        registered = false
        runCatching { manager?.unregisterAudioRecordingCallback(callback) }
        initialSessionIds = emptySet()
    }

    private fun isMicSource(source: Int): Boolean =
        source == MediaRecorder.AudioSource.MIC ||
            source == MediaRecorder.AudioSource.VOICE_RECOGNITION
}
