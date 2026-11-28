package com.example.ui.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp

private val DualLinkDarkColorScheme = darkColorScheme(
    primary = CyanChannel1,
    onPrimary = ObsidianCanvas,
    primaryContainer = CyanChannel1Container,
    onPrimaryContainer = CyanChannel1,
    secondary = AmberChannel2,
    onSecondary = ObsidianCanvas,
    secondaryContainer = AmberChannel2Container,
    onSecondaryContainer = AmberChannel2,
    tertiary = TermuxEmerald,
    onTertiary = ObsidianCanvas,
    tertiaryContainer = TermuxEmeraldContainer,
    onTertiaryContainer = TermuxEmerald,
    error = LiveCrimson,
    onError = TextPrimary,
    errorContainer = LiveCrimsonContainer,
    onErrorContainer = LiveCrimson,
    background = ObsidianCanvas,
    onBackground = TextPrimary,
    surface = StudioSurface,
    onSurface = TextPrimary,
    surfaceVariant = StudioSurfaceElevated,
    onSurfaceVariant = TextSecondary,
    surfaceContainerLowest = ObsidianCanvas,
    surfaceContainerLow = StudioSurface,
    surfaceContainer = StudioSurfaceElevated,
    surfaceContainerHigh = StudioSurfaceHighest,
    surfaceContainerHighest = Color(0xFF283447),
    outline = StudioOutline,
    outlineVariant = StudioOutlineSubtle
)

private val DualLinkShapes = Shapes(
    extraSmall = RoundedCornerShape(6.dp),
    small = RoundedCornerShape(10.dp),
    medium = RoundedCornerShape(14.dp),
    large = RoundedCornerShape(18.dp),
    extraLarge = RoundedCornerShape(24.dp)
)

@Composable
fun DualLinkTheme(
    content: @Composable () -> Unit
) {
    MaterialTheme(
        colorScheme = DualLinkDarkColorScheme,
        typography = DualLinkTypography,
        shapes = DualLinkShapes,
        content = content
    )
}
