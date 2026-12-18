package com.captionstudio.feature.home

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.captionstudio.core.designsystem.components.BrandMark
import com.captionstudio.core.designsystem.components.InfoPill
import com.captionstudio.core.designsystem.components.SectionHeader
import com.captionstudio.core.designsystem.components.StudioBackground
import com.captionstudio.core.designsystem.components.StudioCard
import com.captionstudio.core.designsystem.components.WaveformBars
import com.captionstudio.core.designsystem.icons.CaptionIcons
import com.captionstudio.core.designsystem.theme.CaptionStudioTheme
import com.captionstudio.core.designsystem.theme.StudioDimens
import com.captionstudio.core.designsystem.theme.StudioSpacing
import com.captionstudio.core.designsystem.theme.StudioTheme

@Composable
fun HomeScreen(
    onOpenVideoCaptions: () -> Unit,
    onOpenLiveCaptions: () -> Unit,
    onOpenLanguagePacks: () -> Unit,
    modifier: Modifier = Modifier,
) {
    StudioBackground(modifier = modifier) {
        Box(
            modifier = Modifier.fillMaxSize(),
            contentAlignment = Alignment.TopCenter,
        ) {
            LazyColumn(
                modifier = Modifier
                    .fillMaxHeight()
                    .widthIn(max = StudioDimens.maxContentWidth)
                    .fillMaxWidth()
                    .windowInsetsPadding(WindowInsets.statusBars)
                    .navigationBarsPadding(),
                contentPadding = PaddingValues(
                    start = StudioDimens.screenHorizontalPadding,
                    end = StudioDimens.screenHorizontalPadding,
                    top = StudioSpacing.md,
                    bottom = StudioSpacing.xxl,
                ),
                verticalArrangement = Arrangement.spacedBy(StudioSpacing.xl),
            ) {
                item(key = "top_bar") {
                    HomeTopBar()
                }
                item(key = "hero") {
                    HomeHeroCard()
                }
                item(key = "features") {
                    Column(verticalArrangement = Arrangement.spacedBy(StudioSpacing.md)) {
                        SectionHeader(
                            title = "What would you like to caption?",
                            subtitle = "Two simple ways to turn speech into text.",
                        )
                        BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
                            if (maxWidth >= 560.dp) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(StudioSpacing.md),
                                ) {
                                    VideoFeatureCard(
                                        onClick = onOpenVideoCaptions,
                                        modifier = Modifier.weight(1f),
                                    )
                                    LiveFeatureCard(
                                        onClick = onOpenLiveCaptions,
                                        modifier = Modifier.weight(1f),
                                    )
                                }
                            } else {
                                Column(verticalArrangement = Arrangement.spacedBy(StudioSpacing.md)) {
                                    VideoFeatureCard(
                                        onClick = onOpenVideoCaptions,
                                        modifier = Modifier.fillMaxWidth(),
                                    )
                                    LiveFeatureCard(
                                        onClick = onOpenLiveCaptions,
                                        modifier = Modifier.fillMaxWidth(),
                                    )
                                }
                            }
                        }
                    }
                }
                item(key = "language_packs") {
                    Column(verticalArrangement = Arrangement.spacedBy(StudioSpacing.md)) {
                        SectionHeader(
                            title = "Offline language packs",
                            subtitle = "Download once, then caption without internet.",
                        )
                        LanguagePacksFeatureCard(onClick = onOpenLanguagePacks)
                    }
                }
                item(key = "privacy") {
                    Column(verticalArrangement = Arrangement.spacedBy(StudioSpacing.md)) {
                        SectionHeader(
                            title = "Private by design",
                            subtitle = "Everything important happens on your device.",
                        )
                        PrivacyStrip()
                    }
                }
                item(key = "footer") {
                    Text(
                        text = "Made for stories, lectures, reels and everyday conversations.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.8f),
                        textAlign = TextAlign.Center,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = StudioSpacing.xs),
                    )
                }
            }
        }
    }
}

@Composable
private fun HomeTopBar(modifier: Modifier = Modifier) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(top = StudioSpacing.xs),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        BrandMark(size = 42.dp)
        Spacer(Modifier.width(StudioSpacing.sm))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = "Caption Studio",
                style = MaterialTheme.typography.titleLarge,
                color = MaterialTheme.colorScheme.onBackground,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = "Private. Offline. Yours.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
            )
        }
        Spacer(Modifier.width(StudioSpacing.xs))
        InfoPill(
            text = "On-device",
            icon = CaptionIcons.Lock,
            containerColor = StudioTheme.colors.positiveSoft,
            contentColor = StudioTheme.colors.positive,
        )
    }
}

@Composable
private fun HomeHeroCard(modifier: Modifier = Modifier) {
    val colors = StudioTheme.colors
    val shape = RoundedCornerShape(30.dp)

    Box(
        modifier = modifier
            .fillMaxWidth()
            .clip(shape)
            .background(Brush.linearGradient(listOf(colors.heroStart, colors.heroEnd))),
    ) {
        Canvas(modifier = Modifier.matchParentSize()) {
            val width = size.width
            val height = size.height

            val glowCenter = Offset(width * 0.96f, height * 0.02f)
            val glowRadius = width * 0.62f
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(
                        colors.heroGlow.copy(alpha = 0.46f),
                        Color.Transparent,
                    ),
                    center = glowCenter,
                    radius = glowRadius,
                ),
                radius = glowRadius,
                center = glowCenter,
            )

            val lowerGlowCenter = Offset(width * 0.06f, height * 1.05f)
            val lowerGlowRadius = width * 0.58f
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(
                        Color.White.copy(alpha = 0.16f),
                        Color.Transparent,
                    ),
                    center = lowerGlowCenter,
                    radius = lowerGlowRadius,
                ),
                radius = lowerGlowRadius,
                center = lowerGlowCenter,
            )
        }

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(StudioSpacing.xl),
        ) {
            InfoPill(
                text = "On-device · Private",
                icon = CaptionIcons.Sparkle,
                containerColor = Color.White.copy(alpha = 0.14f),
                contentColor = colors.onHero,
            )
            Spacer(Modifier.height(StudioSpacing.lg))
            Text(
                text = "Turn any voice into clear captions.",
                style = MaterialTheme.typography.displaySmall,
                color = colors.onHero,
            )
            Spacer(Modifier.height(StudioSpacing.sm))
            Text(
                text = "Captions for your videos and live conversations — created right on your phone.",
                style = MaterialTheme.typography.bodyMedium,
                color = colors.onHeroMuted,
                modifier = Modifier.fillMaxWidth(0.94f),
            )
            Spacer(Modifier.height(StudioSpacing.xl))
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.Bottom,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.weight(1f),
                ) {
                    Icon(
                        painter = painterResource(CaptionIcons.Lock),
                        contentDescription = null,
                        tint = colors.onHero.copy(alpha = 0.92f),
                        modifier = Modifier.size(15.dp),
                    )
                    Spacer(Modifier.width(6.dp))
                    Text(
                        text = "Nothing leaves your phone",
                        style = MaterialTheme.typography.labelMedium,
                        color = colors.onHero.copy(alpha = 0.92f),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Spacer(Modifier.width(StudioSpacing.sm))
                WaveformBars(
                    active = false,
                    barColor = colors.onHero.copy(alpha = 0.55f),
                    barCount = 14,
                    modifier = Modifier
                        .width(84.dp)
                        .height(28.dp),
                )
            }
        }
    }
}

@Composable
private fun VideoFeatureCard(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    FeatureCard(
        title = "Video Auto Captions",
        description = "Pick a video and turn its soundtrack into clean, editable subtitles.",
        actionLabel = "Choose a video",
        icon = CaptionIcons.VideoLibrary,
        accentColor = StudioTheme.colors.videoAccent,
        accentSoftColor = StudioTheme.colors.videoAccentSoft,
        onClick = onClick,
        modifier = modifier,
    )
}

@Composable
private fun LiveFeatureCard(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    FeatureCard(
        title = "Live Captions",
        description = "Follow conversations as they happen, with captions that keep up in real time.",
        actionLabel = "Start listening",
        icon = CaptionIcons.Mic,
        accentColor = StudioTheme.colors.liveAccent,
        accentSoftColor = StudioTheme.colors.liveAccentSoft,
        onClick = onClick,
        modifier = modifier,
    )
}

@Composable
private fun LanguagePacksFeatureCard(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    FeatureCard(
        title = "Language packs",
        description = "See which offline pack is best for your phone, download it once, and manage storage.",
        actionLabel = "Manage packs",
        icon = CaptionIcons.Download,
        accentColor = MaterialTheme.colorScheme.primary,
        accentSoftColor = MaterialTheme.colorScheme.primaryContainer,
        onClick = onClick,
        modifier = modifier,
    )
}

@Composable
private fun FeatureCard(
    title: String,
    description: String,
    actionLabel: String,
    icon: Int,
    accentColor: Color,
    accentSoftColor: Color,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = StudioTheme.colors

    Surface(
        onClick = onClick,
        modifier = modifier,
        shape = RoundedCornerShape(28.dp),
        color = colors.cardSurface,
        border = androidx.compose.foundation.BorderStroke(1.dp, colors.cardBorder),
        shadowElevation = 0.dp,
        tonalElevation = 0.dp,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(StudioSpacing.lg),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Box(
                    modifier = Modifier
                        .size(52.dp)
                        .clip(RoundedCornerShape(18.dp))
                        .background(accentSoftColor),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        painter = painterResource(icon),
                        contentDescription = null,
                        tint = accentColor,
                        modifier = Modifier.size(26.dp),
                    )
                }
                Surface(
                    shape = CircleShape,
                    color = colors.cardSurfaceElevated,
                    border = androidx.compose.foundation.BorderStroke(1.dp, colors.cardBorder),
                    shadowElevation = 0.dp,
                ) {
                    Box(
                        modifier = Modifier.size(38.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            painter = painterResource(CaptionIcons.ChevronRight),
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(20.dp),
                        )
                    }
                }
            }

            Spacer(Modifier.height(StudioSpacing.lg))
            Text(
                text = title,
                style = MaterialTheme.typography.headlineSmall,
                color = MaterialTheme.colorScheme.onSurface,
            )
            Spacer(Modifier.height(StudioSpacing.xs))
            Text(
                text = description,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(StudioSpacing.lg))
            Row(
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = actionLabel,
                    style = MaterialTheme.typography.labelLarge,
                    color = accentColor,
                )
                Spacer(Modifier.width(6.dp))
                Icon(
                    painter = painterResource(CaptionIcons.ArrowForward),
                    contentDescription = null,
                    tint = accentColor,
                    modifier = Modifier.size(18.dp),
                )
            }
        }
    }
}

@Composable
private fun PrivacyStrip(modifier: Modifier = Modifier) {
    StudioCard(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(28.dp),
        contentPadding = PaddingValues(StudioSpacing.lg),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.Top,
        ) {
            PrivacyPoint(
                icon = CaptionIcons.Lock,
                title = "On-device",
                body = "Captions never leave your phone.",
                modifier = Modifier.weight(1f),
            )
            PrivacyDivider()
            PrivacyPoint(
                icon = CaptionIcons.Offline,
                title = "Works offline",
                body = "No cloud account required.",
                modifier = Modifier.weight(1f),
            )
            PrivacyDivider()
            PrivacyPoint(
                icon = CaptionIcons.Download,
                title = "Yours to keep",
                body = "Save and share subtitles easily.",
                modifier = Modifier.weight(1f),
            )
        }
    }
}

@Composable
private fun PrivacyPoint(
    icon: Int,
    title: String,
    body: String,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier.padding(horizontal = StudioSpacing.xs),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(
            modifier = Modifier
                .size(38.dp)
                .clip(RoundedCornerShape(13.dp))
                .background(MaterialTheme.colorScheme.primaryContainer),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                painter = painterResource(icon),
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(19.dp),
            )
        }
        Spacer(Modifier.height(StudioSpacing.sm))
        Text(
            text = title,
            style = MaterialTheme.typography.titleSmall,
            color = MaterialTheme.colorScheme.onSurface,
            textAlign = TextAlign.Center,
            maxLines = 1,
        )
        Spacer(Modifier.height(2.dp))
        Text(
            text = body,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )
    }
}

@Composable
private fun PrivacyDivider() {
    Box(
        modifier = Modifier
            .padding(top = StudioSpacing.xs, start = StudioSpacing.xxs, end = StudioSpacing.xxs)
            .width(1.dp)
            .height(96.dp)
            .background(StudioTheme.colors.subtleDivider),
    )
}

@Preview(showBackground = true, widthDp = 390, heightDp = 900)
@Composable
private fun HomeScreenPreview() {
    CaptionStudioTheme(darkTheme = false) {
        HomeScreen(
            onOpenVideoCaptions = {},
            onOpenLiveCaptions = {},
            onOpenLanguagePacks = {},
        )
    }
}

@Preview(showBackground = true, widthDp = 390, heightDp = 900)
@Composable
private fun HomeScreenDarkPreview() {
    CaptionStudioTheme(darkTheme = true) {
        HomeScreen(
            onOpenVideoCaptions = {},
            onOpenLiveCaptions = {},
            onOpenLanguagePacks = {},
        )
    }
}
