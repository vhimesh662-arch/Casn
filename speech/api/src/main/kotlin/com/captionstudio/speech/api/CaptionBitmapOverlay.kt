package com.captionstudio.speech.api

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.text.TextPaint
import android.text.TextUtils
import androidx.media3.common.OverlaySettings
import androidx.media3.common.util.Size
import androidx.media3.common.util.UnstableApi
import androidx.media3.effect.BitmapOverlay
import androidx.media3.effect.StaticOverlaySettings
import com.captionstudio.core.model.CaptionCue
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Media3 overlay that draws the final caption cue near the bottom of each
 * video frame. Two bitmap buffers are alternated on cue changes so the
 * underlying GL texture uploads fresh pixels without allocating bitmaps per
 * frame. The overlay is scaled to cover the full frame so captions stay in
 * the same relative position for landscape and portrait videos.
 */
@androidx.annotation.OptIn(UnstableApi::class)
internal class CaptionBitmapOverlay(
    private val cues: List<CaptionCue>,
) : BitmapOverlay() {

    private var frameWidth = 0
    private var frameHeight = 0
    private var bitmapWidth = 0
    private var bitmapHeight = 0
    private val buffers = arrayOfNulls<Bitmap>(2)
    private var currentSlot = 0
    private var drawnCueIndex = UNINITIALIZED
    private var overlaySettings: OverlaySettings = StaticOverlaySettings.Builder().build()

    override fun configure(videoSize: Size) {
        val newWidth = videoSize.width.coerceAtLeast(1)
        val newHeight = videoSize.height.coerceAtLeast(1)
        if (newWidth == frameWidth && newHeight == frameHeight && buffers[0] != null) return

        recycleBuffers()
        frameWidth = newWidth
        frameHeight = newHeight
        val maxDimension = MAX_BITMAP_DIMENSION.toFloat()
        val factor = min(1f, maxDimension / max(newWidth, newHeight).toFloat())
        bitmapWidth = max(1, (newWidth * factor).roundToInt())
        bitmapHeight = max(1, (newHeight * factor).roundToInt())
        buffers[0] = Bitmap.createBitmap(bitmapWidth, bitmapHeight, Bitmap.Config.ARGB_8888)
        buffers[1] = Bitmap.createBitmap(bitmapWidth, bitmapHeight, Bitmap.Config.ARGB_8888)
        overlaySettings = StaticOverlaySettings.Builder()
            .setScale(
                newWidth.toFloat() / bitmapWidth.toFloat(),
                newHeight.toFloat() / bitmapHeight.toFloat(),
            )
            .setBackgroundFrameAnchor(0f, 0f)
            .setOverlayFrameAnchor(0f, 0f)
            .build()
        currentSlot = 0
        drawnCueIndex = UNINITIALIZED
    }

    override fun getBitmap(presentationTimeUs: Long): Bitmap {
        if (buffers[0] == null) {
            configure(Size(1280, 720))
        }
        val timeMs = presentationTimeUs / 1000L
        val cueIndex = activeCueIndex(timeMs)
        if (cueIndex == drawnCueIndex && buffers[currentSlot] != null) {
            return buffers[currentSlot]!!
        }
        currentSlot = 1 - currentSlot
        val target = buffers[currentSlot] ?: Bitmap.createBitmap(
            bitmapWidth.coerceAtLeast(1),
            bitmapHeight.coerceAtLeast(1),
            Bitmap.Config.ARGB_8888,
        ).also { buffers[currentSlot] = it }
        target.eraseColor(Color.TRANSPARENT)
        if (cueIndex >= 0) {
            drawCue(target, cues[cueIndex])
        }
        drawnCueIndex = cueIndex
        return target
    }

    override fun getOverlaySettings(presentationTimeUs: Long): OverlaySettings = overlaySettings

    override fun release() {
        super.release()
        recycleBuffers()
    }

    private fun recycleBuffers() {
        for (index in buffers.indices) {
            val bitmap = buffers[index]
            buffers[index] = null
            if (bitmap != null && !bitmap.isRecycled) {
                runCatching { bitmap.recycle() }
            }
        }
    }

    private fun activeCueIndex(timeMs: Long): Int {
        if (cues.isEmpty()) return -1
        var low = 0
        var high = cues.size - 1
        var found = -1
        while (low <= high) {
            val mid = (low + high) ushr 1
            if (cues[mid].startMs <= timeMs) {
                found = mid
                low = mid + 1
            } else {
                high = mid - 1
            }
        }
        if (found < 0) return -1
        val cue = cues[found]
        return if (timeMs < cue.endMs) found else -1
    }

    private fun drawCue(bitmap: Bitmap, cue: CaptionCue) {
        val text = cue.text.trim()
        if (text.isEmpty()) return
        val canvas = Canvas(bitmap)
        val width = bitmap.width.toFloat()
        val height = bitmap.height.toFloat()
        val shortSide = min(width, height)
        val marginX = width * 0.06f
        val bottomMargin = height * 0.065f
        val maxTextWidth = (width - marginX * 2f).coerceAtLeast(1f)
        val baseTextSize = (shortSide * 0.062f).coerceAtLeast(14f)
        val minTextSize = baseTextSize * 0.72f

        val textPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG).apply {
            color = Color.WHITE
            typeface = Typeface.DEFAULT_BOLD
            textAlign = Paint.Align.CENTER
        }
        var textSize = baseTextSize
        var lines = layoutLines(text, textPaint, textSize, maxTextWidth)
        while (lines.size > MAX_LINES && textSize > minTextSize) {
            textSize *= 0.9f
            lines = layoutLines(text, textPaint, textSize, maxTextWidth)
        }
        if (lines.isEmpty()) return
        if (lines.size > MAX_LINES) {
            lines = trimToLines(text, textPaint, textSize, maxTextWidth, MAX_LINES)
        }
        if (lines.isEmpty()) return

        val lineSpacing = 1.16f
        val fontMetrics = textPaint.fontMetrics
        val lineHeight = (fontMetrics.descent - fontMetrics.ascent) * lineSpacing
        val blockHeight = lineHeight * lines.size
        val padX = textSize * 0.65f
        val padY = textSize * 0.38f
        val blockBottom = height - bottomMargin
        val backgroundTop = (blockBottom - blockHeight - padY * 2f).coerceAtLeast(0f)
        val widestLine = lines.maxOf { textPaint.measureText(it) }
        val blockWidth = min(width - marginX * 2f, widestLine + padX * 2f)
        val backgroundLeft = (width - blockWidth) / 2f
        val backgroundRight = backgroundLeft + blockWidth
        val cornerRadius = textSize * 0.38f

        val backgroundPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.argb(190, 0, 0, 0)
            style = Paint.Style.FILL
        }
        canvas.drawRoundRect(
            RectF(backgroundLeft, backgroundTop, backgroundRight, blockBottom),
            cornerRadius,
            cornerRadius,
            backgroundPaint,
        )

        textPaint.textSize = textSize
        textPaint.setShadowLayer(textSize * 0.07f, 0f, textSize * 0.05f, Color.argb(170, 0, 0, 0))
        val firstBaseline = backgroundTop + padY - fontMetrics.ascent
        for ((index, line) in lines.withIndex()) {
            val baseline = firstBaseline + index * lineHeight
            canvas.drawText(line, width / 2f, baseline, textPaint)
        }
    }

    private fun layoutLines(
        text: String,
        paint: Paint,
        textSize: Float,
        maxWidth: Float,
    ): List<String> {
        paint.textSize = textSize
        val words = text.split(Regex("\\s+")).filter { it.isNotEmpty() }
        if (words.isEmpty()) return emptyList()
        val lines = ArrayList<String>()
        var current = StringBuilder()
        for (rawWord in words) {
            var word = rawWord
            while (word.isNotEmpty()) {
                if (current.isEmpty()) {
                    if (paint.measureText(word) <= maxWidth) {
                        current.append(word)
                        word = ""
                    } else {
                        var cut = word.length - 1
                        while (cut > 1 && paint.measureText(word.substring(0, cut)) > maxWidth) {
                            cut -= 1
                        }
                        lines.add(word.substring(0, cut.coerceAtLeast(1)))
                        word = word.substring(cut.coerceAtLeast(1))
                    }
                } else {
                    val candidate = "${current} $word"
                    if (paint.measureText(candidate) <= maxWidth) {
                        current.append(' ').append(word)
                        word = ""
                    } else {
                        lines.add(current.toString())
                        current = StringBuilder()
                    }
                }
            }
        }
        if (current.isNotEmpty()) lines.add(current.toString())
        return lines
    }

    private fun trimToLines(
        text: String,
        paint: Paint,
        textSize: Float,
        maxWidth: Float,
        maxLines: Int,
    ): List<String> {
        val all = layoutLines(text, paint, textSize, maxWidth)
        if (all.size <= maxLines) return all
        val kept = all.take(maxLines - 1).toMutableList()
        val remainder = all.drop(maxLines - 1).joinToString(" ")
        val paintForEllipsis = TextPaint(paint).apply { this.textSize = textSize }
        val ellipsized = TextUtils.ellipsize(
            remainder,
            paintForEllipsis,
            maxWidth,
            TextUtils.TruncateAt.END,
        ).toString()
        if (ellipsized.isNotEmpty()) kept.add(ellipsized)
        return kept
    }

    companion object {
        private const val MAX_BITMAP_DIMENSION = 1280
        private const val MAX_LINES = 3
        private const val UNINITIALIZED = -2
    }
}
