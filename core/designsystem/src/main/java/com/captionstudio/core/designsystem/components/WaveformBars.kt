package com.captionstudio.core.designsystem.components

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin

/**
 * Decorative audio waveform. When [active] is true the bars move as a smooth
 * loop; otherwise they rest in a soft arc so the component can also be used as
 * a static hero graphic.
 */
@Composable
fun WaveformBars(
    active: Boolean,
    modifier: Modifier = Modifier,
    barColor: Color = MaterialTheme.colorScheme.primary,
    barCount: Int = 28,
) {
    val transition = rememberInfiniteTransition(label = "waveform")
    val phase by transition.animateFloat(
        initialValue = 0f,
        targetValue = (PI * 2.0).toFloat(),
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 1800, easing = LinearEasing),
            repeatMode = RepeatMode.Restart,
        ),
        label = "waveformPhase",
    )

    Canvas(modifier = modifier) {
        if (barCount <= 0 || size.width <= 0f || size.height <= 0f) return@Canvas

        val gap = size.width / (barCount * 1.7f)
        val barWidth = gap * 0.7f
        val totalWidth = barCount * barWidth + (barCount - 1) * gap
        val startX = (size.width - totalWidth) / 2f
        val centerBar = (barCount - 1) / 2f

        for (index in 0 until barCount) {
            val strength = if (active) {
                val waveA = sin(phase + index * 0.55f) * 0.5f + 0.5f
                val waveB = sin(phase * 0.62f + index * 0.92f) * 0.5f + 0.5f
                val edgeFade = 1f - (abs(index - centerBar) / centerBar.coerceAtLeast(1f)) * 0.35f
                (0.2f + 0.72f * (waveA * 0.58f + waveB * 0.42f)) * edgeFade
            } else {
                val distance = abs(index - centerBar) / centerBar.coerceAtLeast(1f)
                0.2f + 0.46f * (1f - distance)
            }

            val barHeight = (size.height * strength.coerceIn(0.14f, 1f)).coerceAtLeast(barWidth)
            val x = startX + index * (barWidth + gap)
            val y = (size.height - barHeight) / 2f

            drawRoundRect(
                color = barColor,
                topLeft = Offset(x, y),
                size = Size(barWidth, barHeight),
                cornerRadius = CornerRadius(barWidth / 2f, barWidth / 2f),
            )
        }
    }
}
