package com.captionstudio.feature.video

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.material3.CircularProgressIndicator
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
import androidx.compose.runtime.rememberCoroutineScope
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
import com.captionstudio.core.model.formatDuration
import com.captionstudio.core.model.formatFileSize
import com.captionstudio.core.model.toSrt
import com.captionstudio.data.models.DownloadPhase
import com.captionstudio.data.models.ModelStatus
import com.captionstudio.feature.video.components.VideoEmptyState
import com.captionstudio.feature.video.components.VideoPreviewPlayer
import com.captionstudio.speech.api.VideoExportState
import com.captionstudio.speech.api.VideoExportStatus
import com.captionstudio.speech.api.VideoStageStatus
import java.io.File
import kotlinx.coroutines.launch

@Composable
fun VideoCaptionsScreen(
    onNavigateBack: () -> Unit,
    modifier: Modifier = Modifier,
    viewModel: VideoCaptionsViewModel = viewModel(),
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    LaunchedEffect(Unit) { viewModel.onRefresh() }

    var savingCopy by remember { mutableStateOf(false) }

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

    val saveCopyLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("video/mp4"),
    ) { targetUri ->
        if (targetUri != null) {
            val outputPath = uiState.export.outputPath
            if (outputPath.isNullOrBlank()) {
                Toast.makeText(
                    context,
                    "The captioned video isn't ready yet.",
                    Toast.LENGTH_SHORT,
                ).show()
            } else {
                val sourceFile = File(outputPath)
                savingCopy = true
                scope.launch {
                    val saved = copyVideoToUri(context.applicationContext, sourceFile, targetUri)
                    savingCopy = false
                    Toast.makeText(
                        context,
                        if (saved) {
                            "Saved a copy of your captioned video."
                        } else {
                            "Couldn't save the video. Check free space and try again."
                        },
                        Toast.LENGTH_SHORT,
                    ).show()
                }
            }
        }
    }

    val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
    val copySrt: (CaptionDocument) -> Unit = { document ->
        runCatching {
            clipboard?.setPrimaryClip(ClipData.newPlainText("Captions", document.toSrt()))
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
    val shareVideo: () -> Unit = {
        val outputPath = uiState.export.outputPath
        val shared = !outputPath.isNullOrBlank() &&
            shareSavedVideo(context, File(outputPath))
        if (!shared) {
            Toast.makeText(
                context,
                "The captioned video isn't available. Save it again first.",
                Toast.LENGTH_SHORT,
            ).show()
        }
    }
    val saveToGallery: () -> Unit = {
        val outputPath = uiState.export.outputPath
        if (outputPath.isNullOrBlank()) {
            Toast.makeText(
                context,
                "The captioned video isn't ready yet.",
                Toast.LENGTH_SHORT,
            ).show()
        } else if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) {
            saveCopyLauncher.launch(File(outputPath).name)
        } else {
            val sourceFile = File(outputPath)
            savingCopy = true
            scope.launch {
                val saved = saveVideoToGallery(
                    context.applicationContext,
                    sourceFile,
                    sourceFile.name,
                )
                savingCopy = false
                Toast.makeText(
                    context,
                    if (saved) {
                        "Saved to Gallery in Movies/Caption Studio."
                    } else {
                        "Couldn't save to Gallery. Check free space and try again."
                    },
                    Toast.LENGTH_SHORT,
                ).show()
            }
        }
    }
    val saveCopyAs: () -> Unit = {
        val outputPath = uiState.export.outputPath
        if (outputPath.isNullOrBlank()) {
            Toast.makeText(
                context,
                "The captioned video isn't ready yet.",
                Toast.LENGTH_SHORT,
            ).show()
        } else {
            saveCopyLauncher.launch(File(outputPath).name)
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
                        uiState.document != null -> "Captions ready"
                        uiState.isProcessing -> if (uiState.cancelling) {
                            "Stopping…"
                        } else {
                            "Making captions…"
                        }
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
                        uiState.isProcessing -> ProcessingContent(
                            uiState = uiState,
                            onCancelProcessing = viewModel::onCancelProcessing,
                        )

                        document != null -> VideoResultContent(
                            uiState = uiState,
                            document = document,
                            savingCopy = savingCopy,
                            onCopySrt = { copySrt(document) },
                            onShareSrt = { shareSrt(document) },
                            onShareVideo = shareVideo,
                            onSaveToGallery = saveToGallery,
                            onSaveCopyAs = saveCopyAs,
                            onCancelExport = viewModel::onCancelExport,
                            onRetryExport = viewModel::onRetryExport,
                            onEditSettings = viewModel::onDismissResult,
                            onPickNewVideo = pickVideo,
                        )

                        video == null -> NoVideoContent(
                            uiState = uiState,
                            onChooseVideo = pickVideo,
                            onDismissVideoError = viewModel::onDismissVideoError,
                            onDismissProcessingError = viewModel::onDismissProcessingError,
                        )

                        else -> SelectedVideoContent(
                            uiState = uiState,
                            onPickNewVideo = pickVideo,
                            onLanguageSelected = viewModel::onLanguageSelected,
                            onDownloadPack = viewModel::onDownloadPack,
                            onCancelDownload = viewModel::onCancelDownload,
                            onGenerate = viewModel::onGenerateRequested,
                            onDismissProcessingError = viewModel::onDismissProcessingError,
                            onDismissVideoError = viewModel::onDismissVideoError,
                            onDismissSetupError = viewModel::onDismissSetupError,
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
        VideoEmptyState(
            onChooseVideo = onChooseVideo,
            isLoading = uiState.isLoadingVideo,
        )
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
    onDownloadPack: (String) -> Unit,
    onCancelDownload: (String) -> Unit,
    onGenerate: () -> Unit,
    onDismissProcessingError: () -> Unit,
    onDismissVideoError: () -> Unit,
    onDismissSetupError: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val video = uiState.selectedVideo ?: return
    val accent = StudioTheme.colors.videoAccent
    val accentSoft = StudioTheme.colors.videoAccentSoft

    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(top = StudioSpacing.xs, bottom = StudioSpacing.xl),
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
                enabled = !uiState.isLoadingVideo,
            )
        }

        uiState.videoErrorMessage?.let { message ->
            ErrorNotice(
                message = message,
                onDismiss = onDismissVideoError,
            )
        }
        uiState.processingErrorMessage?.let { message ->
            ErrorNotice(
                message = message,
                onDismiss = onDismissProcessingError,
            )
        }
        uiState.warmNotice?.let { notice ->
            InlineNotice(message = notice)
        }
        uiState.lowRamNotice?.let { notice ->
            InlineNotice(message = notice)
        }
        uiState.phoneVoiceNotice?.let { notice ->
            InlineNotice(message = notice)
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
                icon = CaptionIcons.Offline,
                title = "Language packs",
                subtitle = "Two packs are needed for video captions. They stay on your phone and are checked before use.",
                accent = accent,
                accentSoft = accentSoft,
            )
            uiState.requiredPacks.forEachIndexed { index, pack ->
                if (index == 0) {
                    Spacer(Modifier.height(StudioSpacing.md))
                } else {
                    Spacer(Modifier.height(StudioSpacing.md))
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(1.dp)
                            .background(StudioTheme.colors.subtleDivider),
                    )
                    Spacer(Modifier.height(StudioSpacing.md))
                }
                RequiredPackSection(
                    pack = pack,
                    accent = accent,
                    onDownload = { onDownloadPack(pack.spec.id) },
                    onCancelDownload = { onCancelDownload(pack.spec.id) },
                )
            }
        }

        val failedRun = uiState.processingErrorMessage != null &&
            uiState.stages.any { it.status != VideoStageStatus.PENDING }
        StudioCard(
            shape = RoundedCornerShape(26.dp),
            contentPadding = PaddingValues(StudioSpacing.lg),
        ) {
            CardHeader(
                icon = CaptionIcons.Sparkle,
                title = "Caption steps",
                subtitle = if (failedRun) {
                    "Here's what happened on the last try."
                } else {
                    "All six steps run on your phone, one after another."
                },
                accent = accent,
                accentSoft = accentSoft,
            )
            Spacer(Modifier.height(StudioSpacing.md))
            Column(verticalArrangement = Arrangement.spacedBy(StudioSpacing.md)) {
                uiState.stages.forEach { stage ->
                    PipelineStageRow(stage = stage, live = failedRun)
                }
            }
        }

        Column(verticalArrangement = Arrangement.spacedBy(StudioSpacing.sm)) {
            uiState.setupErrorMessage?.let { message ->
                ErrorNotice(
                    message = message,
                    onDismiss = onDismissSetupError,
                )
            }
            PrimaryActionButton(
                text = if (uiState.processingErrorMessage != null) {
                    "Try again"
                } else {
                    "Make captions"
                },
                onClick = onGenerate,
                enabled = uiState.canGenerate,
                leadingIcon = CaptionIcons.Sparkle,
                modifier = Modifier.fillMaxWidth(),
            )
            if (!uiState.arePacksReady) {
                Text(
                    text = "Download both packs above to start.",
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
                    text = "Everything runs on your phone",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
private fun ProcessingContent(
    uiState: VideoCaptionsUiState,
    onCancelProcessing: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val accent = StudioTheme.colors.videoAccent
    val accentSoft = StudioTheme.colors.videoAccentSoft
    val percent = uiState.progressPercent.coerceIn(0, 100)

    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(top = StudioSpacing.xs, bottom = StudioSpacing.xl),
        verticalArrangement = Arrangement.spacedBy(StudioSpacing.lg),
    ) {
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
                        text = if (uiState.cancelling) "Stopping…" else "Making captions…",
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    Text(
                        text = uiState.selectedVideo?.displayName ?: "Your video",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            Spacer(Modifier.height(StudioSpacing.md))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = "$percent%",
                    style = MaterialTheme.typography.labelMedium,
                    color = accent,
                    modifier = Modifier.weight(1f),
                )
                Text(
                    text = "Runs privately on your phone",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Spacer(Modifier.height(StudioSpacing.xs))
            LinearProgressIndicator(
                progress = { percent / 100f },
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(50)),
                color = accent,
                trackColor = StudioTheme.colors.cardBorder,
            )
            Spacer(Modifier.height(StudioSpacing.md))
            SecondaryActionButton(
                text = if (uiState.cancelling) "Stopping…" else "Cancel",
                onClick = onCancelProcessing,
                enabled = !uiState.cancelling,
                modifier = Modifier.fillMaxWidth(),
            )
        }

        StudioCard(
            shape = RoundedCornerShape(26.dp),
            contentPadding = PaddingValues(StudioSpacing.lg),
        ) {
            CardHeader(
                icon = CaptionIcons.Sparkle,
                title = "Caption steps",
                subtitle = "One step at a time, on your phone.",
                accent = accent,
                accentSoft = accentSoft,
            )
            Spacer(Modifier.height(StudioSpacing.md))
            Column(verticalArrangement = Arrangement.spacedBy(StudioSpacing.md)) {
                uiState.stages.forEach { stage ->
                    PipelineStageRow(stage = stage, live = true)
                }
            }
        }

        if (uiState.cancelling) {
            Text(
                text = "Stopping safely and cleaning up…",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}

@Composable
private fun PipelineStageRow(
    stage: VideoStageUi,
    live: Boolean,
    modifier: Modifier = Modifier,
) {
    val colors = StudioTheme.colors
    val accent = colors.videoAccent
    val errorColor = MaterialTheme.colorScheme.error

    Row(
        modifier = modifier.fillMaxWidth(),
        verticalAlignment = Alignment.Top,
    ) {
        Box(
            modifier = Modifier.size(22.dp),
            contentAlignment = Alignment.Center,
        ) {
            when (stage.status) {
                VideoStageStatus.DONE -> Icon(
                    painter = painterResource(CaptionIcons.CheckCircle),
                    contentDescription = null,
                    tint = colors.positive,
                    modifier = Modifier.size(20.dp),
                )

                VideoStageStatus.FAILED -> Icon(
                    painter = painterResource(CaptionIcons.Close),
                    contentDescription = null,
                    tint = errorColor,
                    modifier = Modifier.size(18.dp),
                )

                VideoStageStatus.SKIPPED -> Icon(
                    painter = painterResource(CaptionIcons.Info),
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(18.dp),
                )

                VideoStageStatus.RUNNING -> CircularProgressIndicator(
                    modifier = Modifier.size(18.dp),
                    color = accent,
                    strokeWidth = 2.dp,
                )

                VideoStageStatus.PENDING -> Box(
                    modifier = Modifier
                        .size(18.dp)
                        .clip(CircleShape)
                        .border(1.5.dp, colors.cardBorder, CircleShape),
                )
            }
        }
        Spacer(Modifier.width(StudioSpacing.sm))
        Column(modifier = Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = stage.title,
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.weight(1f),
                )
                if (live || stage.status != VideoStageStatus.PENDING) {
                    val label: String
                    val labelColor: Color
                    when (stage.status) {
                        VideoStageStatus.DONE -> {
                            label = "Done"
                            labelColor = colors.positive
                        }

                        VideoStageStatus.FAILED -> {
                            label = "Didn't finish"
                            labelColor = errorColor
                        }

                        VideoStageStatus.SKIPPED -> {
                            label = "Skipped"
                            labelColor = MaterialTheme.colorScheme.onSurfaceVariant
                        }

                        VideoStageStatus.RUNNING -> {
                            label = "${stage.progressPercent.coerceIn(0, 100)}%"
                            labelColor = accent
                        }

                        VideoStageStatus.PENDING -> {
                            label = "Next"
                            labelColor = MaterialTheme.colorScheme.onSurfaceVariant
                        }
                    }
                    Spacer(Modifier.width(StudioSpacing.xs))
                    Text(
                        text = label,
                        style = MaterialTheme.typography.labelMedium,
                        color = labelColor,
                        maxLines = 1,
                    )
                }
            }
            Spacer(Modifier.height(2.dp))
            Text(
                text = stage.message?.takeIf { it.isNotBlank() } ?: stage.description,
                style = MaterialTheme.typography.bodySmall,
                color = if (stage.status == VideoStageStatus.FAILED) {
                    errorColor
                } else {
                    MaterialTheme.colorScheme.onSurfaceVariant
                },
            )
            if (stage.status == VideoStageStatus.RUNNING) {
                Spacer(Modifier.height(StudioSpacing.xs))
                LinearProgressIndicator(
                    progress = { stage.progressPercent.coerceIn(0, 100) / 100f },
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(50)),
                    color = accent,
                    trackColor = colors.cardBorder,
                )
            }
        }
    }
}

@Composable
private fun RequiredPackSection(
    pack: RequiredPackUi,
    accent: Color,
    onDownload: () -> Unit,
    onCancelDownload: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = StudioTheme.colors
    Column(modifier = modifier.fillMaxWidth()) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = pack.roleName,
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.weight(1f),
            )
            when (pack.status) {
                ModelStatus.Installed -> Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        painter = painterResource(CaptionIcons.CheckCircle),
                        contentDescription = null,
                        tint = colors.positive,
                        modifier = Modifier.size(16.dp),
                    )
                    Spacer(Modifier.width(4.dp))
                    Text(
                        text = "Ready",
                        style = MaterialTheme.typography.labelMedium,
                        color = colors.positive,
                    )
                }

                is ModelStatus.Downloading -> Text(
                    text = "Downloading",
                    style = MaterialTheme.typography.labelMedium,
                    color = accent,
                )

                is ModelStatus.Failed -> Text(
                    text = "Needs attention",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.error,
                )

                ModelStatus.NotInstalled -> Text(
                    text = "Not downloaded",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        Spacer(Modifier.height(2.dp))
        Text(
            text = "${pack.spec.title} · ${formatFileSize(pack.spec.sizeBytes) ?: "Small download"}",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        when (val status = pack.status) {
            ModelStatus.Installed -> Unit

            ModelStatus.NotInstalled -> {
                Spacer(Modifier.height(StudioSpacing.xs))
                Text(
                    text = pack.spec.description,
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
                Spacer(Modifier.height(StudioSpacing.xs))
                val label = when (status.phase) {
                    DownloadPhase.DOWNLOADING -> status.percent?.let {
                        "Downloading… $it%"
                    } ?: "Starting download…"

                    DownloadPhase.VERIFYING -> "Checking the download…"
                    DownloadPhase.EXTRACTING -> "Finishing the pack…"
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
                Spacer(Modifier.height(StudioSpacing.xs))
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

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun VideoResultContent(
    uiState: VideoCaptionsUiState,
    document: CaptionDocument,
    savingCopy: Boolean,
    onCopySrt: () -> Unit,
    onShareSrt: () -> Unit,
    onShareVideo: () -> Unit,
    onSaveToGallery: () -> Unit,
    onSaveCopyAs: () -> Unit,
    onCancelExport: () -> Unit,
    onRetryExport: () -> Unit,
    onEditSettings: () -> Unit,
    onPickNewVideo: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var copied by remember(document) { mutableStateOf(false) }
    val accent = StudioTheme.colors.videoAccent
    val accentSoft = StudioTheme.colors.videoAccentSoft
    val colors = StudioTheme.colors
    val uncertainCount = remember(document) { document.cues.count { it.uncertain } }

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
                            .background(colors.positiveSoft),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            painter = painterResource(CaptionIcons.CheckCircle),
                            contentDescription = null,
                            tint = colors.positive,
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
                    if (uncertainCount > 0) {
                        InfoPill(
                            text = if (uncertainCount == 1) {
                                "1 to check"
                            } else {
                                "$uncertainCount to check"
                            },
                            icon = CaptionIcons.Info,
                            containerColor = accentSoft,
                            contentColor = accent,
                        )
                    }
                }
                if (uncertainCount > 0) {
                    Spacer(Modifier.height(StudioSpacing.sm))
                    Text(
                        text = "Captions marked Check were less certain. Give them a quick look.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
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
            }
        }

        item {
            ExportCard(
                export = uiState.export,
                savingCopy = savingCopy,
                onShareVideo = onShareVideo,
                onSaveToGallery = onSaveToGallery,
                onSaveCopyAs = onSaveCopyAs,
                onCancelExport = onCancelExport,
                onRetryExport = onRetryExport,
            )
        }

        if (document.cues.isEmpty()) {
            item {
                StudioCard(
                    shape = RoundedCornerShape(20.dp),
                    contentPadding = PaddingValues(StudioSpacing.lg),
                ) {
                    Text(
                        text = "No captions were found in this video.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        } else {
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
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(
                                    text = "${formatDuration(cue.startMs)} – ${formatDuration(cue.endMs)}",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.weight(1f),
                                )
                                if (cue.uncertain) {
                                    InfoPill(
                                        text = "Check",
                                        icon = CaptionIcons.Info,
                                        containerColor = accentSoft,
                                        contentColor = accent,
                                    )
                                }
                            }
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
        }

        item {
            StudioCard(
                shape = RoundedCornerShape(26.dp),
                contentPadding = PaddingValues(StudioSpacing.lg),
            ) {
                CardHeader(
                    icon = CaptionIcons.Subtitles,
                    title = "Caption steps",
                    subtitle = "Here's how each step finished.",
                    accent = accent,
                    accentSoft = accentSoft,
                )
                Spacer(Modifier.height(StudioSpacing.md))
                Column(verticalArrangement = Arrangement.spacedBy(StudioSpacing.md)) {
                    uiState.stages.forEach { stage ->
                        PipelineStageRow(stage = stage, live = true)
                    }
                }
            }
        }

        item {
            Spacer(Modifier.height(StudioSpacing.xs))
            SecondaryActionButton(
                text = "Change settings",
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

@Composable
private fun ExportCard(
    export: VideoExportState,
    savingCopy: Boolean,
    onShareVideo: () -> Unit,
    onSaveToGallery: () -> Unit,
    onSaveCopyAs: () -> Unit,
    onCancelExport: () -> Unit,
    onRetryExport: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val accent = StudioTheme.colors.videoAccent
    val accentSoft = StudioTheme.colors.videoAccentSoft
    val colors = StudioTheme.colors

    StudioCard(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(26.dp),
        contentPadding = PaddingValues(StudioSpacing.lg),
    ) {
        when (export.status) {
            VideoExportStatus.NOT_STARTED,
            VideoExportStatus.RUNNING -> {
                CardHeader(
                    icon = CaptionIcons.Download,
                    title = "Saving captioned video…",
                    subtitle = "This makes a new copy. Your original video stays untouched.",
                    accent = accent,
                    accentSoft = accentSoft,
                )
                Spacer(Modifier.height(StudioSpacing.md))
                val percent = export.progressPercent.coerceIn(0, 100)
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
                    trackColor = colors.cardBorder,
                )
                Spacer(Modifier.height(StudioSpacing.md))
                SecondaryActionButton(
                    text = "Cancel saving",
                    onClick = onCancelExport,
                    modifier = Modifier.fillMaxWidth(),
                )
            }

            VideoExportStatus.DONE -> {
                val outputPath = export.outputPath
                if (outputPath.isNullOrBlank()) {
                    CardHeader(
                        icon = CaptionIcons.Subtitles,
                        title = "Captioned video",
                        subtitle = "The saved video isn't available right now. Try saving it again.",
                        accent = accent,
                        accentSoft = accentSoft,
                    )
                    Spacer(Modifier.height(StudioSpacing.md))
                    PrimaryActionButton(
                        text = "Save video again",
                        onClick = onRetryExport,
                        leadingIcon = CaptionIcons.Download,
                        modifier = Modifier.fillMaxWidth(),
                    )
                } else {
                    val savedName = File(outputPath).name
                    CardHeader(
                        icon = CaptionIcons.CheckCircle,
                        title = "Captioned video saved",
                        subtitle = "A new copy is ready. Your original video wasn't changed.",
                        accent = colors.positive,
                        accentSoft = colors.positiveSoft,
                    )
                    Spacer(Modifier.height(StudioSpacing.sm))
                    Text(
                        text = savedName,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Spacer(Modifier.height(StudioSpacing.md))
                    PrimaryActionButton(
                        text = "Share captioned video",
                        onClick = onShareVideo,
                        enabled = !savingCopy,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Spacer(Modifier.height(StudioSpacing.sm))
                    SecondaryActionButton(
                        text = if (savingCopy) {
                            "Saving copy…"
                        } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                            "Save to Gallery"
                        } else {
                            "Save a copy"
                        },
                        onClick = onSaveToGallery,
                        enabled = !savingCopy,
                        leadingIcon = CaptionIcons.Download,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Spacer(Modifier.height(StudioSpacing.sm))
                    SecondaryActionButton(
                        text = "Save as…",
                        onClick = onSaveCopyAs,
                        enabled = !savingCopy,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }

            VideoExportStatus.FAILED -> {
                CardHeader(
                    icon = CaptionIcons.Info,
                    title = "Captioned video wasn't saved",
                    subtitle = "Your captions are safe. You can try saving again or share the SRT.",
                    accent = accent,
                    accentSoft = accentSoft,
                )
                export.errorMessage?.let { message ->
                    Spacer(Modifier.height(StudioSpacing.sm))
                    Text(
                        text = message,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Spacer(Modifier.height(StudioSpacing.md))
                PrimaryActionButton(
                    text = "Try saving again",
                    onClick = onRetryExport,
                    leadingIcon = CaptionIcons.Download,
                    modifier = Modifier.fillMaxWidth(),
                )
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
