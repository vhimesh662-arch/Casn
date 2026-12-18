package com.captionstudio.data.models

import com.captionstudio.core.model.CaptionLanguage
import com.captionstudio.core.model.SpeechEngineType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class EngineAdvisorTest {

    private val capablePhone = DeviceProfile(
        totalRamBytes = 8L * 1024L * 1024L * 1024L,
        availableRamBytes = 4L * 1024L * 1024L * 1024L,
        freeStorageBytes = 8L * 1024L * 1024L * 1024L,
        thermalStatus = 0,
        isLowRam = false,
        canRunHeavyEngine = true,
        isOverheating = false,
    )

    private val modestPhone = DeviceProfile(
        totalRamBytes = 4L * 1024L * 1024L * 1024L,
        availableRamBytes = 1L * 1024L * 1024L * 1024L,
        freeStorageBytes = 8L * 1024L * 1024L * 1024L,
        thermalStatus = 0,
        isLowRam = false,
        canRunHeavyEngine = false,
        isOverheating = false,
    )

    private val hotPhone = capablePhone.copy(thermalStatus = 3, canRunHeavyEngine = false, isOverheating = true)

    private val whisperInstalled = mapOf("whisper-tiny" to ModelStatus.Installed)

    @Test
    fun liveWithBuiltInPrefersPhoneVoice() {
        val engine = EngineAdvisor.initialSelection(
            profile = capablePhone,
            isLive = true,
            builtInVoiceAvailable = true,
            language = CaptionLanguage.ENGLISH,
            states = emptyMap(),
        )
        assertEquals(SpeechEngineType.ANDROID_SPEECH, engine)
    }

    @Test
    fun videoWithCapablePhoneAndWhisperPrefersStudioAccuracy() {
        val engine = EngineAdvisor.initialSelection(
            profile = capablePhone,
            isLive = false,
            builtInVoiceAvailable = true,
            language = CaptionLanguage.ENGLISH,
            states = whisperInstalled,
        )
        assertEquals(SpeechEngineType.WHISPER, engine)
    }

    @Test
    fun videoWithoutWhisperInstalledPrefersLiteOffline() {
        val engine = EngineAdvisor.initialSelection(
            profile = capablePhone,
            isLive = false,
            builtInVoiceAvailable = true,
            language = CaptionLanguage.ENGLISH,
            states = emptyMap(),
        )
        assertEquals(SpeechEngineType.VOSK, engine)
    }

    @Test
    fun phoneVoiceIsLiveOnly() {
        val advice = EngineAdvisor.choices(
            profile = capablePhone,
            isLive = false,
            builtInVoiceAvailable = true,
            language = CaptionLanguage.ENGLISH,
            states = emptyMap(),
        ).first { it.engine == SpeechEngineType.ANDROID_SPEECH }
        assertFalse(advice.selectable)
        assertNull(advice.modelSpec)
        assertEquals("Only for live captions", advice.warning)
    }

    @Test
    fun modestPhoneWarnsForWhisperButKeepsItSelectable() {
        val advice = EngineAdvisor.choices(
            profile = modestPhone,
            isLive = false,
            builtInVoiceAvailable = false,
            language = CaptionLanguage.ENGLISH,
            states = emptyMap(),
        ).first { it.engine == SpeechEngineType.WHISPER }
        assertTrue(advice.selectable)
        assertTrue(advice.warning.orEmpty().contains("6 GB"))
    }

    @Test
    fun overheatingDisablesWhisper() {
        val advice = EngineAdvisor.choices(
            profile = hotPhone,
            isLive = false,
            builtInVoiceAvailable = false,
            language = CaptionLanguage.ENGLISH,
            states = emptyMap(),
        ).first { it.engine == SpeechEngineType.WHISPER }
        assertFalse(advice.selectable)
        assertTrue(advice.warning.orEmpty().contains("warm"))
    }

    @Test
    fun packMappingMatchesEngineAndLanguage() {
        assertEquals(
            "vosk-en",
            SpeechModelCatalog.modelFor(SpeechEngineType.VOSK, CaptionLanguage.ENGLISH)?.id,
        )
        assertEquals(
            "vosk-hi",
            SpeechModelCatalog.modelFor(SpeechEngineType.VOSK, CaptionLanguage.HINDI)?.id,
        )
        assertEquals(
            "whisper-tiny",
            SpeechModelCatalog.modelFor(SpeechEngineType.WHISPER, CaptionLanguage.HINDI)?.id,
        )
        assertNull(SpeechModelCatalog.modelFor(SpeechEngineType.ANDROID_SPEECH, CaptionLanguage.ENGLISH))
    }
}
