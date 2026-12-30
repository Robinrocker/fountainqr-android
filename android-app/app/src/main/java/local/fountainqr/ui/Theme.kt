package local.fountainqr.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

val DeepSpace = Color(0xFF07090E)
val Panel = Color(0xFF0E131C)
val PanelEdge = Color(0xFF1C2533)
val LaserCyan = Color(0xFF00E5FF)
val DropGreen = Color(0xFF00F5A0)
val LossAmber = Color(0xFFFFB300)
val TextMain = Color(0xFFE6F1FF)
val TextDim = Color(0xFF7F8EA3)

private val Colors = darkColorScheme(
    primary = LaserCyan,
    onPrimary = DeepSpace,
    secondary = DropGreen,
    onSecondary = DeepSpace,
    secondaryContainer = PanelEdge,
    onSecondaryContainer = LaserCyan,
    tertiary = LossAmber,
    background = DeepSpace,
    onBackground = TextMain,
    surface = DeepSpace,
    onSurface = TextMain,
    surfaceVariant = PanelEdge,
    onSurfaceVariant = TextDim,
    surfaceContainer = Panel,
    outline = PanelEdge,
    error = LossAmber,
)

@Composable
fun FountainQrTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = Colors, content = content)
}
