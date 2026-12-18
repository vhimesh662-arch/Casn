package com.captionstudio.feature.live

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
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
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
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
import com.captionstudio.core.designsystem.components.WaveformBars
import com.captionstudio.core.designsystem.icons.CaptionIcons
import com.captionstudio.core.designsystem.theme.CaptionStudioTheme
import com.captionstudio.core.designsystem.theme.StudioDimens
import com.captionstudio.core.designsystem.theme.StudioSpacing
import com.captionstudio.core.designsystem.theme.StudioTheme
import com.captionstudio.core.model.CaptionLanguage
import com.captionstudio.core.model.SpeechEngineType
import com.captionstudio.core.model.formatFileSize
import com.captionstudio.data.models.DownloadPhase
import com.captionstudio.data.models.ModelStatus
import com.captionstudio.data.models.SpeechModelSpec
import com.captionstudio.speech.api.LiveCaptionLine
import com.captionstudio.speech.api.LiveCaptionPhase

@Composable
fun LiveCaptionsScreen(
    onNavigateBack: () -> Unit,
    modifier: Modifier = Modifier,
    viewModel: LiveCaptionsViewModel = viewModel(),
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val context = LocalContext.current
    LaunchedEffect(Unit) { viewModel.onRefresh() }

    val permissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestMultiplePermissions(),
    ) { results ->
        val microphoneGranted =
            results[Manifest.permission.RECORD_AUDIO] == true ||
                ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) ==
                PackageManager.PERMISSION_GRANTED
        if (microphoneGranted) {
            viewModel.onStartRequested()
        } else {
            viewModel.onMicrophonePermissionDenied()
        }
    }

    val requestStart: () -> Unit = {
        val missing = buildList {
            if (ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) !=
                PackageManager.PERMISSION_GRANTED
            ) {
                add(Manifest.permission.RECORD_AUDIO)
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                ContextCompat.checkSelfPermission(
                    context,
                    Manifest.permission.POST_NOTIFICATIONS,
                ) != PackageManager.PERMISSION_GRANTED
            ) {
                add(Manifest.permission.POST_NOTIFICATIONS)
            }
        }
        if (missing.isEmpty()) {
            viewModel.onStartRequested()
        } else {
            permissionLauncher.launch(missing.toTypedArray())
        }
    }

    LiveCaptionsContent(
        uiState = uiState,
        onNavigateBack = onNavigateBack,
        onLanguageSelected = viewModel::onLanguageSelected,
        onEngineSelected = viewModel::onEngineSelected,
        onDownloadPack = viewModel::onDownloadPack,
        onCancelDownload = viewModel::onCancelDownload,
        onStartRequested = requestStart,
        onStopRequested = viewModel::onStopRequested,
        onDismissError = viewModel::onDismissError,
        onClearTranscript = viewModel::onClearTranscript,
        modifier = modifier,
    )
}

@Composable
private fun LiveCaptionsContent(
    uiState: LiveCaptionsUiState,
    onNavigateBack: () -> Unit,
    onLanguageSelected: (CaptionLanguage) -> Unit,
    onEngineSelected: (SpeechEngineType) -> Unit,
    onDownloadPack: () -> Unit,
    onCancelDownload: () -> Unit,
    onStartRequested: () -> Unit,
    onStopRequested: () -> Unit,
    onDismissError: () -> Unit,
    onClearTranscript: () -> Unit,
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
                    LiveStageCard(
                        uiState = uiState,
                        onStartClick = onStartRequested,
                        onStopClick = onStopRequested,
                    )

                    uiState.errorMessage?.let { message ->
                        ErrorNotice(
                            message = message,
                            onDismiss = onDismissError,
                        )
                    }

                    uiState.warmNotice?.let { notice ->
                        InlineNotice(message = notice)
                    }

                    if (uiState.isActive ||
                        uiState.lines.isNotEmpty() ||
                        uiState.partialText.isNotBlank()
                    ) {
                        TranscriptCard(
                            lines = uiState.lines,
                            partialText = uiState.partialText,
                            active = uiState.phase == LiveCaptionPhase.LISTENING,
                            onClear = onClearTranscript,
                        )
                    }

                    LiveEngineCard(
                        uiState = uiState,
                        onEngineSelected = onEngineSelected,
                        onDownloadPack = onDownloadPack,
                        onCancelDownload = onCancelDownload,
                    )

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
    }
}

@Composable
private fun LiveStageCard(
    uiState: LiveCaptionsUiState,
    onStartClick: () -> Unit,
    onStopClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = StudioTheme.colors
    val accent = colors.liveAccent
    val shape = RoundedCornerShape(32.dp)
    val phase = uiState.phase
    val active = phase != LiveCaptionPhase.IDLE
    val listening = phase == LiveCaptionPhase.LISTENING
    val canStart = uiState.canStart
    val buttonEnabled = active || canStart

    val selected = uiState.selectedOption
    val needsDownload = selected?.modelSpec != null &&
        selected.modelStatus != ModelStatus.Installed

    val statusText = when {
        listening -> "Listening…"
        phase == LiveCaptionPhase.STARTING -> "Starting…"
        canStart -> "Ready when you are"
        else -> "Setup needed"
    }
    val statusContainer = if (listening || canStart) {
        colors.positiveSoft
    } else {
        colors.liveAccentSoft
    }
    val statusContent = if (listening || canStart) colors.positive else accent

    val title = when {
        listening -> "Listening…"
        phase == LiveCaptionPhase.STARTING -> "Getting ready…"
        canStart -> "Your words, as you speak."
        else -> "Almost ready."
    }
    val description = when {
        listening -> "Speak normally. Tap stop when you're done. Captions appear just below."
        phase == LiveCaptionPhase.STARTING -> "Hang tight while live captions start."
        needsDownload -> "Download the selected pack below, then tap the microphone to start."
        !canStart -> "Pick a caption option that fits this phone to start live captions."
        else -> "Tap the microphone and start talking. Captions will appear here in real time — right on your phone."
    }
    val actionLabel = when {
        active -> "Tap to stop"
        canStart -> "Tap to start"
        else -> "Setup needed"
    }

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
                    text = statusText,
                    containerColor = statusContainer,
                    contentColor = statusContent,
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
                active = listening,
                barColor = accent,
                barCount = 32,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(104.dp),
            )
            Spacer(Modifier.height(StudioSpacing.xxl))

            Text(
                text = title,
                style = MaterialTheme.typography.headlineSmall,
                color = MaterialTheme.colorScheme.onSurface,
                textAlign = TextAlign.Center,
            )
            Spacer(Modifier.height(StudioSpacing.sm))
            Text(
                text = description,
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
                        .background(
                            if (buttonEnabled) {
                                accent.copy(alpha = 0.14f)
                            } else {
                                colors.cardBorder.copy(alpha = 0.35f)
                            },
                        ),
                )
                Surface(
                    modifier = Modifier
                        .size(76.dp)
                        .clip(CircleShape)
                        .clickable(
                            enabled = buttonEnabled,
                            role = Role.Button,
                            onClick = { if (active) onStopClick() else onStartClick() },
                        ),
                    shape = CircleShape,
                    color = if (buttonEnabled) accent else colors.cardBorder,
                    contentColor = if (buttonEnabled) {
                        Color.White
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    },
                    shadowElevation = 0.dp,
                    tonalElevation = 0.dp,
                ) {
                    Box(
                        modifier = Modifier.fillMaxSize(),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            painter = painterResource(
                                if (active) CaptionIcons.Stop else CaptionIcons.Mic,
                            ),
                            contentDescription = if (active) {
                                "Stop live captions"
                            } else {
                                "Start live captions"
                            },
                            modifier = Modifier.size(if (active) 26.dp else 30.dp),
                        )
                    }
                }
            }
            Spacer(Modifier.height(StudioSpacing.sm))
            Text(
                text = actionLabel,
                style = MaterialTheme.typography.labelLarge,
                color = if (buttonEnabled) accent else MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun TranscriptCard(
    lines: List<LiveCaptionLine>,
    partialText: String,
    active: Boolean,
    onClear: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val accent = StudioTheme.colors.liveAccent
    val accentSoft = StudioTheme.colors.liveAccentSoft
    StudioCard(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(26.dp),
        contentPadding = PaddingValues(StudioSpacing.lg),
    ) {
        CardHeader(
            icon = CaptionIcons.Subtitles,
            title = "Live transcript",
            subtitle = if (active) {
                "Captions appear as you speak."
            } else {
                "Captions from this session."
            },
            accent = accent,
            accentSoft = accentSoft,
        )
        Spacer(Modifier.height(StudioSpacing.md))
        if (lines.isEmpty() && partialText.isBlank()) {
            Text(
                text = "Your captions will appear here as you speak.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        } else {
            Column(verticalArrangement = Arrangement.spacedBy(StudioSpacing.xs)) {
                lines.forEach { line ->
                    Text(
                        text = line.text,
                        style = MaterialTheme.typography.bodyLarge,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                }
                if (partialText.isNotBlank()) {
                    Text(
                        text = partialText,
                        style = MaterialTheme.typography.bodyLarge,
                        color = accent,
                    )
                }
            }
        }
        if (lines.isNotEmpty() && !active) {
            Spacer(Modifier.height(StudioSpacing.md))
            SecondaryActionButton(
                text = "Clear transcript",
                onClick = onClear,
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}

@Composable
private fun LiveEngineCard(
    uiState: LiveCaptionsUiState,
    onEngineSelected: (SpeechEngineType) -> Unit,
    onDownloadPack: () -> Unit,
    onCancelDownload: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val accent = StudioTheme.colors.liveAccent
    val accentSoft = StudioTheme.colors.liveAccentSoft
    StudioCard(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(26.dp),
        contentPadding = PaddingValues(StudioSpacing.lg),
    ) {
        CardHeader(
            icon = CaptionIcons.Sparkle,
            title = "Caption option",
            subtitle = "Pick the best fit for your phone. We mark our top pick.",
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
        CardHeader(
            icon = CaptionIcons.Subtitles,
            title = "Caption language",
            subtitle = "Pick the language you'll be speaking.",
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
                    selected = language == selectedLanguage,
                    onClick = { onLanguageSelected(language) },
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
private fun InlineNotice(
    message: String,
    modifier: Modifier = Modifier,
) {
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(18.dp),
        color = StudioTheme.colors.liveAccentSoft,
        contentColor = StudioTheme.colors.liveAccent,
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

@Preview(showBackground = true, widthDp = 390, heightDp = 900)
@Composable
private fun LiveCaptionsPreview() {
    CaptionStudioTheme(darkTheme = false) {
        LiveCaptionsContent(
            uiState = LiveCaptionsUiState(),
            onNavigateBack = {},
            onLanguageSelected = {},
            onEngineSelected = {},
            onDownloadPack = {},
            onCancelDownload = {},
            onStartRequested = {},
            onStopRequested = {},
            onDismissError = {},
            onClearTranscript = {},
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
            onEngineSelected = {},
            onDownloadPack = {},
            onCancelDownload = {},
            onStartRequested = {},
            onStopRequested = {},
            onDismissError = {},
            onClearTranscript = {},
        )
    }
}
