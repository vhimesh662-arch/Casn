package com.captionstudio.speech.api

import com.captionstudio.core.model.RecognizedSegment
import com.captionstudio.core.model.RecognizedWord

data class FinalSpeechResult(
    val text: String,
    val words: List<RecognizedWord> = emptyList(),
    val segments: List<RecognizedSegment> = emptyList(),
    val startMs: Long? = null,
    val endMs: Long? = null,
)

interface SpeechSessionListener {
    fun onStarted() {}
    fun onPartial(text: String) {}
    fun onProgress(percent: Int) {}
    fun onFinal(result: FinalSpeechResult) {}
    fun onDone() {}
    fun onError(message: String) {}
    fun onSkipped(message: String) {}
}
