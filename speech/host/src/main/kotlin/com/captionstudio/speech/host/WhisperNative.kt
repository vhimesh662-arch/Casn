package com.captionstudio.speech.host

/**
 * JNI bridge to the bundled whisper.cpp build (see src/main/cpp). Only loaded
 * when the Studio Accuracy engine is used in the isolated speech process.
 */
internal object WhisperNative {
    init {
        System.loadLibrary("whisper_jni")
    }

    external fun nativeInit(modelPath: String): Long

    external fun nativeFree(contextPtr: Long)

    external fun nativeTranscribe(
        contextPtr: Long,
        samples: FloatArray,
        languageTag: String,
    ): String?
}
