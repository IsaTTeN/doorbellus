package io.github.isatten.doorbellus.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

/** Brand palette (design/DoorBellus/LEEME.txt). */
object Brand {
    val Night = Color(0xFF0A2A5E)
    val Blue = Color(0xFF1565D8)
    val Sky = Color(0xFF4FC3F7)
    val Ice = Color(0xFFBDE9FF)
    val Yellow = Color(0xFFFFC83D)
}

private val LightColors = lightColorScheme(
    primary = Brand.Blue,
    onPrimary = Color.White,
    primaryContainer = Brand.Ice,
    onPrimaryContainer = Brand.Night,
    secondary = Brand.Yellow,
    onSecondary = Brand.Night,
    tertiary = Brand.Sky,
    onTertiary = Brand.Night,
)

private val DarkColors = darkColorScheme(
    primary = Brand.Sky,
    onPrimary = Brand.Night,
    primaryContainer = Brand.Blue,
    onPrimaryContainer = Color.White,
    secondary = Brand.Yellow,
    onSecondary = Brand.Night,
    tertiary = Brand.Ice,
    onTertiary = Brand.Night,
    background = Color(0xFF061B3D),
    onBackground = Color.White,
    surface = Color(0xFF061B3D),
    onSurface = Color.White,
    surfaceContainer = Brand.Night,
)

// No dynamic (wallpaper) colours: the app keeps its brand look on every phone.
@Composable
fun DoorBellusTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    content: @Composable () -> Unit,
) {
    MaterialTheme(colorScheme = if (darkTheme) DarkColors else LightColors, content = content)
}
