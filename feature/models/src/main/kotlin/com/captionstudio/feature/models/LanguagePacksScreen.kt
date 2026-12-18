package com.captionstudio.feature.models

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.captionstudio.core.designsystem.components.CaptionTopBar
import com.captionstudio.core.designsystem.components.InfoPill
import com.captionstudio.core.designsystem.components.PrimaryActionButton
import com.captionstudio.core.designsystem.components.SecondaryActionButton
import com.captionstudio.core.designsystem.components.StudioBackground
import com.captionstudio.core.designsystem.components.StudioCard
import com.captionstudio.core.designsystem.icons.CaptionIcons
import com.captionstudio.core.designsystem.theme.StudioDimens
import com.captionstudio.core.designsystem.theme.StudioSpacing
import com.captionstudio.core.designsystem.theme.StudioTheme
import com.captionstudio.core.model.SpeechEngineType
import com.captionstudio.core.model.formatFileSize
import com.captionstudio.data.models.DownloadPhase
import com.captionstudio.data.models.ModelStatus

@Composable
fun LanguagePacksScreen(
    onNavigateBack: () -> Unit,
    modifier: Modifier = Modifier,
    viewModel: LanguagePacksViewModel = viewModel(),
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    LaunchedEffect(Unit) { viewModel.onRefresh() }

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
                    title = "Language packs",
                    subtitle = "Download once, caption offline",
                    onNavigateBack = onNavigateBack,
                )
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .verticalScroll(rememberScrollState())
                        .padding(top = StudioSpacing.xs, bottom = StudioSpacing.xl),
                    verticalArrangement = Arrangement.spacedBy(StudioSpacing.lg),
                ) {
                    if (uiState.deviceSummary.isNotBlank()) {
                        Text(
                            text = uiState.deviceSummary,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(horizontal = StudioSpacing.xs),
                        )
                    }
                    uiState.warmNotice?.let { notice ->
                        InlineNotice(notice)
                    }
                    uiState.rows.forEach { row ->
                        ModelPackCard(
                            row = row,
                            onDownload = { viewModel.onDownload(row.spec.id) },
                            onCancel = { viewModel.onCancel(row.spec.id) },
                            onDelete = { viewModel.onDelete(row.spec.id) },
                        )
                    }
                    Text(
                        text = "Packs stay on this phone and are never uploaded. Downloaded packs are checked before use.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = TextAlign.Center,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = StudioSpacing.md),
                    )
                }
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
private fun ModelPackCard(
    row: ModelRowUi,
    onDownload: () -> Unit,
    onCancel: () -> Unit,
    onDelete: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = StudioTheme.colors
    val isStudio = row.spec.engine == SpeechEngineType.WHISPER
    val accent = if (isStudio) colors.videoAccent else colors.liveAccent
    val accentSoft = if (isStudio) colors.videoAccentSoft else colors.liveAccentSoft
    val icon = if (isStudio) CaptionIcons.Sparkle else CaptionIcons.Subtitles
    val languageLabel = row.spec.languageCodes
        ?.joinToString(" · ") { code -> if (code == "hi") "Hindi" else "English" }
        ?: "English · Hindi"

    StudioCard(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(26.dp),
        contentPadding = PaddingValues(StudioSpacing.lg),
    ) {
        Row(verticalAlignment = Alignment.Top) {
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
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        text = row.spec.title,
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.weight(1f),
                    )
                    row.badge?.let { badge ->
                        Spacer(Modifier.width(StudioSpacing.xs))
                        InfoPill(
                            text = badge,
                            containerColor = colors.positiveSoft,
                            contentColor = colors.positive,
                        )
                    }
                }
                Spacer(Modifier.height(2.dp))
                Text(
                    text = row.spec.description,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.height(StudioSpacing.xs))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    InfoPill(text = formatFileSize(row.spec.sizeBytes) ?: "—")
                    Spacer(Modifier.width(StudioSpacing.xs))
                    Text(
                        text = languageLabel,
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                row.note?.let { note ->
                    Spacer(Modifier.height(StudioSpacing.xs))
                    Text(
                        text = note,
                        style = MaterialTheme.typography.bodySmall,
                        color = accent,
                    )
                }
            }
        }

        Spacer(Modifier.height(StudioSpacing.md))

        when (val status = row.status) {
            ModelStatus.NotInstalled -> {
                PrimaryActionButton(
                    text = "Download",
                    onClick = onDownload,
                    leadingIcon = CaptionIcons.Download,
                    modifier = Modifier.fillMaxWidth(),
                )
            }

            is ModelStatus.Downloading -> {
                DownloadProgress(status = status)
                Spacer(Modifier.height(StudioSpacing.sm))
                SecondaryActionButton(
                    text = "Cancel",
                    onClick = onCancel,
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
                        text = "Ready on this phone",
                        style = MaterialTheme.typography.labelLarge,
                        color = colors.positive,
                    )
                }
                Spacer(Modifier.height(StudioSpacing.sm))
                SecondaryActionButton(
                    text = "Remove",
                    onClick = onDelete,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }
    }
}

@Composable
private fun DownloadProgress(
    status: ModelStatus.Downloading,
    modifier: Modifier = Modifier,
) {
    val label = when (status.phase) {
        DownloadPhase.DOWNLOADING -> status.percent?.let { "Downloading… $it%" } ?: "Starting download…"
        DownloadPhase.VERIFYING -> "Checking pack…"
        DownloadPhase.EXTRACTING -> "Finishing pack…"
    }
    Column(modifier = modifier.fillMaxWidth()) {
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
                color = MaterialTheme.colorScheme.primary,
                trackColor = StudioTheme.colors.cardBorder,
            )
        } else {
            LinearProgressIndicator(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(50)),
                color = MaterialTheme.colorScheme.primary,
                trackColor = StudioTheme.colors.cardBorder,
            )
        }
    }
}
