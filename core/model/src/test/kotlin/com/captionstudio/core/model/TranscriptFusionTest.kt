package com.captionstudio.core.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TranscriptFusionTest {

    @Test
    fun majorityAgreementWinsAndKeepsAlternatives() {
        val result = TranscriptFusion.fuse(
            transcripts = listOf(
                EngineTranscript(
                    engine = SpeechEngineType.WHISPER,
                    words = listOf(
                        RecognizedWord("Hello", 0, 300, 0.9f),
                        RecognizedWord("world", 350, 750, 0.8f),
                    ),
                ),
                EngineTranscript(
                    engine = SpeechEngineType.VOSK,
                    words = listOf(
                        RecognizedWord("hello", 20, 280, 0.7f),
                        RecognizedWord("word", 360, 720, 0.6f),
                    ),
                ),
                EngineTranscript(
                    engine = SpeechEngineType.ANDROID_SPEECH,
                    words = listOf(
                        RecognizedWord("hello", 0, 250, 0.85f),
                        RecognizedWord("world", 400, 700, 0.85f),
                    ),
                ),
            ),
            language = CaptionLanguage.ENGLISH,
        )

        assertEquals(2, result.words.size)
        assertEquals("Hello", result.words[0].text.removeSuffix(".").removeSuffix(","))
        assertEquals("world", result.words[1].text.removeSuffix("."))
        assertEquals(3, result.words[0].agreement)
        assertEquals(2, result.words[1].agreement)
        assertTrue(result.words[1].alternatives.any { it == "word" })
        assertFalse(result.words[0].uncertain)
        assertEquals("Hello world.", result.cues.joinToString(" ") { it.text })
        assertEquals(2, result.diagnostics.agreedWords)
    }

    @Test
    fun segmentOnlyTranscriptsFallBackToProportionalWordTimings() {
        val result = TranscriptFusion.fuse(
            transcripts = listOf(
                EngineTranscript(
                    engine = SpeechEngineType.VOSK,
                    segments = listOf(
                        RecognizedSegment("alpha beta gamma", 1_000L, 2_500L),
                    ),
                ),
            ),
            language = CaptionLanguage.ENGLISH,
        )

        assertEquals(3, result.words.size)
        assertEquals(1_000L, result.words.first().startMs)
        assertEquals(2_500L, result.words.last().endMs)
        for (index in 1 until result.words.size) {
            assertTrue(result.words[index].startMs >= result.words[index - 1].startMs)
            assertTrue(result.words[index].endMs >= result.words[index].startMs)
        }
        assertTrue(result.cues.isNotEmpty())
        assertEquals("Alpha beta gamma.", result.cues.joinToString(" ") { it.text })
    }

    @Test
    fun timestampsAreMadeMonotonic() {
        val result = TranscriptFusion.fuse(
            transcripts = listOf(
                EngineTranscript(
                    engine = SpeechEngineType.WHISPER,
                    words = listOf(
                        RecognizedWord("one", 2_000, 1_500, 0.9f),
                        RecognizedWord("two", 1_000, 1_200, 0.9f),
                        RecognizedWord("three", 1_800, 2_100, 0.9f),
                    ),
                ),
            ),
            language = CaptionLanguage.ENGLISH,
        )

        assertEquals(3, result.words.size)
        for (index in result.words.indices) {
            val word = result.words[index]
            assertTrue(word.endMs >= word.startMs + 60L)
            if (index > 0) {
                assertTrue(word.startMs >= result.words[index - 1].startMs)
            }
        }
    }

    @Test
    fun repeatedSingleEngineHallucinationIsRemoved() {
        val result = TranscriptFusion.fuse(
            transcripts = listOf(
                EngineTranscript(
                    engine = SpeechEngineType.WHISPER,
                    words = listOf(
                        RecognizedWord("the", 0, 200, 0.9f),
                        RecognizedWord("cat", 250, 500, 0.9f),
                        RecognizedWord("sat", 550, 800, 0.9f),
                    ),
                ),
                EngineTranscript(
                    engine = SpeechEngineType.VOSK,
                    words = listOf(
                        RecognizedWord("the", 10, 190, 0.8f),
                        RecognizedWord("the", 200, 240, 0.3f),
                        RecognizedWord("cat", 260, 480, 0.8f),
                        RecognizedWord("sat", 560, 780, 0.8f),
                    ),
                ),
            ),
            language = CaptionLanguage.ENGLISH,
        )

        val joined = result.words.joinToString(" ") { it.text }.lowercase()
        assertEquals(1, Regex("\\bthe\\b").findAll(joined).count())
        assertEquals(3, result.words.size)
        assertTrue(result.diagnostics.discardedRepeatedWords >= 1)
    }

    @Test
    fun singleEngineAcrossMultipleEnginesIsMarkedUncertain() {
        val result = TranscriptFusion.fuse(
            transcripts = listOf(
                EngineTranscript(
                    engine = SpeechEngineType.WHISPER,
                    words = listOf(
                        RecognizedWord("please", 0, 200, 0.9f),
                        RecognizedWord("send", 250, 500, 0.9f),
                        RecognizedWord("it", 550, 700, 0.9f),
                        RecognizedWord("today", 750, 1_000, 0.9f),
                    ),
                ),
                EngineTranscript(
                    engine = SpeechEngineType.VOSK,
                    words = listOf(
                        RecognizedWord("please", 0, 200, 0.9f),
                        RecognizedWord("send", 250, 500, 0.9f),
                        RecognizedWord("today", 750, 1_000, 0.9f),
                    ),
                ),
            ),
            language = CaptionLanguage.ENGLISH,
        )

        val itWord = result.words.first { it.text.trimEnd('.', ',') == "it" }
        assertTrue(itWord.uncertain)
        assertEquals(1, itWord.agreement)
        assertTrue(result.words[0].sources.containsAll(listOf(SpeechEngineType.WHISPER, SpeechEngineType.VOSK)))
        assertTrue(result.diagnostics.uncertainWords >= 1)
    }

    @Test
    fun closeDisagreementIsMarkedUncertainAndAlternativesPreserved() {
        val result = TranscriptFusion.fuse(
            transcripts = listOf(
                EngineTranscript(
                    engine = SpeechEngineType.WHISPER,
                    words = listOf(RecognizedWord("four", 0, 300, 0.65f)),
                ),
                EngineTranscript(
                    engine = SpeechEngineType.VOSK,
                    words = listOf(RecognizedWord("for", 10, 290, 0.65f)),
                ),
            ),
            language = CaptionLanguage.ENGLISH,
        )

        assertEquals(1, result.words.size)
        assertTrue(result.words[0].uncertain)
        assertTrue(result.words[0].alternatives.isNotEmpty())
    }

    @Test
    fun hindiOutputUsesDandaAndPreservesDevanagari() {
        val result = TranscriptFusion.fuse(
            transcripts = listOf(
                EngineTranscript(
                    engine = SpeechEngineType.WHISPER,
                    words = listOf(
                        RecognizedWord("नमस्ते", 0, 400, 0.9f),
                        RecognizedWord("दोस्तों", 450, 900, 0.85f),
                    ),
                ),
            ),
            language = CaptionLanguage.HINDI,
        )

        assertEquals("नमस्ते दोस्तों।", result.cues.joinToString(" ") { it.text })
        assertEquals("नमस्तेदोस्तों", TranscriptFusion.normalizeKey("नमस्ते दोस्तों।"))
    }

    @Test
    fun wrongScriptWordsAreDroppedForChosenLanguage() {
        val hindiResult = TranscriptFusion.fuse(
            transcripts = listOf(
                EngineTranscript(
                    engine = SpeechEngineType.ANDROID_SPEECH,
                    words = listOf(
                        RecognizedWord("hello", 0, 300, 0.8f),
                        RecognizedWord("namaste", 350, 700, 0.8f),
                    ),
                ),
                EngineTranscript(
                    engine = SpeechEngineType.VOSK,
                    words = listOf(
                        RecognizedWord("नमस्ते", 0, 400, 0.9f),
                        RecognizedWord("दोस्तों", 450, 900, 0.85f),
                    ),
                ),
            ),
            language = CaptionLanguage.HINDI,
        )
        val hindiJoined = hindiResult.words.joinToString(" ") { it.text }.lowercase()
        assertFalse(hindiJoined.contains("hello"))
        assertFalse(hindiJoined.contains("namaste"))
        assertTrue(hindiJoined.contains("नमस्ते"))

        val englishResult = TranscriptFusion.fuse(
            transcripts = listOf(
                EngineTranscript(
                    engine = SpeechEngineType.VOSK,
                    words = listOf(
                        RecognizedWord("नमस्ते", 0, 400, 0.9f),
                        RecognizedWord("hello", 450, 700, 0.85f),
                    ),
                ),
            ),
            language = CaptionLanguage.ENGLISH,
        )
        val englishJoined = englishResult.words.joinToString(" ") { it.text }.lowercase()
        assertFalse(englishJoined.contains("नमस्ते"))
        assertTrue(englishJoined.contains("hello"))
    }

    @Test
    fun emptyInputsReturnEmptyResult() {
        val result = TranscriptFusion.fuse(emptyList(), CaptionLanguage.ENGLISH)
        assertTrue(result.words.isEmpty())
        assertTrue(result.cues.isEmpty())
        assertEquals(0, result.diagnostics.uncertainWords)
    }

    @Test
    fun longInputsUseLinearMemoryAlignment() {
        val whisperWords = (0 until 900).map { index ->
            RecognizedWord("word$index", index * 200L, index * 200L + 150L, 0.9f)
        }
        val voskWords = whisperWords.map { word ->
            RecognizedWord(word.word, word.startMs + 10, word.endMs + 10, 0.8f)
        }
        val result = TranscriptFusion.fuse(
            transcripts = listOf(
                EngineTranscript(engine = SpeechEngineType.WHISPER, words = whisperWords),
                EngineTranscript(engine = SpeechEngineType.VOSK, words = voskWords),
            ),
            language = CaptionLanguage.ENGLISH,
        )
        assertEquals(900, result.words.size)
        assertTrue(result.cues.isNotEmpty())
    }
}
