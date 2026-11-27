package com.example.ui.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.unit.dp

private val RelayPulseDarkColorScheme = darkColorScheme(
    primary = EmeraldSignal,
    onPrimary = OnEmeraldSignal,
    primaryContainer = EmeraldContainer,
    onPrimaryContainer = OnEmeraldContainer,
    secondary = CyanTelemetry,
    onSecondary = OnCyanTelemetry,
    secondaryContainer = CyanContainer,
    onSecondaryContainer = OnCyanContainer,
    tertiary = AmberPulse,
    onTertiary = OnAmberPulse,
    tertiaryContainer = AmberContainer,
    onTertiaryContainer = OnAmberContainer,
    error = CoralAlert,
    onError = OnCoralAlert,
    errorContainer = CoralContainer,
    onErrorContainer = OnCoralContainer,
    background = ObsidianSlate,
    onBackground = SlateInk,
    surface = CarbonSlate,
    onSurface = SlateInk,
    surfaceVariant = ElevatedSlate,
    onSurfaceVariant = SlateMuted,
    surfaceContainerLowest = ObsidianSlate,
    surfaceContainerLow = CarbonSlate,
    surfaceContainer = CarbonSlate,
    surfaceContainerHigh = ElevatedSlate,
    surfaceContainerHighest = HighestSlate,
    outline = MutedOutline,
    outlineVariant = HairlineSlate
)

val RelayPulseShapes = Shapes(
    extraSmall = RoundedCornerShape(6.dp),
    small = RoundedCornerShape(10.dp),
    medium = RoundedCornerShape(14.dp),
    large = RoundedCornerShape(18.dp),
    extraLarge = RoundedCornerShape(24.dp)
)

@Composable
fun RelayPulseTheme(
    content: @Composable () -> Unit
) {
    MaterialTheme(
        colorScheme = RelayPulseDarkColorScheme,
        typography = RelayPulseTypography,
        shapes = RelayPulseShapes,
        content = content
    )
}
