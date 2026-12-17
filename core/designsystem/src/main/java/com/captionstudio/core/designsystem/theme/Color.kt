package com.captionstudio.core.designsystem.theme

import androidx.compose.material3.ColorScheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.Color

// Core brand palette
val Indigo600 = Color(0xFF5B5BF6)
val Indigo500 = Color(0xFF6E6CFA)
val Indigo400 = Color(0xFF9B98FF)
val Indigo700 = Color(0xFF4338CA)
val Violet500 = Color(0xFF8B5CF6)
val Coral500 = Color(0xFFFF6B5E)
val Coral400 = Color(0xFFFF8D80)
val Teal500 = Color(0xFF14B8A6)
val Teal400 = Color(0xFF2DD4BF)

/**
 * App-specific colors that are not represented by Material's ColorScheme.
 */
@Immutable
data class StudioColors(
    val backgroundTop: Color,
    val backgroundBottom: Color,
    val glowPrimary: Color,
    val glowSecondary: Color,
    val cardSurface: Color,
    val cardSurfaceElevated: Color,
    val cardBorder: Color,
    val heroStart: Color,
    val heroEnd: Color,
    val heroGlow: Color,
    val onHero: Color,
    val onHeroMuted: Color,
    val videoAccent: Color,
    val videoAccentSoft: Color,
    val liveAccent: Color,
    val liveAccentSoft: Color,
    val positive: Color,
    val positiveSoft: Color,
    val subtleDivider: Color,
)

internal val LightStudioColors = StudioColors(
    backgroundTop = Color(0xFFF8F6F1),
    backgroundBottom = Color(0xFFEEF0FA),
    glowPrimary = Indigo500,
    glowSecondary = Teal400,
    cardSurface = Color(0xFFFFFFFF),
    cardSurfaceElevated = Color(0xFFFFFDF9),
    cardBorder = Color(0xFFE7E2D9),
    heroStart = Color(0xFF4744E0),
    heroEnd = Color(0xFF7438D8),
    heroGlow = Coral500,
    onHero = Color(0xFFFFFFFF),
    onHeroMuted = Color(0xFFDCD9FF),
    videoAccent = Color(0xFFEB5A4A),
    videoAccentSoft = Color(0xFFFFEEEB),
    liveAccent = Color(0xFF0B9C8E),
    liveAccentSoft = Color(0xFFE2F6F3),
    positive = Color(0xFF0D8A6A),
    positiveSoft = Color(0xFFE2F5EE),
    subtleDivider = Color(0xFFECE8E0),
)

internal val DarkStudioColors = StudioColors(
    backgroundTop = Color(0xFF080C18),
    backgroundBottom = Color(0xFF0E1426),
    glowPrimary = Indigo400,
    glowSecondary = Teal400,
    cardSurface = Color(0xFF12192D),
    cardSurfaceElevated = Color(0xFF18213A),
    cardBorder = Color(0xFF27314D),
    heroStart = Color(0xFF3D3AD8),
    heroEnd = Color(0xFF6B32D4),
    heroGlow = Coral500,
    onHero = Color(0xFFFFFFFF),
    onHeroMuted = Color(0xFFD7D2FF),
    videoAccent = Color(0xFFFF8B7E),
    videoAccentSoft = Color(0xFF3A2229),
    liveAccent = Color(0xFF3FDCCB),
    liveAccentSoft = Color(0xFF12312F),
    positive = Color(0xFF4ADEA5),
    positiveSoft = Color(0xFF12302A),
    subtleDivider = Color(0xFF202A44),
)

internal val LightColorScheme: ColorScheme = lightColorScheme(
    primary = Indigo600,
    onPrimary = Color.White,
    primaryContainer = Color(0xFFE7E5FF),
    onPrimaryContainer = Color(0xFF1E1A66),
    inversePrimary = Indigo400,
    secondary = Teal500,
    onSecondary = Color.White,
    secondaryContainer = Color(0xFFD6F5F0),
    onSecondaryContainer = Color(0xFF063B36),
    tertiary = Coral500,
    onTertiary = Color.White,
    tertiaryContainer = Color(0xFFFFE5E1),
    onTertiaryContainer = Color(0xFF5C170F),
    background = Color(0xFFF8F6F1),
    onBackground = Color(0xFF11162B),
    surface = Color(0xFFFFFDF9),
    onSurface = Color(0xFF11162B),
    surfaceVariant = Color(0xFFECEAF5),
    onSurfaceVariant = Color(0xFF5E6684),
    surfaceTint = Indigo600,
    inverseSurface = Color(0xFF11162B),
    inverseOnSurface = Color(0xFFF7F5F0),
    error = Color(0xFFBA1A1A),
    onError = Color.White,
    errorContainer = Color(0xFFFFDAD6),
    onErrorContainer = Color(0xFF410002),
    outline = Color(0xFFC8C5D8),
    outlineVariant = Color(0xFFE7E2D9),
    scrim = Color.Black,
    surfaceBright = Color(0xFFFFFDF9),
    surfaceDim = Color(0xFFE8E4DB),
    surfaceContainerLowest = Color.White,
    surfaceContainerLow = Color(0xFFFCFAF6),
    surfaceContainer = Color(0xFFF4F1EA),
    surfaceContainerHigh = Color(0xFFECE8DF),
    surfaceContainerHighest = Color(0xFFE5E0D5),
)

internal val DarkColorScheme: ColorScheme = darkColorScheme(
    primary = Color(0xFFB8B5FF),
    onPrimary = Color(0xFF1B176B),
    primaryContainer = Color(0xFF3431A8),
    onPrimaryContainer = Color(0xFFE3E0FF),
    inversePrimary = Indigo600,
    secondary = Color(0xFF5EEAD4),
    onSecondary = Color(0xFF003731),
    secondaryContainer = Color(0xFF0B4F48),
    onSecondaryContainer = Color(0xFFB8F5EC),
    tertiary = Color(0xFFFFB4A8),
    onTertiary = Color(0xFF5D170E),
    tertiaryContainer = Color(0xFF7A281E),
    onTertiaryContainer = Color(0xFFFFDAD4),
    background = Color(0xFF080C18),
    onBackground = Color(0xFFEEF0FA),
    surface = Color(0xFF0D1324),
    onSurface = Color(0xFFEEF0FA),
    surfaceVariant = Color(0xFF1A2238),
    onSurfaceVariant = Color(0xFFAAB2CA),
    surfaceTint = Color(0xFFB8B5FF),
    inverseSurface = Color(0xFFEEF0FA),
    inverseOnSurface = Color(0xFF1A2138),
    error = Color(0xFFFFB4AB),
    onError = Color(0xFF690005),
    errorContainer = Color(0xFF93000A),
    onErrorContainer = Color(0xFFFFDAD6),
    outline = Color(0xFF4A5573),
    outlineVariant = Color(0xFF27314D),
    scrim = Color.Black,
    surfaceBright = Color(0xFF2C3854),
    surfaceDim = Color(0xFF080C18),
    surfaceContainerLowest = Color(0xFF070B15),
    surfaceContainerLow = Color(0xFF101729),
    surfaceContainer = Color(0xFF141D32),
    surfaceContainerHigh = Color(0xFF1B263F),
    surfaceContainerHighest = Color(0xFF24314E),
)
