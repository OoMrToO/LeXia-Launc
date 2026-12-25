// LeXia's own (not Nuvio code): the player's windows in LeXia's colours.
package com.nuvio.tv

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.graphics.Color
import androidx.tv.material3.ExperimentalTvMaterial3Api
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.darkColorScheme
import com.nuvio.tv.ui.theme.LocalNuvioColors
import com.nuvio.tv.ui.theme.LocalNuvioExtendedColors
import com.nuvio.tv.ui.theme.LocalNuvioFocusRingStyle
import com.nuvio.tv.ui.theme.LocalThemePalette
import com.nuvio.tv.ui.theme.NuvioColorScheme
import com.nuvio.tv.ui.theme.NuvioExtendedColors
import com.nuvio.tv.ui.theme.NuvioTheme
import com.nuvio.tv.ui.theme.ThemeColorPalette
import com.nuvio.tv.ui.theme.createFocusRingStyle

/**
 * Nuvio's theme with LeXia's palette in it, so every window the player opens (sound and subtitles,
 * sources, episodes, chapters, speed, "Girişi atla", "Sonraki bölüm") is drawn as LeXia's are:
 * the chosen line a white plate with dark words, a rim in the film's colour on the one under the
 * remote (a white rim vanished on the chosen white line), a clearer plate on focused list rows, and
 * LeXia's dark glass behind. Nuvio's own code stays as it is; only the colours it asks for change.
 */
object LeXiaTheme {
    private val ink = Color(0xFF0B0B0D)

    /** The film's colour, softened toward white so it reads on the dark glass and on a white plate. */
    private fun ring(): Color {
        val a = LeXiaCinema.accent.takeIf { it != 0 }?.let { Color(it) } ?: Color(0xFF8AB4FF)
        val t = 0.25f
        return Color(a.red + (1f - a.red) * t, a.green + (1f - a.green) * t, a.blue + (1f - a.blue) * t, 1f)
    }

    private fun palette(ring: Color) = ThemeColorPalette(
        secondary = Color.White,
        secondaryVariant = Color(0xFFE6E6EA),
        onSecondary = ink,
        onSecondaryVariant = ink,
        accentGradient = listOf(Color.White, Color(0xFFDADAE0)),
        focusRing = ring,
        focusRingGradient = listOf(ring, ring),
        focusBackground = Color.White.copy(alpha = 0.30f),
        background = Color(0xFF0B0B0D),
        backgroundElevated = Color(0xF2161619),
        backgroundCard = Color(0xFF1E1E24),
        surface = Color(0xFF1B1B20),
        surfaceVariant = Color(0xFF26262D),
        panel = Color(0xE61B1B20),
        overlay = Color(0xCC000000),
        field = Color(0xFF22222A),
        menu = Color(0xF21C1C21),
        modal = Color(0xF21C1C21),
        playerOverlay = Color(0xB3000000)
    )

    /**
     * Inside LeXia's glass (the player's side panels: sources, episodes): the panel's own plate is
     * clear, so the glass drawn behind it shows. Only inside [Wrap].
     */
    @Composable
    fun Glass(content: @Composable () -> Unit) {
        val palette = androidx.compose.runtime.remember { palette(ring()).copy(
            backgroundElevated = Color.Transparent,
            // The words on a chosen "Kapat" are a grey nothing here can change: the plate under them stays darker than they are.
            focusBackground = Color.White.copy(alpha = 0.10f)
        ) }
        Provide(palette, content)
    }

    @OptIn(ExperimentalTvMaterial3Api::class)
    @Composable
    fun Wrap(content: @Composable () -> Unit) {
        NuvioTheme {
            val palette = androidx.compose.runtime.remember { palette(ring()) }
            Provide(palette, content)
        }
    }

    @OptIn(ExperimentalTvMaterial3Api::class)
    @Composable
    private fun Provide(palette: ThemeColorPalette, content: @Composable () -> Unit) {
        run {
            val scheme = NuvioColorScheme(palette)
            val extended = NuvioExtendedColors(
                backgroundElevated = scheme.BackgroundElevated,
                backgroundCard = scheme.BackgroundCard,
                textSecondary = scheme.TextSecondary,
                textTertiary = scheme.TextTertiary,
                focusRing = scheme.FocusRing,
                focusBackground = scheme.FocusBackground,
                rating = scheme.Rating
            )
            CompositionLocalProvider(
                LocalNuvioColors provides scheme,
                LocalNuvioExtendedColors provides extended,
                LocalThemePalette provides palette,
                LocalNuvioFocusRingStyle provides createFocusRingStyle(palette)
            ) {
                MaterialTheme(
                    colorScheme = darkColorScheme(
                        primary = Color.White,
                        onPrimary = ink,
                        secondary = scheme.Secondary,
                        onSecondary = scheme.OnSecondary,
                        background = scheme.Background,
                        surface = scheme.Surface,
                        surfaceVariant = scheme.SurfaceVariant,
                        onBackground = scheme.TextPrimary,
                        onSurface = scheme.TextPrimary,
                        onSurfaceVariant = scheme.TextSecondary,
                        error = scheme.Error
                    ),
                    typography = MaterialTheme.typography,
                    content = content
                )
            }
        }
    }
}
