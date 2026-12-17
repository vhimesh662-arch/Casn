package com.captionstudio.feature.video

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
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
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.captionstudio.core.designsystem.components.CaptionTopBar
import com.captionstudio.core.designsystem.components.FeatureNoticeSheet
import com.captionstudio.core.designsystem.components.InfoPill
import com.captionstudio.core.designsystem.components.PrimaryActionButton
import com.captionstudio.core.designsystem.components.SelectableChip
import com.captionstudio.core.designsystem.components.StudioBackground
import com.captionstudio.core.designsystem.components.StudioCard
import com.captionstudio.core.designsystem.icons.CaptionIcons
import com.captionstudio.core.designsystem.theme.StudioDimens
import com.captionstudio.core.designsystem.theme.StudioSpacing
import com.captionstudio.core.designsystem.theme.StudioTheme
import com.captionstudio.core.model.CaptionLanguage
import com.captionstudio.feature.video.components.VideoEmptyState
import com.captionstudio.feature.video.components.VideoPreviewPlayer

@Composable
fun VideoCaptionsScreen(
    onNavigateBack: () -> Unit,
    modifier: Modifier = Modifier,
    viewModel: VideoCaptionsViewModel = viewModel(),
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val videoPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickVisualMedia(),
    ) { uri ->
        viewModel.onVideoPicked(uri)
    }
    val pickVideo: () -> Unit = {
        videoPicker.launch(
            PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.VideoOnly),
        )
    }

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
                    title = "Video captions",
                    subtitle = if (uiState.selectedVideo == null) {
                        "Subtitle your videos privately"
                    } else {
                        "Turn speech into subtitles"
                    },
                    onNavigateBack = onNavigateBack,
                )

                if (uiState.isLoadingVideo) {
                    LinearProgressIndicator(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = StudioSpacing.xs)
                            .clip(RoundedCornerShape(50)),
                        color = MaterialTheme.colorScheme.primary,
                        trackColor = StudioTheme.colors.cardBorder,
                    )
                } else {
                    Spacer(Modifier.height(StudioSpacing.xs))
                }

                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth(),
                ) {
                    val video = uiState.selectedVideo
                    if (video == null) {
                        Column(
                            modifier = Modifier
                                .fillMaxSize()
                                .verticalScroll(rememberScrollState())
                                .padding(vertical = StudioSpacing.xl),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.Center,
                        ) {
                            VideoEmptyState(
                                onChooseVideo = pickVideo,
                                isLoading = uiState.isLoadingVideo,
                            )
                            uiState.errorMessage?.let { message ->
                                Spacer(Modifier.height(StudioSpacing.md))
                                InlineMessage(
                                    message = message,
                                    modifier = Modifier.widthIn(max = 340.dp),
                                )
                            }
                        }
                    } else {
                        SelectedVideoContent(
                            uiState = uiState,
                            onPickNewVideo = pickVideo,
                            onLanguageSelected = viewModel::onLanguageSelected,
                            onGenerate = viewModel::onGenerateRequested,
                        )
                    }
                }
            }
        }

        if (uiState.showEngineNotice) {
            FeatureNoticeSheet(
                eyebrow = "On-device engine",
                title = "Your video is ready",
                message = "Video preview and caption setup are in place. The on-device transcription engine will be connected in the next build phase, then captions can be generated without uploading anything.",
                onDismiss = viewModel::onEngineNoticeDismissed,
                icon = CaptionIcons.Subtitles,
                accentColor = StudioTheme.colors.videoAccent,
                accentSoftColor = StudioTheme.colors.videoAccentSoft,
                primaryLabel = "Got it",
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SelectedVideoContent(
    uiState: VideoCaptionsUiState,
    onPickNewVideo: () -> Unit,
    onLanguageSelected: (CaptionLanguage) -> Unit,
    onGenerate: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val video = uiState.selectedVideo ?: return
    val accent = StudioTheme.colors.videoAccent
    val accentSoft = StudioTheme.colors.videoAccentSoft

    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(top = StudioSpacing.xs, bottom = StudioSpacing.lg),
        verticalArrangement = Arrangement.spacedBy(StudioSpacing.lg),
    ) {
        VideoPreviewPlayer(uri = Uri.parse(video.uri))

        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.Top,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = video.displayName,
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.height(StudioSpacing.xs))
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(StudioSpacing.xs),
                    verticalArrangement = Arrangement.spacedBy(StudioSpacing.xs),
                ) {
                    if (video.durationMs > 0L) {
                        InfoPill(
                            text = video.formattedDuration,
                            icon = CaptionIcons.Play,
                        )
                    }
                    video.formattedResolution?.let { resolution ->
                        InfoPill(text = resolution)
                    }
                    video.formattedSize?.let { size ->
                        InfoPill(text = size)
                    }
                }
            }
            Spacer(Modifier.width(StudioSpacing.sm))
            ChangeVideoButton(onClick = onPickNewVideo)
        }

        StudioCard(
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
                        text = "Choose the language spoken in your video.",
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
                        selected = language == uiState.selectedLanguage,
                        onClick = { onLanguageSelected(language) },
                    )
                }
            }
        }

        if (!video.hasAudio) {
            InlineMessage(
                message = uiState.errorMessage ?: "This video has no audio track to caption.",
                modifier = Modifier.fillMaxWidth(),
            )
        }

        Column(verticalArrangement = Arrangement.spacedBy(StudioSpacing.sm)) {
            PrimaryActionButton(
                text = "Generate captions",
                onClick = onGenerate,
                enabled = uiState.canGenerate,
                leadingIcon = CaptionIcons.Sparkle,
                modifier = Modifier.fillMaxWidth(),
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.Center,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(
                    painter = painterResource(CaptionIcons.Lock),
                    contentDescription = null,
                    tint = StudioTheme.colors.positive,
                    modifier = Modifier.size(13.dp),
                )
                Spacer(Modifier.width(6.dp))
                Text(
                    text = "Processed privately on your device",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
private fun ChangeVideoButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Surface(
        onClick = onClick,
        modifier = modifier,
        shape = CircleShape,
        color = StudioTheme.colors.cardSurface,
        contentColor = MaterialTheme.colorScheme.onSurface,
        border = BorderStroke(1.dp, StudioTheme.colors.cardBorder),
        shadowElevation = 0.dp,
        tonalElevation = 0.dp,
    ) {
        Row(
            modifier = Modifier.padding(horizontal = StudioSpacing.sm, vertical = 9.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                painter = painterResource(CaptionIcons.VideoLibrary),
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(16.dp),
            )
            Spacer(Modifier.width(6.dp))
            Text(
                text = "Change",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
            )
        }
    }
}

@Composable
private fun InlineMessage(
    message: String,
    modifier: Modifier = Modifier,
) {
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.errorContainer,
        contentColor = MaterialTheme.colorScheme.onErrorContainer,
        shadowElevation = 0.dp,
    ) {
        Text(
            text = message,
            style = MaterialTheme.typography.bodySmall,
            textAlign = TextAlign.Center,
            modifier = Modifier.padding(horizontal = StudioSpacing.md, vertical = StudioSpacing.sm),
        )
    }
}
