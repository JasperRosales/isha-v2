package dev.jasper.ishav2.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable

/** isha has one look, whatever the phone's own light/dark setting is. */
@Composable
fun IshaTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = IshaColorScheme,
        typography = IshaTypography,
        shapes = IshaShapes,
        content = content
    )
}
