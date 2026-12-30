package dev.fabi.holdshort.ui

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.text.ExperimentalTextApi
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import dev.fabi.holdshort.R

val LocalHoldColors = staticCompositionLocalOf { DarkColors }

@OptIn(ExperimentalTextApi::class)
private val Inter = FontFamily(
    listOf(400, 500, 600).map {
        Font(R.font.inter, FontWeight(it), variationSettings = FontVariation.Settings(FontVariation.weight(it)))
    }
)

private fun style(size: Int, line: Int, weight: Int) = TextStyle(
    fontFamily = Inter,
    fontWeight = FontWeight(weight),
    fontSize = size.sp,
    lineHeight = line.sp,
    fontFeatureSettings = "tnum"
)

private val type = Typography(
    // Large figures look loose at the default spacing.
    displayLarge = style(40, 44, 600).copy(letterSpacing = (-0.02).em),
    displayMedium = style(40, 44, 600),
    displaySmall = style(40, 44, 600),
    headlineLarge = style(24, 28, 500),
    // The large title of the home screen.
    headlineMedium = style(34, 41, 600).copy(letterSpacing = (-0.02).em),
    headlineSmall = style(24, 28, 500),
    titleLarge = style(24, 28, 500),
    titleMedium = style(18, 24, 500),
    titleSmall = style(16, 22, 500),
    bodyLarge = style(16, 22, 400),
    bodyMedium = style(16, 22, 400),
    bodySmall = style(12, 16, 400),
    labelLarge = style(16, 22, 500),
    labelMedium = style(13, 18, 500),
    labelSmall = style(12, 16, 400)
)

@Composable
fun HoldshortTheme(dark: Boolean = isSystemInDarkTheme(), content: @Composable () -> Unit) {
    val c = if (dark) DarkColors else LightColors
    val scheme = (if (dark) darkColorScheme() else lightColorScheme()).copy(
        primary = c.accent,
        onPrimary = if (dark) c.onAccent else c.surface,
        primaryContainer = c.accentFill,
        onPrimaryContainer = c.onAccent,
        secondaryContainer = c.surfaceOverlay,
        onSecondaryContainer = c.onSurface,
        background = c.surface,
        onBackground = c.onSurface,
        surface = c.surface,
        onSurface = c.onSurface,
        onSurfaceVariant = c.onSurfaceMuted,
        surfaceVariant = c.surfaceOverlay,
        surfaceContainerLowest = c.surface,
        surfaceContainerLow = c.surfaceElevated,
        surfaceContainer = c.surfaceElevated,
        surfaceContainerHigh = c.surfaceElevated,
        surfaceContainerHighest = c.surfaceOverlay,
        outline = c.onSurfaceMuted,
        outlineVariant = c.outline,
        error = c.onSurface,
        onError = c.surface
    )
    val shapes = Shapes(
        small = RoundedCornerShape(Radius.small),
        medium = RoundedCornerShape(Radius.medium),
        large = RoundedCornerShape(Radius.large),
        extraLarge = RoundedCornerShape(Radius.hero)
    )
    CompositionLocalProvider(LocalHoldColors provides c, LocalContentColor provides c.onSurface) {
        MaterialTheme(scheme, shapes, type, content)
    }
}
