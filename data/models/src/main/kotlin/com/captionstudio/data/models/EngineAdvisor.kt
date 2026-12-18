package com.captionstudio.data.models

import com.captionstudio.core.model.CaptionLanguage
import com.captionstudio.core.model.SpeechEngineType

data class EngineAdvice(
    val engine: SpeechEngineType,
    val recommended: Boolean,
    val selectable: Boolean,
    val warning: String?,
    val modelSpec: SpeechModelSpec?,
)

/**
 * Picks sensible defaults for the current phone and explains the trade-offs in
 * plain language. The app always tells the user which option is recommended.
 */
object EngineAdvisor {

    fun recommend(
        profile: DeviceProfile,
        isLive: Boolean,
        builtInVoiceAvailable: Boolean,
        language: CaptionLanguage,
        states: Map<String, ModelStatus>,
    ): SpeechEngineType {
        if (isLive && builtInVoiceAvailable) return SpeechEngineType.ANDROID_SPEECH
        if (!isLive && profile.canRunHeavyEngine) {
            val whisper = SpeechModelCatalog.modelFor(SpeechEngineType.WHISPER, language)
            if (whisper != null && states[whisper.id] == ModelStatus.Installed) {
                return SpeechEngineType.WHISPER
            }
        }
        return SpeechEngineType.VOSK
    }

    fun choices(
        profile: DeviceProfile,
        isLive: Boolean,
        builtInVoiceAvailable: Boolean,
        language: CaptionLanguage,
        states: Map<String, ModelStatus>,
    ): List<EngineAdvice> {
        val recommended = recommend(profile, isLive, builtInVoiceAvailable, language, states)
        return SpeechEngineType.entries.map { engine ->
            val spec = SpeechModelCatalog.modelFor(engine, language)
            val selectable = when (engine) {
                SpeechEngineType.WHISPER -> !profile.isOverheating
                SpeechEngineType.ANDROID_SPEECH -> isLive && builtInVoiceAvailable
                SpeechEngineType.VOSK -> true
            }
            val warning = when {
                engine == SpeechEngineType.ANDROID_SPEECH && !isLive ->
                    "Only for live captions"
                engine == SpeechEngineType.ANDROID_SPEECH && !builtInVoiceAvailable ->
                    "Not available on this phone"
                engine == SpeechEngineType.WHISPER && profile.isOverheating ->
                    "Phone is warm — let it cool first"
                engine == SpeechEngineType.WHISPER && !profile.canRunHeavyEngine ->
                    "Needs 6 GB+ RAM — Lite pack recommended"
                else -> null
            }
            EngineAdvice(
                engine = engine,
                recommended = engine == recommended && selectable,
                selectable = selectable,
                warning = warning,
                modelSpec = spec,
            )
        }
    }

    fun initialSelection(
        profile: DeviceProfile,
        isLive: Boolean,
        builtInVoiceAvailable: Boolean,
        language: CaptionLanguage,
        states: Map<String, ModelStatus>,
    ): SpeechEngineType = recommend(profile, isLive, builtInVoiceAvailable, language, states)
}
