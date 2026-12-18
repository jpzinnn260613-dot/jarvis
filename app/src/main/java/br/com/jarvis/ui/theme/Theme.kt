package br.com.jarvis.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import br.com.jarvis.data.ThemeMode

val HudCyan = Color(0xFF00E5FF)

/** Cores de destaque oferecidas na personalização. */
val AccentChoices: List<Pair<String, Color>> = listOf(
    "Ciano" to Color(0xFF00E5FF),
    "Azul" to Color(0xFF448AFF),
    "Verde" to Color(0xFF00E5A0),
    "Roxo" to Color(0xFFB388FF),
    "Laranja" to Color(0xFFFFAB40),
    "Rosa" to Color(0xFFFF6B9D)
)

private fun darkScheme(accent: Color) = darkColorScheme(
    primary = accent,
    onPrimary = Color(0xFF00181D),
    primaryContainer = accent.copy(alpha = 0.25f),
    onPrimaryContainer = Color(0xFFDFF6FF),
    secondary = accent.copy(alpha = 0.8f),
    onSecondary = Color(0xFF00181D),
    tertiary = Color(0xFF00FFAA),
    background = Color(0xFF050B14),
    onBackground = Color(0xFFDFF6FF),
    surface = Color(0xFF0A1626),
    onSurface = Color(0xFFDFF6FF),
    surfaceVariant = Color(0xFF10233D),
    onSurfaceVariant = Color(0xFF9FC6D8),
    outline = Color(0xFF1E4A63),
    error = Color(0xFFFF6B6B)
)

private fun lightScheme(accent: Color) = lightColorScheme(
    primary = accent.copy(red = accent.red * 0.55f, green = accent.green * 0.55f, blue = accent.blue * 0.55f),
    onPrimary = Color.White,
    primaryContainer = accent.copy(alpha = 0.18f),
    onPrimaryContainer = Color(0xFF06222B),
    secondary = accent.copy(alpha = 0.75f),
    onSecondary = Color.White,
    tertiary = Color(0xFF00855C),
    background = Color(0xFFF4F8FB),
    onBackground = Color(0xFF0A1B29),
    surface = Color.White,
    onSurface = Color(0xFF0A1B29),
    surfaceVariant = Color(0xFFDCE9F2),
    onSurfaceVariant = Color(0xFF3D5A6E),
    outline = Color(0xFF9DB8C9),
    error = Color(0xFFBA1A1A)
)

private val JarvisShapes = Shapes(
    small = RoundedCornerShape(8.dp),
    medium = RoundedCornerShape(14.dp),
    large = RoundedCornerShape(20.dp),
    extraLarge = RoundedCornerShape(28.dp)
)

/** Tema claro/escuro/sistema com cor de destaque configurável pelo usuário. */
@Composable
fun JarvisTheme(
    mode: ThemeMode = ThemeMode.DARK,
    accent: Color = HudCyan,
    content: @Composable () -> Unit
) {
    val dark = when (mode) {
        ThemeMode.SYSTEM -> isSystemInDarkTheme()
        ThemeMode.LIGHT -> false
        ThemeMode.DARK -> true
    }
    MaterialTheme(
        colorScheme = if (dark) darkScheme(accent) else lightScheme(accent),
        shapes = JarvisShapes,
        content = content
    )
}
