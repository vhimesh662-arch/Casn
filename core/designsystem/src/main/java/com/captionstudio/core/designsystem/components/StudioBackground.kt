package com.captionstudio.core.designsystem.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import com.captionstudio.core.designsystem.theme.StudioTheme

/**
 * Shared app background: a soft vertical wash with two subtle ambient glows.
 * It stays out of the way of content while giving every screen a consistent
 * visual identity in both light and dark themes.
 */
@Composable
fun StudioBackground(
    modifier: Modifier = Modifier,
    content: @Composable BoxScope.() -> Unit,
) {
    val colors = StudioTheme.colors

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(
                Brush.verticalGradient(
                    colors = listOf(colors.backgroundTop, colors.backgroundBottom),
                ),
            ),
    ) {
        Canvas(modifier = Modifier.matchParentSize()) {
            val width = size.width
            val height = size.height
            if (width <= 0f || height <= 0f) return@Canvas

            val topGlowCenter = Offset(width * 0.94f, height * 0.04f)
            val topGlowRadius = width * 0.72f
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(
                        colors.glowPrimary.copy(alpha = 0.22f),
                        Color.Transparent,
                    ),
                    center = topGlowCenter,
                    radius = topGlowRadius,
                ),
                radius = topGlowRadius,
                center = topGlowCenter,
            )

            val sideGlowCenter = Offset(width * 0.02f, height * 0.42f)
            val sideGlowRadius = width * 0.62f
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(
                        colors.glowSecondary.copy(alpha = 0.12f),
                        Color.Transparent,
                    ),
                    center = sideGlowCenter,
                    radius = sideGlowRadius,
                ),
                radius = sideGlowRadius,
                center = sideGlowCenter,
            )
        }

        content()
    }
}
