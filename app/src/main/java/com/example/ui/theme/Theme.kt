package com.example.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.unit.dp

private val DarkColorScheme = darkColorScheme(
    primary = AmberGlow,
    onPrimary = AmberDeep,
    primaryContainer = AmberContainerDark,
    onPrimaryContainer = AmberOnContainerDark,
    secondary = StudioTeal,
    onSecondary = StudioTealDeep,
    secondaryContainer = StudioTealContainerDark,
    onSecondaryContainer = StudioTealOnContainerDark,
    tertiary = AmberBright,
    onTertiary = AmberDeep,
    background = ObsidianBg,
    onBackground = InkCream,
    surface = ObsidianSurface,
    onSurface = InkCream,
    surfaceVariant = ObsidianSurfaceVariant,
    onSurfaceVariant = InkMutedDark,
    surfaceContainerLowest = ObsidianBg,
    surfaceContainerLow = ObsidianSurface,
    surfaceContainer = ObsidianSurfaceVariant,
    surfaceContainerHigh = ObsidianSurfaceHigh,
    surfaceContainerHighest = ObsidianSurfaceHighest,
    outline = ObsidianOutline,
    outlineVariant = ObsidianOutlineVariant,
    error = ErrorDark,
    onError = ErrorContainerDark,
    errorContainer = ErrorContainerDark,
    onErrorContainer = ErrorDark,
)

private val LightColorScheme = lightColorScheme(
    primary = BronzePrimary,
    onPrimary = BronzeOnPrimary,
    primaryContainer = BronzeContainerLight,
    onPrimaryContainer = BronzeOnContainerLight,
    secondary = TealPrimaryLight,
    onSecondary = IvorySurface,
    secondaryContainer = TealContainerLight,
    onSecondaryContainer = TealOnContainerLight,
    tertiary = BronzePrimary,
    onTertiary = BronzeOnPrimary,
    background = IvoryBg,
    onBackground = InkCharcoal,
    surface = IvorySurface,
    onSurface = InkCharcoal,
    surfaceVariant = IvorySurfaceVariant,
    onSurfaceVariant = InkMutedLight,
    surfaceContainerLowest = IvorySurface,
    surfaceContainerLow = IvoryBg,
    surfaceContainer = IvorySurfaceVariant,
    surfaceContainerHigh = IvorySurfaceHigh,
    surfaceContainerHighest = IvorySurfaceHighest,
    outline = IvoryOutline,
    outlineVariant = IvoryOutlineVariant,
    error = ErrorLight,
    onError = IvorySurface,
    errorContainer = ErrorContainerLight,
    onErrorContainer = ErrorLight,
)

val SunoShapes = Shapes(
    small = RoundedCornerShape(10.dp),
    medium = RoundedCornerShape(16.dp),
    large = RoundedCornerShape(22.dp),
    extraLarge = RoundedCornerShape(28.dp),
)

@Composable
fun SunoVoiceTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    content: @Composable () -> Unit
) {
    val colorScheme = if (darkTheme) DarkColorScheme else LightColorScheme

    MaterialTheme(
        colorScheme = colorScheme,
        typography = Typography,
        shapes = SunoShapes,
        content = content
    )
}
