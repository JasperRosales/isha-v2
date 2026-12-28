package dev.jasper.ishav2.ui.theme

import androidx.compose.material3.ColorScheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.ui.graphics.Color

/**
 * isha's only palette: neutral near-black, three flat greys and one accent.
 * Orange is for the main action and what is active; everything else is grey.
 *
 * Names describe roles: "cream" is the page and "creamDeep" the fill of
 * controls that sit on it (fields, chips, plain buttons). The home-screen
 * widget repeats these values in res/ and widget/IshaWidget.kt.
 */
val IshaCream = Color(0xFF0E0E10)
val IshaCreamDeep = Color(0xFF26262A)
val IshaSurfaceHi = Color(0xFF18181B)
val IshaInk = Color(0xFFEDEDEF)
val IshaMuted = Color(0xFF9C9CA5)
val IshaAccent = Color(0xFFFF8A3D)
val IshaOnAccent = Color(0xFF1B1108)
val IshaAccentSoft = Color(0xFF2C2C31)
val IshaSuccess = Color(0xFF63C79B)
val IshaWarn = Color(0xFFE8B25A)
val IshaDanger = Color(0xFFFF6F61)
val IshaCodeBg = Color(0xFF18181B)
val IshaStroke = Color(0x14FFFFFF)
val IshaScrim = Color(0xB3000000)

internal val IshaColorScheme: ColorScheme = darkColorScheme(
    primary = IshaAccent,
    onPrimary = IshaOnAccent,
    primaryContainer = IshaAccentSoft,
    onPrimaryContainer = IshaInk,
    secondary = IshaAccent,
    onSecondary = IshaOnAccent,
    secondaryContainer = IshaCreamDeep,
    onSecondaryContainer = IshaInk,
    tertiary = IshaSuccess,
    onTertiary = IshaCream,
    background = IshaCream,
    onBackground = IshaInk,
    surface = IshaCream,
    onSurface = IshaInk,
    surfaceVariant = IshaCreamDeep,
    onSurfaceVariant = IshaMuted,
    surfaceTint = Color.Transparent,
    surfaceContainerLowest = IshaCream,
    surfaceContainerLow = IshaCream,
    surfaceContainer = IshaSurfaceHi,
    surfaceContainerHigh = IshaSurfaceHi,
    surfaceContainerHighest = IshaCreamDeep,
    surfaceDim = IshaCream,
    surfaceBright = IshaCreamDeep,
    inverseSurface = IshaInk,
    inverseOnSurface = IshaCream,
    inversePrimary = Color(0xFFB4470B),
    outline = Color(0xFF55555C),
    outlineVariant = IshaStroke,
    scrim = IshaScrim,
    error = IshaDanger,
    onError = Color(0xFF2A0906)
)
