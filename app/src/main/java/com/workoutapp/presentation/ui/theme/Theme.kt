package com.workoutapp.presentation.ui.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.unit.dp

private val WolfColors = darkColorScheme(
    primary = WolfBlue, onPrimary = Ink,
    primaryContainer = NightRaised, onPrimaryContainer = TextPrimary,
    secondary = Moon, onSecondary = Ink,
    secondaryContainer = NightRaised, onSecondaryContainer = TextPrimary,
    tertiary = Moon, onTertiary = Ink,
    tertiaryContainer = NightSurface, onTertiaryContainer = TextPrimary,
    background = NightBg, onBackground = TextPrimary,
    surface = NightSurface, onSurface = TextPrimary,
    surfaceVariant = NightSurface, onSurfaceVariant = TextMuted,
    surfaceTint = NightSurface,
    error = BloodMoon, onError = Ink,
    errorContainer = NightSurface, onErrorContainer = TextPrimary,
    outline = NightRaised, outlineVariant = NightRaised
)

private val Square = RoundedCornerShape(0.dp)
private val WolfShapes = Shapes(Square, Square, Square, Square, Square)

/** Dark only: the look is built on the artwork's night sky. */
@Composable
fun WorkoutAppTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = WolfColors, typography = Typography, shapes = WolfShapes, content = content)
}
