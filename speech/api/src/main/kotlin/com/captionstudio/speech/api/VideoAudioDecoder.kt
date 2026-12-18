package com.captionstudio.speech.api

import android.content.Context
import android.media.AudioFormat
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import java.io.IOException

class CaptionDecodeException(message: String) : Exception(message)

/**
 * Decodes the first audio track of a video into 16 kHz mono PCM16 chunks and
 * streams them to [onPcm]. Runs on a background dispatcher.
 */
internal suspend fun decodeVideoAudioToPcm(
    context: Context,
    uri: Uri,
    onPcm: (ByteArray) -> Unit,
    onProgress: (Int) -> Unit,
) {
    val extractor = MediaExtractor()
    try {
        try {
            extractor.setDataSource(context, uri, null)
        } catch (_: SecurityException) {
            throw CaptionDecodeException("We can't open this video anymore. Please pick it again.")
        } catch (_: IOException) {
            throw CaptionDecodeException("We couldn't read that video. Please try another file.")
        } catch (_: Throwable) {
            throw CaptionDecodeException("We couldn't read that video. Please try another file.")
        }

        var trackIndex = -1
        var inputFormat: MediaFormat? = null
        for (index in 0 until extractor.trackCount) {
            val format = runCatching { extractor.getTrackFormat(index) }.getOrNull() ?: continue
            val mime = format.getString(MediaFormat.KEY_MIME).orEmpty()
            if (mime.startsWith("audio/")) {
                trackIndex = index
                inputFormat = format
                break
            }
        }
        if (trackIndex < 0 || inputFormat == null) {
            throw CaptionDecodeException("This video has no audio track to caption.")
        }
        extractor.selectTrack(trackIndex)

        val mime = inputFormat.getString(MediaFormat.KEY_MIME)
            ?: throw CaptionDecodeException("This video's audio format isn't supported.")
        var sampleRate = runCatching { inputFormat.getInteger(MediaFormat.KEY_SAMPLE_RATE) }
            .getOrDefault(SpeechAudio.SAMPLE_RATE)
            .coerceAtLeast(1)
        var channels = runCatching { inputFormat.getInteger(MediaFormat.KEY_CHANNEL_COUNT) }
            .getOrDefault(1)
            .coerceAtLeast(1)
        val durationUs = if (inputFormat.containsKey(MediaFormat.KEY_DURATION)) {
            runCatching { inputFormat.getLong(MediaFormat.KEY_DURATION) }.getOrDefault(0L)
        } else {
            0L
        }
        var pcmEncoding = AudioFormat.ENCODING_PCM_16BIT
        var resampler = Pcm16MonoResampler(sampleRate, channels)

        val codec = try {
            MediaCodec.createDecoderByType(mime)
        } catch (_: Throwable) {
            throw CaptionDecodeException("This video's audio format isn't supported.")
        }

        try {
            try {
                codec.configure(inputFormat, null, null, 0)
                codec.start()
            } catch (_: Throwable) {
                throw CaptionDecodeException(
                    "We couldn't read the audio from this video. Please try another file.",
                )
            }

            val bufferInfo = MediaCodec.BufferInfo()
            var inputDone = false
            var outputDone = false
            var emptyPolls = 0
            var lastProgress = -1
            var lastProgressAt = 0L

            while (!outputDone) {
                currentCoroutineContext().ensureActive()

                if (!inputDone) {
                    val inputIndex = codec.dequeueInputBuffer(10_000L)
                    if (inputIndex >= 0) {
                        val inputBuffer = codec.getInputBuffer(inputIndex)
                        if (inputBuffer == null) {
                            codec.queueInputBuffer(
                                inputIndex,
                                0,
                                0,
                                0L,
                                MediaCodec.BUFFER_FLAG_END_OF_STREAM,
                            )
                            inputDone = true
                        } else {
                            inputBuffer.clear()
                            val sampleSize = runCatching {
                                extractor.readSampleData(inputBuffer, 0)
                            }.getOrDefault(-1)
                            if (sampleSize < 0) {
                                codec.queueInputBuffer(
                                    inputIndex,
                                    0,
                                    0,
                                    0L,
                                    MediaCodec.BUFFER_FLAG_END_OF_STREAM,
                                )
                                inputDone = true
                            } else {
                                val presentationTimeUs = extractor.sampleTime.coerceAtLeast(0L)
                                codec.queueInputBuffer(
                                    inputIndex,
                                    0,
                                    sampleSize,
                                    presentationTimeUs,
                                    0,
                                )
                                runCatching { extractor.advance() }
                            }
                        }
                    }
                }

                val outputIndex = codec.dequeueOutputBuffer(bufferInfo, 10_000L)
                when {
                    outputIndex >= 0 -> {
                        if (bufferInfo.size > 0) {
                            val outputBuffer = codec.getOutputBuffer(outputIndex)
                            if (outputBuffer != null) {
                                outputBuffer.position(bufferInfo.offset)
                                outputBuffer.limit(bufferInfo.offset + bufferInfo.size)
                                val bytes = ByteArray(bufferInfo.size)
                                outputBuffer.get(bytes)
                                val shorts = when (pcmEncoding) {
                                    AudioFormat.ENCODING_PCM_FLOAT -> pcmFloatLeBytesToShorts(bytes)
                                    AudioFormat.ENCODING_PCM_8BIT -> pcm8BytesToShorts(bytes)
                                    else -> pcm16LeBytesToShorts(bytes)
                                }
                                val pcm = resampler.resample(shorts)
                                if (pcm.isNotEmpty()) onPcm(pcm)
                            }
                        }
                        codec.releaseOutputBuffer(outputIndex, false)
                        if (bufferInfo.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) {
                            outputDone = true
                        }
                        if (durationUs > 0L && bufferInfo.presentationTimeUs > 0L) {
                            val percent = ((bufferInfo.presentationTimeUs * 100L) / durationUs)
                                .toInt()
                                .coerceIn(0, 99)
                            val now = System.currentTimeMillis()
                            if (percent != lastProgress &&
                                (percent >= lastProgress + 1 || now - lastProgressAt > 350L)
                            ) {
                                lastProgress = percent
                                lastProgressAt = now
                                onProgress(percent)
                            }
                        }
                        emptyPolls = 0
                    }

                    outputIndex == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                        val outputFormat = codec.outputFormat
                        val newRate = runCatching {
                            outputFormat.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                        }.getOrDefault(sampleRate).coerceAtLeast(1)
                        val newChannels = runCatching {
                            outputFormat.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                        }.getOrDefault(channels).coerceAtLeast(1)
                        val newEncoding = if (outputFormat.containsKey(MediaFormat.KEY_PCM_ENCODING)) {
                            runCatching {
                                outputFormat.getInteger(MediaFormat.KEY_PCM_ENCODING)
                            }.getOrDefault(AudioFormat.ENCODING_PCM_16BIT)
                        } else {
                            AudioFormat.ENCODING_PCM_16BIT
                        }
                        if (newRate != sampleRate || newChannels != channels) {
                            sampleRate = newRate
                            channels = newChannels
                            resampler = Pcm16MonoResampler(sampleRate, channels)
                        }
                        pcmEncoding = newEncoding
                    }

                    outputIndex == MediaCodec.INFO_TRY_AGAIN_LATER -> {
                        emptyPolls += 1
                        if (inputDone && emptyPolls > 200) {
                            outputDone = true
                        }
                    }
                }
            }
            onProgress(99)
        } finally {
            runCatching { codec.stop() }
            runCatching { codec.release() }
        }
    } finally {
        runCatching { extractor.release() }
    }
}
