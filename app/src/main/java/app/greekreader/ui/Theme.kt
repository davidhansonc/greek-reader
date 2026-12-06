package app.greekreader.ui

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import app.greekreader.platform.platformGreekFont
import app.greekreader.platform.systemColors

/** Noto Serif, which covers polytonic Greek: Android's own serif; bundled in the Mac app. */
val GreekFont: FontFamily = platformGreekFont

private val Light = lightColorScheme(
    primary = Color(0xFF7A4A1E),
    secondary = Color(0xFF6B5D4F),
    background = Color(0xFFFBF8F3),
    surface = Color(0xFFFBF8F3),
)
private val Dark = darkColorScheme(
    primary = Color(0xFFE2B98A),
    secondary = Color(0xFFD3C4B4),
)

@Composable
fun GreekReaderTheme(content: @Composable () -> Unit) {
    val dark = isSystemInDarkTheme()
    val colors = systemColors(dark) ?: if (dark) Dark else Light
    MaterialTheme(colorScheme = colors, content = content)
}
