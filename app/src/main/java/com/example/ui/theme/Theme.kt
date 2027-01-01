package com.example.ui.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.unit.dp

private val ProCameraColorScheme = darkColorScheme(
    primary = ProAmber,
    onPrimary = ObsidianBlack,
    primaryContainer = ProAmberDim,
    onPrimaryContainer = ProAmber,
    secondary = PureWhite,
    onSecondary = ObsidianBlack,
    secondaryContainer = PillSurfaceActive,
    onSecondaryContainer = PureWhite,
    tertiary = LevelGreen,
    onTertiary = ObsidianBlack,
    error = RecordCrimson,
    onError = PureWhite,
    background = ObsidianBlack,
    onBackground = PureWhite,
    surface = ChassisSurface,
    onSurface = PureWhite,
    surfaceVariant = PanelDark,
    onSurfaceVariant = SoftWhite,
    outline = HairlineBright,
    outlineVariant = HairlineWhite,
)

private val ProCameraShapes = Shapes(
    extraSmall = RoundedCornerShape(6.dp),
    small = RoundedCornerShape(10.dp),
    medium = RoundedCornerShape(16.dp),
    large = RoundedCornerShape(24.dp),
    extraLarge = RoundedCornerShape(32.dp),
)

@Composable
fun PortraitCameraProTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = ProCameraColorScheme,
        typography = CameraTypography,
        shapes = ProCameraShapes,
        content = content,
    )
}
