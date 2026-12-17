package com.captionstudio.feature.video.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.captionstudio.core.designsystem.components.PrimaryActionButton
import com.captionstudio.core.designsystem.icons.CaptionIcons
import com.captionstudio.core.designsystem.theme.Indigo600
import com.captionstudio.core.designsystem.theme.StudioSpacing
import com.captionstudio.core.designsystem.theme.StudioTheme
import com.captionstudio.core.designsystem.theme.Violet500

@Composable
fun VideoEmptyState(
    onChooseVideo: () -> Unit,
    isLoading: Boolean,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        VideoEmptyIllustration()
        Spacer(Modifier.height(StudioSpacing.xl))
        Text(
            text = "Bring your videos to life",
            style = MaterialTheme.typography.headlineMedium,
            color = MaterialTheme.colorScheme.onBackground,
            textAlign = TextAlign.Center,
        )
        Spacer(Modifier.height(StudioSpacing.sm))
        Text(
            text = "Choose a video and turn its soundtrack into clean, ready-to-share captions.",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
            modifier = Modifier.widthIn(max = 320.dp),
        )
        Spacer(Modifier.height(StudioSpacing.xl))
        PrimaryActionButton(
            text = if (isLoading) "Opening video…" else "Choose a video",
            onClick = onChooseVideo,
            enabled = !isLoading,
            leadingIcon = CaptionIcons.VideoLibrary,
            modifier = Modifier
                .widthIn(max = 340.dp)
                .fillMaxWidth(),
        )
        Spacer(Modifier.height(StudioSpacing.md))
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.Center,
        ) {
            Icon(
                painter = painterResource(CaptionIcons.Lock),
                contentDescription = null,
                tint = StudioTheme.colors.positive,
                modifier = Modifier.size(14.dp),
            )
            Spacer(Modifier.width(6.dp))
            Text(
                text = "Stays on your device · MP4, MOV, MKV & more",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )
        }
    }
}

@Composable
private fun VideoEmptyIllustration(modifier: Modifier = Modifier) {
    val colors = StudioTheme.colors
    val frontShape = RoundedCornerShape(22.dp)

    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(196.dp),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            modifier = Modifier
                .size(170.dp)
                .clip(CircleShape)
                .background(
                    Brush.radialGradient(
                        colors = listOf(
                            MaterialTheme.colorScheme.primary.copy(alpha = 0.16f),
                            Color.Transparent,
                        ),
                    ),
                ),
        )

        Box(
            modifier = Modifier
                .size(width = 168.dp, height = 112.dp)
                .offset(x = (-20).dp, y = (-12).dp)
                .rotate(-7f)
                .clip(RoundedCornerShape(24.dp))
                .background(Brush.linearGradient(listOf(Indigo600, Violet500))),
            contentAlignment = Alignment.Center,
        ) {
            Box(
                modifier = Modifier
                    .size(46.dp)
                    .clip(CircleShape)
                    .background(Color.White.copy(alpha = 0.2f)),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    painter = painterResource(CaptionIcons.Play),
                    contentDescription = null,
                    tint = Color.White,
                    modifier = Modifier.size(26.dp),
                )
            }
        }

        Box(
            modifier = Modifier
                .size(width = 178.dp, height = 108.dp)
                .offset(x = 24.dp, y = 26.dp)
                .rotate(4f)
                .clip(frontShape)
                .background(colors.cardSurface)
                .border(1.dp, colors.cardBorder, frontShape),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(horizontal = 20.dp, vertical = 18.dp),
                verticalArrangement = Arrangement.Center,
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(
                        modifier = Modifier
                            .size(8.dp)
                            .clip(CircleShape)
                            .background(colors.videoAccent),
                    )
                    Spacer(Modifier.width(7.dp))
                    Text(
                        text = "CAPTIONS",
                        style = MaterialTheme.typography.labelSmall,
                        color = colors.videoAccent,
                    )
                }
                Spacer(Modifier.height(StudioSpacing.sm))
                CaptionLine(fraction = 0.86f, color = MaterialTheme.colorScheme.onSurface)
                Spacer(Modifier.height(7.dp))
                CaptionLine(
                    fraction = 0.6f,
                    color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.42f),
                )
                Spacer(Modifier.height(7.dp))
                CaptionLine(fraction = 0.72f, color = colors.videoAccent)
            }
        }
    }
}

@Composable
private fun CaptionLine(
    fraction: Float,
    color: Color,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier = modifier
            .fillMaxWidth(fraction)
            .height(8.dp)
            .clip(RoundedCornerShape(50))
            .background(color),
    )
}
