package com.captionstudio.core.designsystem.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.captionstudio.core.designsystem.theme.Indigo500
import com.captionstudio.core.designsystem.theme.Violet500

/**
 * Caption Studio's brand mark: a caption bubble floating on an indigo-violet
 * gradient tile.
 */
@Composable
fun BrandMark(
    modifier: Modifier = Modifier,
    size: Dp = 44.dp,
) {
    val shape = RoundedCornerShape(size * 0.3f)

    Box(
        modifier = modifier
            .size(size)
            .clip(shape)
            .background(Brush.linearGradient(listOf(Indigo500, Violet500))),
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val width = this.size.width
            val height = this.size.height
            val bubbleCorner = CornerRadius(width * 0.14f, width * 0.14f)

            drawRoundRect(
                color = Color.White,
                topLeft = Offset(width * 0.18f, height * 0.22f),
                size = Size(width * 0.64f, height * 0.46f),
                cornerRadius = bubbleCorner,
            )

            val tail = Path().apply {
                moveTo(width * 0.32f, height * 0.63f)
                lineTo(width * 0.32f, height * 0.84f)
                lineTo(width * 0.52f, height * 0.66f)
                close()
            }
            drawPath(path = tail, color = Color.White)

            val lineColor = Color(0xFF29259D)
            drawRoundRect(
                color = lineColor,
                topLeft = Offset(width * 0.28f, height * 0.35f),
                size = Size(width * 0.44f, height * 0.065f),
                cornerRadius = CornerRadius(width * 0.035f, width * 0.035f),
            )
            drawRoundRect(
                color = lineColor.copy(alpha = 0.65f),
                topLeft = Offset(width * 0.28f, height * 0.46f),
                size = Size(width * 0.29f, height * 0.065f),
                cornerRadius = CornerRadius(width * 0.035f, width * 0.035f),
            )
        }
    }
}
