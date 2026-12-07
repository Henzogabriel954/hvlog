package online.hcraft.hvlog.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

private val StudioColors = darkColorScheme(
    primary = ShutterRed,
    onPrimary = StudioBlack,
    primaryContainer = Color(0xFF5B1714),
    onPrimaryContainer = Color(0xFFFFDAD5),
    secondary = TimestampAmber,
    onSecondary = StudioBlack,
    secondaryContainer = Color(0xFF452C0B),
    onSecondaryContainer = Color(0xFFFFDDB1),
    tertiary = StudioMuted,
    onTertiary = StudioBlack,
    tertiaryContainer = Color(0xFF36363F),
    onTertiaryContainer = StudioWhite,
    background = StudioBlack,
    onBackground = StudioWhite,
    surface = StudioPanel,
    onSurface = StudioWhite,
    surfaceVariant = StudioBorder,
    onSurfaceVariant = StudioMuted,
    surfaceDim = StudioBlack,
    surfaceBright = Color(0xFF33333A),
    surfaceContainerLowest = StudioBlack,
    surfaceContainerLow = Color(0xFF111115),
    surfaceContainer = StudioPanel,
    surfaceContainerHigh = Color(0xFF1C1C21),
    surfaceContainerHighest = StudioBorder,
    outline = Color(0xFF767681),
    outlineVariant = StudioBorder,
    error = Color(0xFFFFB4AB),
    onError = Color(0xFF690005),
    errorContainer = Color(0xFF93000A),
    onErrorContainer = Color(0xFFFFDAD6),
    inverseSurface = StudioWhite,
    inverseOnSurface = StudioPanel,
    inversePrimary = Color(0xFFB7251D),
    scrim = Color.Black,
)

@Composable
fun TeamVlogTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = StudioColors, typography = StudioTypography, content = content)
}
