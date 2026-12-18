package com.captionstudio.speech.api

import android.media.AudioFormat
import java.io.ByteArrayOutputStream
import kotlin.math.floor
import kotlin.math.roundToInt

/**
 * Shared audio format for speech engines: 16 kHz, mono, signed 16-bit
 * little-endian PCM.
 */
object SpeechAudio {
    const val SAMPLE_RATE = 16_000
    const val BYTES_PER_SECOND = SAMPLE_RATE * 2
    const val CHANNEL_CONFIG = AudioFormat.CHANNEL_IN_MONO
    const val ENCODING = AudioFormat.ENCODING_PCM_16BIT
}

fun pcm16LeBytesToShorts(bytes: ByteArray, length: Int = bytes.size): ShortArray {
    val count = length / 2
    val out = ShortArray(count)
    var byteIndex = 0
    for (i in 0 until count) {
        val lo = bytes[byteIndex].toInt() and 0xFF
        val hi = bytes[byteIndex + 1].toInt() shl 8
        out[i] = (lo or hi).toShort()
        byteIndex += 2
    }
    return out
}

fun pcmFloatLeBytesToShorts(bytes: ByteArray, length: Int = bytes.size): ShortArray {
    val count = length / 4
    val out = ShortArray(count)
    var byteIndex = 0
    for (i in 0 until count) {
        val bits = (bytes[byteIndex].toInt() and 0xFF) or
            ((bytes[byteIndex + 1].toInt() and 0xFF) shl 8) or
            ((bytes[byteIndex + 2].toInt() and 0xFF) shl 16) or
            ((bytes[byteIndex + 3].toInt() and 0xFF) shl 24)
        val value = Float.fromBits(bits)
        out[i] = (value.coerceIn(-1f, 1f) * 32767f).roundToInt().toShort()
        byteIndex += 4
    }
    return out
}

fun pcm8BytesToShorts(bytes: ByteArray, length: Int = bytes.size): ShortArray {
    val out = ShortArray(length)
    for (i in 0 until length) {
        out[i] = (((bytes[i].toInt() and 0xFF) - 128) shl 8).toShort()
    }
    return out
}

/**
 * Streaming linear-interpolation resampler that converts arbitrary-rate PCM
 * into 16 kHz mono PCM16 bytes.
 */
class Pcm16MonoResampler(
    sourceRate: Int,
    channels: Int,
) {
    private val sourceRate = sourceRate.coerceAtLeast(1)
    private val channels = channels.coerceAtLeast(1)
    private val step = sourceRate.toDouble() / SpeechAudio.SAMPLE_RATE.toDouble()
    private var nextOutputIndex = 0.0
    private var totalInputFrames = 0L
    private var hasPrevious = false
    private var previousSample = 0

    fun resample(input: ShortArray): ByteArray {
        val frameCount = input.size / channels
        if (frameCount <= 0) return ByteArray(0)

        val mono = ShortArray(frameCount)
        for (frame in 0 until frameCount) {
            var sum = 0
            val base = frame * channels
            for (channel in 0 until channels) {
                sum += input[base + channel].toInt()
            }
            mono[frame] = (sum / channels).toShort()
        }

        val chunkStart = totalInputFrames
        val lastIndex = chunkStart + frameCount - 1
        val output = ByteArrayOutputStream((frameCount / step).toInt().coerceAtLeast(16) * 2)

        while (true) {
            val index = nextOutputIndex
            val lower = floor(index).toLong()
            val fraction = index - lower
            if (lower > lastIndex) break
            if (lower == lastIndex && fraction > 1e-9) break

            val s0 = sampleAt(lower, chunkStart, mono)
            val s1 = if (fraction <= 1e-9) s0 else sampleAt(lower + 1, chunkStart, mono)
            val mixed = s0 + (s1 - s0) * fraction
            val value = mixed.roundToInt().coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt())
            output.write(value and 0xFF)
            output.write((value ushr 8) and 0xFF)
            nextOutputIndex += step
        }

        previousSample = mono[frameCount - 1].toInt()
        hasPrevious = true
        totalInputFrames += frameCount
        return output.toByteArray()
    }

    private fun sampleAt(index: Long, chunkStart: Long, mono: ShortArray): Double {
        if (index >= chunkStart) {
            val position = (index - chunkStart).toInt()
            if (position in mono.indices) return mono[position].toDouble()
            return mono.lastOrNull()?.toDouble() ?: 0.0
        }
        return if (hasPrevious && index == chunkStart - 1L) {
            previousSample.toDouble()
        } else {
            previousSample.toDouble()
        }
    }
}
