package com.captionstudio.feature.live

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.captionstudio.core.designsystem.components.CaptionTopBar
import com.captionstudio.core.designsystem.components.FeatureNoticeSheet
import com.captionstudio.core.designsystem.components.InfoPill
import com.captionstudio.core.designsystem.components.SelectableChip
import com.captionstudio.core.designsystem.components.StudioBackground
import com.captionstudio.core.designsystem.components.StudioCard
import com.captionstudio.core.designsystem.components.WaveformBars
import com.captionstudio.core.designsystem.icons.CaptionIcons
import com.captionstudio.core.designsystem.theme.CaptionStudioTheme
import com.captionstudio.core.designsystem.theme.StudioDimens
import com.captionstudio.core.designsystem.theme.StudioSpacing
import com.captionstudio.core.designsystem.theme.StudioTheme
import com.captionstudio.core.model.CaptionLanguage

@Composable
fun LiveCaptionsScreen(
    onNavigateBack: () -> Unit,
    modifier: Modifier = Modifier,
    viewModel: LiveCaptionsViewModel = viewModel(),
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    LiveCaptionsContent(
        uiState = uiState,
        onNavigateBack = onNavigateBack,
        onLanguageSelected = viewModel::onLanguageSelected,
        onStartRequested = viewModel::onStartRequested,
        onEngineNoticeDismissed = viewModel::onEngineNoticeDismissed,
        modifier = modifier,
    )
}

@Composable
private fun LiveCaptionsContent(
    uiState: LiveCaptionsUiState,
    onNavigateBack: () -> Unit,
    onLanguageSelected: (CaptionLanguage) -> Unit,
    onStartRequested: () -> Unit,
    onEngineNoticeDismissed: () -> Unit,
    modifier: Modifier = Modifier,
) {
    StudioBackground(modifier = modifier) {
        Box(
            modifier = Modifier.fillMaxSize(),
            contentAlignment = Alignment.TopCenter,
        ) {
            Column(
                modifier = Modifier
                    .fillMaxHeight()
                    .widthIn(max = StudioDimens.maxContentWidth)
                    .fillMaxWidth()
                    .windowInsetsPadding(WindowInsets.statusBars)
                    .navigationBarsPadding()
                    .padding(horizontal = StudioDimens.screenHorizontalPadding),
            ) {
                CaptionTopBar(
                    title = "Live captions",
                    subtitle = "Follow conversations in real time",
                    onNavigateBack = onNavigateBack,
                )
                Spacer(Modifier.height(StudioSpacing.xs))
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .verticalScroll(rememberScrollState())
                        .padding(top = StudioSpacing.xs, bottom = StudioSpacing.lg),
                    verticalArrangement = Arrangement.spacedBy(StudioSpacing.lg),
                ) {
                    LiveStageCard(onStartClick = onStartRequested)
                    LiveLanguageCard(
                        selectedLanguage = uiState.selectedLanguage,
                        onLanguageSelected = onLanguageSelected,
                    )
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = StudioSpacing.xs),
                        horizontalArrangement = Arrangement.Center,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(
                            painter = painterResource(CaptionIcons.Lock),
                            contentDescription = null,
                            tint = StudioTheme.colors.positive,
                            modifier = Modifier.size(14.dp),
                        )
                        Spacer(Modifier.width(6.dp))
                        Text(
                            text = "Microphone stays off until you start.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            textAlign = TextAlign.Center,
                        )
                    }
                }
            }
        }

        if (uiState.showEngineNotice) {
            FeatureNoticeSheet(
                eyebrow = "On-device engine",
                title = "Live captions are almost ready",
                message = "The live caption screen and language controls are ready. The on-device speech engine will be connected in the next build phase, so the microphone is not activated in this build.",
                onDismiss = onEngineNoticeDismissed,
                icon = CaptionIcons.Mic,
                accentColor = StudioTheme.colors.liveAccent,
                accentSoftColor = StudioTheme.colors.liveAccentSoft,
                primaryLabel = "Got it",
            )
        }
    }
}

@Composable
private fun LiveStageCard(
    onStartClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = StudioTheme.colors
    val accent = colors.liveAccent
    val shape = RoundedCornerShape(32.dp)

    Box(
        modifier = modifier
            .fillMaxWidth()
            .clip(shape)
            .background(Brush.verticalGradient(listOf(colors.cardSurface, colors.liveAccentSoft)))
            .border(1.dp, colors.cardBorder, shape),
    ) {
        Box(
            modifier = Modifier
                .align(Alignment.TopEnd)
                .offset(x = 70.dp, y = (-80).dp)
                .size(210.dp)
                .clip(CircleShape)
                .background(
                    Brush.radialGradient(
                        colors = listOf(
                            accent.copy(alpha = 0.28f),
                            Color.Transparent,
                        ),
                    ),
                ),
        )

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = StudioSpacing.xl, vertical = StudioSpacing.xl),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                InfoPill(
                    text = "Ready when you are",
                    containerColor = colors.positiveSoft,
                    contentColor = colors.positive,
                )
                InfoPill(
                    text = "On-device",
                    icon = CaptionIcons.Lock,
                    containerColor = colors.cardSurface.copy(alpha = 0.78f),
                    contentColor = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            Spacer(Modifier.height(StudioSpacing.xxl))
            WaveformBars(
                active = false,
                barColor = accent,
                barCount = 32,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(104.dp),
            )
            Spacer(Modifier.height(StudioSpacing.xxl))

            Text(
                text = "Your words, as you speak.",
                style = MaterialTheme.typography.headlineSmall,
                color = MaterialTheme.colorScheme.onSurface,
                textAlign = TextAlign.Center,
            )
            Spacer(Modifier.height(StudioSpacing.sm))
            Text(
                text = "Tap the microphone and start talking. Captions will appear here in real time — right on your phone.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
                modifier = Modifier.widthIn(max = 300.dp),
            )
            Spacer(Modifier.height(StudioSpacing.xl))

            Box(contentAlignment = Alignment.Center) {
                Box(
                    modifier = Modifier
                        .size(96.dp)
                        .clip(CircleShape)
                        .background(accent.copy(alpha = 0.14f)),
                )
                Surface(
                    onClick = onStartClick,
                    modifier = Modifier.size(76.dp),
                    shape = CircleShape,
                    color = accent,
                    contentColor = Color.White,
                    shadowElevation = 0.dp,
                    tonalElevation = 0.dp,
                ) {
                    Box(
                        modifier = Modifier.fillMaxSize(),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            painter = painterResource(CaptionIcons.Mic),
                            contentDescription = "Start live captions",
                            modifier = Modifier.size(30.dp),
                        )
                    }
                }
            }
            Spacer(Modifier.height(StudioSpacing.sm))
            Text(
                text = "Tap to start",
                style = MaterialTheme.typography.labelLarge,
                color = accent,
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun LiveLanguageCard(
    selectedLanguage: CaptionLanguage,
    onLanguageSelected: (CaptionLanguage) -> Unit,
    modifier: Modifier = Modifier,
) {
    val accent = StudioTheme.colors.liveAccent
    val accentSoft = StudioTheme.colors.liveAccentSoft

    StudioCard(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(26.dp),
        contentPadding = PaddingValues(StudioSpacing.lg),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                modifier = Modifier
                    .size(44.dp)
                    .clip(RoundedCornerShape(15.dp))
                    .background(accentSoft),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    painter = painterResource(CaptionIcons.Subtitles),
                    contentDescription = null,
                    tint = accent,
                    modifier = Modifier.size(22.dp),
                )
            }
            Spacer(Modifier.width(StudioSpacing.sm))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "Caption language",
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                Text(
                    text = "Pick the language you'll be speaking.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        Spacer(Modifier.height(StudioSpacing.md))
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(StudioSpacing.sm),
            verticalArrangement = Arrangement.spacedBy(StudioSpacing.sm),
        ) {
            CaptionLanguage.entries.forEach { language ->
                SelectableChip(
                    label = language.displayName,
                    supportingText = language.nativeName.takeIf { it != language.displayName },
                    selected = language == selectedLanguage,
                    onClick = { onLanguageSelected(language) },
                )
            }
        }
    }
}

@Preview(showBackground = true, widthDp = 390, heightDp = 900)
@Composable
private fun LiveCaptionsPreview() {
    CaptionStudioTheme(darkTheme = false) {
        LiveCaptionsContent(
            uiState = LiveCaptionsUiState(),
            onNavigateBack = {},
            onLanguageSelected = {},
            onStartRequested = {},
            onEngineNoticeDismissed = {},
        )
    }
}

@Preview(showBackground = true, widthDp = 390, heightDp = 900)
@Composable
private fun LiveCaptionsDarkPreview() {
    CaptionStudioTheme(darkTheme = true) {
        LiveCaptionsContent(
            uiState = LiveCaptionsUiState(),
            onNavigateBack = {},
            onLanguageSelected = {},
            onStartRequested = {},
            onEngineNoticeDismissed = {},
        )
    }
}
