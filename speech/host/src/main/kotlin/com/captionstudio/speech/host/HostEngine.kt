package com.captionstudio.speech.host

import android.os.Handler
import com.captionstudio.core.model.CaptionLanguage
import com.captionstudio.core.model.RecognizedSegment
import com.captionstudio.core.model.RecognizedWord

internal interface HostCallbacks {
    fun onStarted()
    fun onPartial(text: String)
    fun onFinal(
        text: String,
        words: List<RecognizedWord> = emptyList(),
        segments: List<RecognizedSegment> = emptyList(),
    )
    fun onProgress(percent: Int)
    fun onDone()
    fun onError(message: String)
}

internal interface HostEngine {
    fun start()
    fun feed(pcm: ByteArray)
    fun finish()
    fun cancel()
}

internal fun HostCallbacks.dispatchOn(
    handler: Handler,
    block: (HostCallbacks) -> Unit,
) {
    handler.post { block(this) }
}

internal fun languageTag(language: CaptionLanguage): String = when (language) {
    CaptionLanguage.ENGLISH -> "en"
    CaptionLanguage.HINDI -> "hi"
}
