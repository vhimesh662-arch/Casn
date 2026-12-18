package com.captionstudio.feature.video

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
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
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.captionstudio.core.designsystem.components.CaptionTopBar
import com.captionstudio.core.designsystem.components.EngineOption
import com.captionstudio.core.designsystem.components.EngineOptionList
import com.captionstudio.core.designsystem.components.InfoPill
import com.captionstudio.core.designsystem.components.InlineAction
import com.captionstudio.core.designsystem.components.PrimaryActionButton
import com.captionstudio.core.designsystem.components.SecondaryActionButton
import com.captionstudio.core.designsystem.components.SelectableChip
import com.captionstudio.core.designsystem.components.StudioBackground
import com.captionstudio.core.designsystem.components.StudioCard
import com.captionstudio.core.designsystem.icons.CaptionIcons
import com.captionstudio.core.designsystem.theme.StudioDimens
import com.captionstudio.core.designsystem.theme.StudioSpacing
import com.captionstudio.core.designsystem.theme.StudioTheme
import com.captionstudio.core.model.CaptionDocument
import com.captionstudio.core.model.CaptionLanguage
import com.captionstudio.core.model.SpeechEngineType
import com.captionstudio.core.model.formatDuration
import com.captionstudio.core.model.formatFileSize
import com.captionstudio.core.model.toSrt
import com.captionstudio.data.models.DownloadPhase
import com.captionstudio.data.models.ModelStatus
import com.captionstudio.data.models.SpeechModelSpec
import com.captionstudio.feature.video.components.VideoEmptyState
import com.captionstudio.feature.video.components.VideoPreviewPlayer

@Composable
fun VideoCaptionsScreen(
    onNavigateBack: () -> Unit,
    modifier: Modifier = Modifier,
    viewModel: VideoCaptionsViewModel = viewModel(),
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val context = LocalContext.current
    LaunchedEffect(Unit) { viewModel.onRefresh() }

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

    val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
    val copySrt: (CaptionDocument) -> Unit = { document ->
        runCatching {
            clipboard.setPrimaryClip(
                ClipData.newPlainText("Captions", document.toSrt()),
            )
        }
        Toast.makeText(context, "SRT copied to clipboard", Toast.LENGTH_SHORT).show()
    }
    val shareSrt: (CaptionDocument) -> Unit = { document ->
        val srt = document.toSrt()
        val send = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_SUBJECT, "${document.title} captions")
            putExtra(Intent.EXTRA_TEXT, srt)
        }
        runCatching {
            context.startActivity(Intent.createChooser(send, "Share SRT"))
        }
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
                    subtitle = when {
                        uiState.document != null -> "Your captions are ready"
                        uiState.isProcessing -> "Making captions…"
                        uiState.selectedVideo == null -> "Subtitle your videos privately"
                        else -> "Turn speech into subtitles"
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
                    val document = uiState.document
                    val video = uiState.selectedVideo
                    when {
                        document != null -> VideoResultContent(
                            document = document,
                            onCopySrt = { copySrt(document) },
                            onShareSrt = { shareSrt(document) },
                            onEditSettings = viewModel::onDismissResult,
                            onPickNewVideo = pickVideo,
                        )

                        video == null -> NoVideoContent(
                            uiState = uiState,
                            onChooseVideo = pickVideo,
                            onDismissVideoError = viewModel::onDismissVideoError,
                            onDismissProcessingError = viewModel::onDismissProcessingError,
                            onCancelProcessing = viewModel::onCancelProcessing,
                        )

                        else -> SelectedVideoContent(
                            uiState = uiState,
                            onPickNewVideo = pickVideo,
                            onLanguageSelected = viewModel::onLanguageSelected,
                            onEngineSelected = viewModel::onEngineSelected,
                            onDownloadPack = viewModel::onDownloadPack,
                            onCancelDownload = viewModel::onCancelDownload,
                            onGenerate = viewModel::onGenerateRequested,
                            onCancelProcessing = viewModel::onCancelProcessing,
                            onDismissProcessingError = viewModel::onDismissProcessingError,
                            onDismissVideoError = viewModel::onDismissVideoError,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun NoVideoContent(
    uiState: VideoCaptionsUiState,
    onChooseVideo: () -> Unit,
    onDismissVideoError: () -> Unit,
    onDismissProcessingError: () -> Unit,
    onCancelProcessing: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(vertical = StudioSpacing.xl),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        if (uiState.isProcessing) {
            ProcessingCard(
                progressPercent = uiState.progressPercent,
                onCancel = onCancelProcessing,
                modifier = Modifier.widthIn(max = 420.dp),
            )
            Spacer(Modifier.height(StudioSpacing.md))
        } else {
            VideoEmptyState(
                onChooseVideo = onChooseVideo,
                isLoading = uiState.isLoadingVideo,
            )
        }
        uiState.videoErrorMessage?.let { message ->
            Spacer(Modifier.height(StudioSpacing.md))
            ErrorNotice(
                message = message,
                onDismiss = onDismissVideoError,
                modifier = Modifier.widthIn(max = 420.dp),
            )
        }
        uiState.processingErrorMessage?.let { message ->
            Spacer(Modifier.height(StudioSpacing.md))
            ErrorNotice(
                message = message,
                onDismiss = onDismissProcessingError,
                modifier = Modifier.widthIn(max = 420.dp),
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
    onEngineSelected: (SpeechEngineType) -> Unit,
    onDownloadPack: () -> Unit,
    onCancelDownload: () -> Unit,
    onGenerate: () -> Unit,
    onCancelProcessing: () -> Unit,
    onDismissProcessingError: () -> Unit,
    onDismissVideoError: () -> Unit,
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
            ChangeVideoButton(
                onClick = onPickNewVideo,
                enabled = !uiState.isProcessing,
            )
        }

        uiState.warmNotice?.let { notice ->
            InlineNotice(message = notice)
        }

        uiState.videoErrorMessage?.let { message ->
            ErrorNotice(
                message = message,
                onDismiss = onDismissVideoError,
            )
        }

        StudioCard(
            shape = RoundedCornerShape(26.dp),
            contentPadding = PaddingValues(StudioSpacing.lg),
        ) {
            CardHeader(
                icon = CaptionIcons.Subtitles,
                title = "Caption language",
                subtitle = "Choose the language spoken in your video.",
                accent = accent,
                accentSoft = accentSoft,
            )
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

        StudioCard(
            shape = RoundedCornerShape(26.dp),
            contentPadding = PaddingValues(StudioSpacing.lg),
        ) {
            CardHeader(
                icon = CaptionIcons.Sparkle,
                title = "Caption option",
                subtitle = "Pick the best fit for your video and phone. We mark our top pick.",
                accent = accent,
                accentSoft = accentSoft,
            )
            Spacer(Modifier.height(StudioSpacing.md))
            EngineOptionList(
                options = uiState.engineOptions.map { option ->
                    EngineOption(
                        id = option.engine.id,
                        name = option.engine.displayName,
                        summary = option.engine.summary,
                        selected = option.selected,
                        selectable = option.selectable,
                        recommended = option.recommended,
                        warning = option.warning,
                    )
                },
                onSelect = { id ->
                    SpeechEngineType.fromId(id)?.let { engine -> onEngineSelected(engine) }
                },
                accentColor = accent,
                accentSoftColor = accentSoft,
            )
            val selected = uiState.selectedOption
            val modelSpec = selected?.modelSpec
            if (modelSpec != null) {
                Spacer(Modifier.height(StudioSpacing.md))
                PackStatusSection(
                    spec = modelSpec,
                    status = selected.modelStatus ?: ModelStatus.NotInstalled,
                    accent = accent,
                    onDownload = onDownloadPack,
                    onCancelDownload = onCancelDownload,
                )
            }
        }

        if (uiState.isProcessing) {
            ProcessingCard(
                progressPercent = uiState.progressPercent,
                onCancel = onCancelProcessing,
            )
        } else {
            Column(verticalArrangement = Arrangement.spacedBy(StudioSpacing.sm)) {
                uiState.processingErrorMessage?.let { message ->
                    ErrorNotice(
                        message = message,
                        onDismiss = onDismissProcessingError,
                    )
                }
                PrimaryActionButton(
                    text = "Generate captions",
                    onClick = onGenerate,
                    enabled = uiState.canGenerate,
                    leadingIcon = CaptionIcons.Sparkle,
                    modifier = Modifier.fillMaxWidth(),
                )
                if (!uiState.isSelectedEngineReady) {
                    Text(
                        text = "Download the selected pack to turn on captions.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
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
}

@Composable
private fun CardHeader(
    icon: Int,
    title: String,
    subtitle: String,
    accent: Color,
    accentSoft: Color,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier
                .size(44.dp)
                .clip(RoundedCornerShape(15.dp))
                .background(accentSoft),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                painter = painterResource(icon),
                contentDescription = null,
                tint = accent,
                modifier = Modifier.size(22.dp),
            )
        }
        Spacer(Modifier.width(StudioSpacing.sm))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onSurface,
            )
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun PackStatusSection(
    spec: SpeechModelSpec,
    status: ModelStatus,
    accent: Color,
    onDownload: () -> Unit,
    onCancelDownload: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = StudioTheme.colors
    Column(modifier = modifier.fillMaxWidth()) {
        when (status) {
            ModelStatus.Installed -> {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        painter = painterResource(CaptionIcons.CheckCircle),
                        contentDescription = null,
                        tint = colors.positive,
                        modifier = Modifier.size(18.dp),
                    )
                    Spacer(Modifier.width(6.dp))
                    Text(
                        text = "${spec.title} is ready on this phone",
                        style = MaterialTheme.typography.labelLarge,
                        color = colors.positive,
                    )
                }
            }

            ModelStatus.NotInstalled -> {
                Text(
                    text = "${spec.title} isn't downloaded yet",
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                Spacer(Modifier.height(2.dp))
                Text(
                    text = "${spec.description} Download size: ${
                        formatFileSize(spec.sizeBytes) ?: "small"
                    }.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.height(StudioSpacing.sm))
                PrimaryActionButton(
                    text = "Download pack",
                    onClick = onDownload,
                    leadingIcon = CaptionIcons.Download,
                    modifier = Modifier.fillMaxWidth(),
                )
            }

            is ModelStatus.Downloading -> {
                val label = when (status.phase) {
                    DownloadPhase.DOWNLOADING -> status.percent?.let {
                        "Downloading ${spec.title}… $it%"
                    } ?: "Starting download…"

                    DownloadPhase.VERIFYING -> "Checking ${spec.title}…"
                    DownloadPhase.EXTRACTING -> "Finishing ${spec.title}…"
                }
                Text(
                    text = label,
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.height(StudioSpacing.xs))
                val percent = status.percent
                if (status.phase == DownloadPhase.DOWNLOADING && percent != null) {
                    LinearProgressIndicator(
                        progress = { percent / 100f },
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(50)),
                        color = accent,
                        trackColor = colors.cardBorder,
                    )
                } else {
                    LinearProgressIndicator(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(50)),
                        color = accent,
                        trackColor = colors.cardBorder,
                    )
                }
                Spacer(Modifier.height(StudioSpacing.sm))
                SecondaryActionButton(
                    text = "Cancel download",
                    onClick = onCancelDownload,
                    modifier = Modifier.fillMaxWidth(),
                )
            }

            is ModelStatus.Failed -> {
                Text(
                    text = status.message,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                )
                Spacer(Modifier.height(StudioSpacing.sm))
                PrimaryActionButton(
                    text = "Try again",
                    onClick = onDownload,
                    leadingIcon = CaptionIcons.Download,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }
    }
}

@Composable
private fun ProcessingCard(
    progressPercent: Int,
    onCancel: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val accent = StudioTheme.colors.videoAccent
    val accentSoft = StudioTheme.colors.videoAccentSoft
    val percent = progressPercent.coerceIn(0, 100)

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
                    text = "Making captions…",
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                Text(
                    text = "This runs privately on your phone.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        Spacer(Modifier.height(StudioSpacing.md))
        Text(
            text = "$percent%",
            style = MaterialTheme.typography.labelMedium,
            color = accent,
        )
        Spacer(Modifier.height(StudioSpacing.xs))
        LinearProgressIndicator(
            progress = { percent / 100f },
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(50)),
            color = accent,
            trackColor = StudioTheme.colors.cardBorder,
        )
        Spacer(Modifier.height(StudioSpacing.sm))
        SecondaryActionButton(
            text = "Cancel",
            onClick = onCancel,
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

@Composable
private fun InlineNotice(
    message: String,
    modifier: Modifier = Modifier,
) {
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(18.dp),
        color = StudioTheme.colors.videoAccentSoft,
        contentColor = StudioTheme.colors.videoAccent,
        shadowElevation = 0.dp,
    ) {
        Row(
            modifier = Modifier.padding(horizontal = StudioSpacing.md, vertical = StudioSpacing.sm),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                painter = painterResource(CaptionIcons.Info),
                contentDescription = null,
                modifier = Modifier.size(18.dp),
            )
            Spacer(Modifier.width(StudioSpacing.xs))
            Text(
                text = message,
                style = MaterialTheme.typography.bodySmall,
            )
        }
    }
}

@Composable
private fun ErrorNotice(
    message: String,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(18.dp),
        color = MaterialTheme.colorScheme.errorContainer,
        contentColor = MaterialTheme.colorScheme.onErrorContainer,
        shadowElevation = 0.dp,
    ) {
        Row(
            modifier = Modifier.padding(
                start = StudioSpacing.md,
                end = StudioSpacing.xs,
                top = StudioSpacing.sm,
                bottom = StudioSpacing.sm,
            ),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = message,
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.weight(1f),
            )
            Spacer(Modifier.width(StudioSpacing.xs))
            InlineAction(
                text = "Dismiss",
                onClick = onDismiss,
                contentColor = MaterialTheme.colorScheme.onErrorContainer,
                trailingIcon = CaptionIcons.Close,
            )
        }
    }
}

@Composable
private fun ChangeVideoButton(
    onClick: () -> Unit,
    enabled: Boolean,
    modifier: Modifier = Modifier,
) {
    Surface(
        modifier = modifier
            .clip(CircleShape)
            .clickable(enabled = enabled, onClick = onClick),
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
                tint = if (enabled) {
                    MaterialTheme.colorScheme.onSurfaceVariant
                } else {
                    MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.4f)
                },
                modifier = Modifier.size(16.dp),
            )
            Spacer(Modifier.width(6.dp))
            Text(
                text = "Change",
                style = MaterialTheme.typography.labelMedium,
                color = if (enabled) {
                    MaterialTheme.colorScheme.onSurface
                } else {
                    MaterialTheme.colorScheme.onSurface.copy(alpha = 0.4f)
                },
                maxLines = 1,
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun VideoResultContent(
    document: CaptionDocument,
    onCopySrt: () -> Unit,
    onShareSrt: () -> Unit,
    onEditSettings: () -> Unit,
    onPickNewVideo: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var copied by remember(document) { mutableStateOf(false) }
    val accent = StudioTheme.colors.videoAccent
    val accentSoft = StudioTheme.colors.videoAccentSoft

    LazyColumn(
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(top = StudioSpacing.xs, bottom = StudioSpacing.xl),
        verticalArrangement = Arrangement.spacedBy(StudioSpacing.md),
    ) {
        item {
            StudioCard(
                shape = RoundedCornerShape(26.dp),
                contentPadding = PaddingValues(StudioSpacing.lg),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(
                        modifier = Modifier
                            .size(44.dp)
                            .clip(RoundedCornerShape(15.dp))
                            .background(StudioTheme.colors.positiveSoft),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            painter = painterResource(CaptionIcons.CheckCircle),
                            contentDescription = null,
                            tint = StudioTheme.colors.positive,
                            modifier = Modifier.size(22.dp),
                        )
                    }
                    Spacer(Modifier.width(StudioSpacing.sm))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "Captions are ready",
                            style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                        Text(
                            text = document.title,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                Spacer(Modifier.height(StudioSpacing.md))
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(StudioSpacing.xs),
                    verticalArrangement = Arrangement.spacedBy(StudioSpacing.xs),
                ) {
                    InfoPill(
                        text = if (document.cues.size == 1) {
                            "1 caption"
                        } else {
                            "${document.cues.size} captions"
                        },
                    )
                    InfoPill(text = document.language.displayName)
                    InfoPill(text = "On-device", icon = CaptionIcons.Lock)
                }
                Spacer(Modifier.height(StudioSpacing.md))
                PrimaryActionButton(
                    text = if (copied) "SRT copied" else "Copy SRT",
                    onClick = {
                        onCopySrt()
                        copied = true
                    },
                    leadingIcon = if (copied) CaptionIcons.Check else null,
                    modifier = Modifier.fillMaxWidth(),
                )
                Spacer(Modifier.height(StudioSpacing.sm))
                SecondaryActionButton(
                    text = "Share SRT",
                    onClick = onShareSrt,
                    modifier = Modifier.fillMaxWidth(),
                )
                if (document.cues.isEmpty()) {
                    Spacer(Modifier.height(StudioSpacing.md))
                    Text(
                        text = "No captions were found in this video.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }

        itemsIndexed(document.cues) { _, cue ->
            StudioCard(
                shape = RoundedCornerShape(20.dp),
                contentPadding = PaddingValues(
                    horizontal = StudioSpacing.md,
                    vertical = StudioSpacing.sm,
                ),
            ) {
                Row(verticalAlignment = Alignment.Top) {
                    Text(
                        text = cue.index.toString(),
                        style = MaterialTheme.typography.labelSmall,
                        color = accent,
                        modifier = Modifier
                            .width(24.dp)
                            .padding(top = 3.dp),
                    )
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "${formatDuration(cue.startMs)} – ${formatDuration(cue.endMs)}",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Spacer(Modifier.height(2.dp))
                        Text(
                            text = cue.text,
                            style = MaterialTheme.typography.bodyLarge,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                    }
                }
            }
        }

        item {
            Spacer(Modifier.height(StudioSpacing.xs))
            SecondaryActionButton(
                text = "Edit settings",
                onClick = onEditSettings,
                modifier = Modifier.fillMaxWidth(),
            )
            Spacer(Modifier.height(StudioSpacing.xs))
            SecondaryActionButton(
                text = "Caption another video",
                onClick = onPickNewVideo,
                leadingIcon = CaptionIcons.VideoLibrary,
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}
