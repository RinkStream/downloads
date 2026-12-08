package com.rinkstream.pricehawk.ui

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.ExperimentalTextApi
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.rinkstream.pricehawk.R

/** The app's own colours, beyond what Material needs. */
@Immutable
data class Palette(
    val paper: Color,
    val card: Color,
    val ink: Color,
    val ink2: Color,
    val muted: Color,
    val hairline: Color,
    val accent: Color,
    val accentSoft: Color,
    val onAccent: Color,
    val down: Color,
    val downSoft: Color,
    val up: Color,
    val upSoft: Color,
    val amber: Color,
    val chart: List<Color>,
)

private val LightPalette = Palette(
    paper = Color(0xFFF3EFE6),
    card = Color(0xFFFBF8F2),
    ink = Color(0xFF191815),
    ink2 = Color(0xFF3D3A34),
    muted = Color(0xFF7A746B),
    hairline = Color(0xFFE0D9CB),
    accent = Color(0xFF2F5D46),
    accentSoft = Color(0xFFDDE7DE),
    onAccent = Color(0xFFF6F3EC),
    down = Color(0xFF1E7A4C),
    downSoft = Color(0xFFD8EBDD),
    up = Color(0xFFB3472D),
    upSoft = Color(0xFFF3DCD3),
    amber = Color(0xFFA8701A),
    chart = listOf(Color(0xFF3E5C76), Color(0xFFA8701A), Color(0xFF8A3B5B), Color(0xFF2D6A6A), Color(0xFF6B5B95), Color(0xFF7A4E2D)),
)

private val DarkPalette = Palette(
    paper = Color(0xFF12120F),
    card = Color(0xFF1C1B18),
    ink = Color(0xFFEFEBE2),
    ink2 = Color(0xFFCFCAC0),
    muted = Color(0xFF948E83),
    hairline = Color(0xFF2E2C27),
    accent = Color(0xFF94C9AA),
    accentSoft = Color(0xFF233A2E),
    onAccent = Color(0xFF0F1F17),
    down = Color(0xFF6CC594),
    downSoft = Color(0xFF1D3326),
    up = Color(0xFFE5876B),
    upSoft = Color(0xFF3A221B),
    amber = Color(0xFFE0B060),
    chart = listOf(Color(0xFF8FB3D3), Color(0xFFE0B060), Color(0xFFD68AA8), Color(0xFF7CC4C4), Color(0xFFB3A5E0), Color(0xFFD9A27A)),
)

val LocalPalette = staticCompositionLocalOf { LightPalette }

object P {
    val c: Palette @Composable get() = LocalPalette.current
}

@OptIn(ExperimentalTextApi::class)
private fun sans(weight: Int) = Font(
    R.font.instrument_sans,
    weight = FontWeight(weight),
    variationSettings = FontVariation.Settings(FontVariation.weight(weight)),
)

@OptIn(ExperimentalTextApi::class)
private fun serif(weight: Int, opsz: Float) = Font(
    R.font.fraunces,
    weight = FontWeight(weight),
    variationSettings = FontVariation.Settings(
        FontVariation.weight(weight),
        FontVariation.Setting("opsz", opsz),
        FontVariation.Setting("SOFT", 50f),
    ),
)

val Sans = FontFamily(sans(400), sans(500), sans(600), sans(700))
/** Display serif for titles and big prices. */
val Serif = FontFamily(serif(400, 72f), serif(500, 72f), serif(600, 72f))

/** Prices line up in columns. */
const val TABULAR = "tnum"

private fun t(size: Int, weight: Int, line: Int, family: FontFamily = Sans, tracking: Double = 0.0) = TextStyle(
    fontFamily = family,
    fontWeight = FontWeight(weight),
    fontSize = size.sp,
    lineHeight = line.sp,
    letterSpacing = tracking.sp,
)

private val AppTypography = Typography(
    displayLarge = t(52, 500, 56, Serif, -1.0),
    displayMedium = t(42, 500, 46, Serif, -0.8),
    displaySmall = t(34, 500, 38, Serif, -0.5),
    headlineLarge = t(30, 500, 34, Serif, -0.4),
    headlineMedium = t(26, 500, 30, Serif, -0.3),
    headlineSmall = t(22, 500, 26, Serif, -0.2),
    titleLarge = t(20, 600, 26),
    titleMedium = t(16, 600, 22),
    titleSmall = t(14, 600, 20),
    bodyLarge = t(16, 400, 23),
    bodyMedium = t(14, 400, 20),
    bodySmall = t(12, 400, 16),
    labelLarge = t(14, 600, 18),
    labelMedium = t(12, 600, 16, tracking = 0.2),
    labelSmall = t(11, 600, 14, tracking = 0.6),
)

private val AppShapes = Shapes(
    extraSmall = RoundedCornerShape(6.dp),
    small = RoundedCornerShape(10.dp),
    medium = RoundedCornerShape(14.dp),
    large = RoundedCornerShape(20.dp),
    extraLarge = RoundedCornerShape(28.dp),
)

@Composable
fun PriceHawkTheme(content: @Composable () -> Unit) {
    val dark = isSystemInDarkTheme()
    val p = if (dark) DarkPalette else LightPalette
    val scheme = if (dark) {
        darkColorScheme(
            primary = p.accent, onPrimary = p.onAccent, primaryContainer = p.accentSoft, onPrimaryContainer = p.ink,
            secondary = p.ink2, background = p.paper, onBackground = p.ink, surface = p.paper, onSurface = p.ink,
            surfaceVariant = p.card, onSurfaceVariant = p.muted, surfaceContainer = p.card, surfaceContainerHigh = p.card,
            surfaceContainerHighest = p.card, surfaceContainerLow = p.card, outline = p.muted, outlineVariant = p.hairline,
            error = p.up, inverseSurface = p.ink, inverseOnSurface = p.paper,
        )
    } else {
        lightColorScheme(
            primary = p.accent, onPrimary = p.onAccent, primaryContainer = p.accentSoft, onPrimaryContainer = p.ink,
            secondary = p.ink2, background = p.paper, onBackground = p.ink, surface = p.paper, onSurface = p.ink,
            surfaceVariant = p.card, onSurfaceVariant = p.muted, surfaceContainer = p.card, surfaceContainerHigh = p.card,
            surfaceContainerHighest = p.card, surfaceContainerLow = p.card, outline = p.muted, outlineVariant = p.hairline,
            error = p.up, inverseSurface = p.ink, inverseOnSurface = p.paper,
        )
    }
    CompositionLocalProvider(LocalPalette provides p) {
        MaterialTheme(colorScheme = scheme, typography = AppTypography, shapes = AppShapes, content = content)
    }
}
