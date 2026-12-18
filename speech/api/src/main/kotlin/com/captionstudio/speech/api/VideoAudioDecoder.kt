package com.captionstudio.speech.api

import android.content.Context
import android.media.AudioFormat
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMetadataRetriever
import android.net.Uri
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.IOException

class CaptionDecodeException(message: String) : Exception(message)

internal data class DecodedVideoAudio(
    val file: File,
    val durationMs: Long,
)

/**
 * Owns the transient audio cache shared by the video engines. The original
 * video is never modified; its decoded 16 kHz mono PCM16 audio is decoded once
 * into this cache and reused for all three engines.
 */
internal object VideoAudioCache {
    private const val AUDIO_DIR = "caption-audio"
    private const val EXPORT_TEMP_DIR = "caption-export"

    fun audioDir(context: Context): File = File(context.cacheDir, AUDIO_DIR)

    fun exportTempDir(context: Context): File = File(context.cacheDir, EXPORT_TEMP_DIR)

    fun newAudioFile(context: Context): File {
        val dir = audioDir(context)
        dir.mkdirs()
        return File(dir, "audio-${System.currentTimeMillis()}-${System.nanoTime()}.pcm")
    }

    /**
     * Removes decoded audio and unfinished export files left behind by an
     * earlier run or a killed process. Finished exports live in filesDir.
     */
    fun sweep(context: Context) {
        runCatching { audioDir(context).listFiles()?.forEach { it.deleteRecursively() } }
        runCatching { exportTempDir(context).listFiles()?.forEach { it.deleteRecursively() } }
    }
}

/**
 * Decodes the first audio track of a video once into a cache file as 16 kHz
 * mono PCM16. Runs on a background dispatcher and reports 0..100 progress.
 */
internal suspend fun decodeVideoAudioToCache(
    context: Context,
    uri: Uri,
    shouldCancel: () -> Boolean = { false },
    onProgress: (Int) -> Unit,
): DecodedVideoAudio {
    val outputFile = VideoAudioCache.newAudioFile(context)
    val extractor = MediaExtractor()
    var codec: MediaCodec? = null
    var output: BufferedOutputStream? = null
    var succeeded = false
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
        var durationUs = if (inputFormat.containsKey(MediaFormat.KEY_DURATION)) {
            runCatching { inputFormat.getLong(MediaFormat.KEY_DURATION) }.getOrDefault(0L)
        } else {
            0L
        }
        if (durationUs <= 0L) {
            durationUs = readDurationUs(context, uri)
        }
        var pcmEncoding = AudioFormat.ENCODING_PCM_16BIT
        var resampler = Pcm16MonoResampler(sampleRate, channels)

        val decoder = try {
            MediaCodec.createDecoderByType(mime)
        } catch (_: Throwable) {
            throw CaptionDecodeException("This video's audio format isn't supported.")
        }
        codec = decoder

        try {
            decoder.configure(inputFormat, null, null, 0)
            decoder.start()
        } catch (_: Throwable) {
            throw CaptionDecodeException(
                "We couldn't read the audio from this video. Please try another file.",
            )
        }

        val stream = BufferedOutputStream(FileOutputStream(outputFile), 64 * 1024)
        output = stream
        val bufferInfo = MediaCodec.BufferInfo()
        var inputDone = false
        var outputDone = false
        var emptyPolls = 0
        var totalBytes = 0L
        var lastProgress = -1
        var lastProgressAt = 0L

        onProgress(0)

        while (!outputDone) {
            if (shouldCancel()) throw CancellationException("cancelled")
            currentCoroutineContext().ensureActive()

            if (!inputDone) {
                val inputIndex = decoder.dequeueInputBuffer(10_000L)
                if (inputIndex >= 0) {
                    val inputBuffer = decoder.getInputBuffer(inputIndex)
                    if (inputBuffer == null) {
                        decoder.queueInputBuffer(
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
                            decoder.queueInputBuffer(
                                inputIndex,
                                0,
                                0,
                                0L,
                                MediaCodec.BUFFER_FLAG_END_OF_STREAM,
                            )
                            inputDone = true
                        } else {
                            val presentationTimeUs = extractor.sampleTime.coerceAtLeast(0L)
                            decoder.queueInputBuffer(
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

            val outputIndex = decoder.dequeueOutputBuffer(bufferInfo, 10_000L)
            when {
                outputIndex >= 0 -> {
                    if (bufferInfo.size > 0) {
                        val outputBuffer = decoder.getOutputBuffer(outputIndex)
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
                            if (pcm.isNotEmpty()) {
                                stream.write(pcm)
                                totalBytes += pcm.size.toLong()
                            }
                        }
                    }
                    decoder.releaseOutputBuffer(outputIndex, false)
                    if (bufferInfo.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) {
                        outputDone = true
                    }
                    if (durationUs > 0L && bufferInfo.presentationTimeUs > 0L) {
                        val percent = ((bufferInfo.presentationTimeUs * 100L) / durationUs)
                            .toInt()
                            .coerceIn(0, 99)
                        val now = System.currentTimeMillis()
                        if (percent != lastProgress &&
                            (percent >= lastProgress + 1 || now - lastProgressAt > 250L)
                        ) {
                            lastProgress = percent
                            lastProgressAt = now
                            onProgress(percent)
                        }
                    }
                    emptyPolls = 0
                }

                outputIndex == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                    val outputFormat = decoder.outputFormat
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

        runCatching { stream.flush() }
        runCatching { stream.close() }
        output = null

        if (shouldCancel()) throw CancellationException("cancelled")
        if (totalBytes <= 0L) {
            throw CaptionDecodeException("This video has no audio to caption.")
        }
        onProgress(100)
        val durationMs = if (durationUs > 0L) {
            durationUs / 1000L
        } else {
            (totalBytes * 1000L) / SpeechAudio.BYTES_PER_SECOND
        }
        succeeded = true
        return DecodedVideoAudio(
            file = outputFile,
            durationMs = durationMs.coerceAtLeast(0L),
        )
    } finally {
        runCatching { output?.close() }
        val activeCodec = codec
        if (activeCodec != null) {
            runCatching { activeCodec.stop() }
            runCatching { activeCodec.release() }
        }
        runCatching { extractor.release() }
        if (!succeeded) {
            runCatching { outputFile.delete() }
        }
    }
}

private fun readDurationUs(context: Context, uri: Uri): Long {
    val retriever = MediaMetadataRetriever()
    return try {
        retriever.setDataSource(context, uri)
        val durationMs = retriever
            .extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)
            ?.toLongOrNull()
            ?.coerceAtLeast(0L)
            ?: 0L
        durationMs * 1000L
    } catch (_: Throwable) {
        0L
    } finally {
        runCatching { retriever.release() }
    }
}
