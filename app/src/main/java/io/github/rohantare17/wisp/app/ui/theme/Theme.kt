package io.github.rohantare17.wisp.app.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import io.github.rohantare17.wisp.Palette

/** The app's own palette (Indigo, Aurora, Winter), for colours Material 3 has no slot for. */
val LocalPalette = staticCompositionLocalOf { Palette.INDIGO }

/** Material 3 theme built from the palette chosen in Settings. Always dark: the app's look. */
@Composable
fun WispTheme(content: @Composable () -> Unit) {
    val pal = Palette.current(LocalContext.current)
    val scheme = darkColorScheme(
        primary = Color(pal.primary), onPrimary = Color(pal.onPrimary),
        secondary = Color(pal.accent), onSecondary = Color(pal.text),
        tertiary = Color(pal.accent3),
        background = Color(pal.bg), onBackground = Color(pal.text),
        surface = Color(pal.bg), onSurface = Color(pal.text),
        surfaceContainer = Color(pal.surface), surfaceContainerHigh = Color(pal.surface),
        surfaceVariant = Color(pal.surface), onSurfaceVariant = Color(pal.muted),
        outline = Color(pal.outline), outlineVariant = Color(pal.outline),
    )
    androidx.compose.runtime.CompositionLocalProvider(LocalPalette provides pal) {
        MaterialTheme(colorScheme = scheme, content = content)
    }
}
