package com.captionstudio.speech.api

import com.captionstudio.core.model.RecognizedSegment
import com.captionstudio.core.model.RecognizedWord
import org.json.JSONArray
import org.json.JSONObject

/**
 * Encodes word-level results compactly so they can travel inside a Messenger
 * Bundle without exceeding the binder transaction size limit.
 */
object SpeechPayloadCodec {
    fun encodeWords(words: List<RecognizedWord>): String {
        val array = JSONArray()
        for (word in words) {
            array.put(
                JSONObject()
                    .put("w", word.word)
                    .put("s", word.startMs)
                    .put("e", word.endMs)
                    .put("c", word.confidence.toDouble()),
            )
        }
        return array.toString()
    }

    fun decodeWords(json: String?): List<RecognizedWord> {
        if (json.isNullOrBlank()) return emptyList()
        return runCatching {
            val array = JSONArray(json)
            val result = ArrayList<RecognizedWord>(array.length())
            for (index in 0 until array.length()) {
                val item = array.optJSONObject(index) ?: continue
                val word = item.optString("w").trim()
                if (word.isEmpty()) continue
                result += RecognizedWord(
                    word = word,
                    startMs = item.optLong("s", 0L),
                    endMs = item.optLong("e", 0L),
                    confidence = item.optDouble("c", 1.0).toFloat(),
                )
            }
            result
        }.getOrDefault(emptyList())
    }

    fun encodeSegments(segments: List<RecognizedSegment>): String {
        val array = JSONArray()
        for (segment in segments) {
            array.put(
                JSONObject()
                    .put("t", segment.text)
                    .put("s", segment.startMs)
                    .put("e", segment.endMs),
            )
        }
        return array.toString()
    }

    fun decodeSegments(json: String?): List<RecognizedSegment> {
        if (json.isNullOrBlank()) return emptyList()
        return runCatching {
            val array = JSONArray(json)
            val result = ArrayList<RecognizedSegment>(array.length())
            for (index in 0 until array.length()) {
                val item = array.optJSONObject(index) ?: continue
                val text = item.optString("t").trim()
                if (text.isEmpty()) continue
                result += RecognizedSegment(
                    text = text,
                    startMs = item.optLong("s", 0L),
                    endMs = item.optLong("e", 0L),
                )
            }
            result
        }.getOrDefault(emptyList())
    }
}
