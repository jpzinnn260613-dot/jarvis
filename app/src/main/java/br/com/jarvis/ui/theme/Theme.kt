package br.com.jarvis.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.shapes.Shapes
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.shape.RoundedCornerShape

val HudCyan = Color(0xFF00E5FF)
val HudCyanDim = Color(0xFF4DD0E1)
val HudGreen = Color(0xFF00FFAA)
val HudBackground = Color(0xFF050B14)
val HudSurface = Color(0xFF0A1626)
val HudSurfaceVariant = Color(0xFF10233D)
val HudOnSurface = Color(0xFFDFF6FF)

private val JarvisDarkColors = darkColorScheme(
    primary = HudCyan,
    onPrimary = Color(0xFF00222B),
    primaryContainer = Color(0xFF06384A),
    onPrimaryContainer = HudOnSurface,
    secondary = HudCyanDim,
    onSecondary = Color(0xFF00222B),
    tertiary = HudGreen,
    background = HudBackground,
    onBackground = HudOnSurface,
    surface = HudSurface,
    onSurface = HudOnSurface,
    surfaceVariant = HudSurfaceVariant,
    onSurfaceVariant = Color(0xFF9FC6D8),
    outline = Color(0xFF1E4A63),
    error = Color(0xFFFF6B6B)
)

private val JarvisShapes = Shapes(
    small = RoundedCornerShape(8.dp),
    medium = RoundedCornerShape(14.dp),
    large = RoundedCornerShape(20.dp),
    extraLarge = RoundedCornerShape(28.dp)
)

/** Tema escuro estilo HUD do Homem de Ferro, com destaque azul-ciano. */
@Composable
fun JarvisTheme(
    // O Jarvis é sempre escuro por identidade visual; o parâmetro existe
    // pelo formato convencional do Material 3.
    @Suppress("UNUSED_PARAMETER") darkTheme: Boolean = isSystemInDarkTheme(),
    content: @Composable () -> Unit
) {
    MaterialTheme(
        colorScheme = JarvisDarkColors,
        shapes = JarvisShapes,
        content = content
    )
}
