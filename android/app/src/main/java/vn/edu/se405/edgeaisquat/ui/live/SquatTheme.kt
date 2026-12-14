package vn.edu.se405.edgeaisquat.ui.live

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp

/**
 * Dark "training HUD" palette: the camera image is the background, so text sits on dark
 * glass and colour carries meaning (mint = in template, amber = differs, coral = lost).
 */
object SquatPalette {
    val Ink = Color(0xFF0A1210)
    val Panel = Color(0xFF111B19)
    val PanelHigh = Color(0xFF1A2725)
    val Glass = Color(0xB3101917)
    val Line = Color(0xFF2B3B38)
    val Text = Color(0xFFEEF4F2)
    val Muted = Color(0xFFA3B3AF)
    val Mint = Color(0xFF3DDC97)
    val Amber = Color(0xFFFFB547)
    val Coral = Color(0xFFFF6B6B)
    val Sky = Color(0xFF6EC1FF)
    val Stone = Color(0xFF8C9A96)

    fun of(tone: Tone): Color = when (tone) {
        Tone.GOOD -> Mint
        Tone.WARN -> Amber
        Tone.ALERT -> Coral
        Tone.INFO -> Sky
        Tone.NEUTRAL -> Stone
    }
}

private val SquatColors = darkColorScheme(
    primary = SquatPalette.Mint,
    onPrimary = SquatPalette.Ink,
    secondary = SquatPalette.Sky,
    background = SquatPalette.Ink,
    onBackground = SquatPalette.Text,
    surface = SquatPalette.Panel,
    onSurface = SquatPalette.Text,
    surfaceVariant = SquatPalette.PanelHigh,
    onSurfaceVariant = SquatPalette.Muted,
    surfaceContainerLow = SquatPalette.Panel,
    surfaceContainer = SquatPalette.Panel,
    surfaceContainerHigh = SquatPalette.PanelHigh,
    outline = SquatPalette.Line,
    outlineVariant = SquatPalette.Line,
    error = SquatPalette.Coral,
)

private val base = Typography()

private val SquatType = base.copy(
    displayLarge = base.displayLarge.copy(fontWeight = FontWeight.Black, letterSpacing = (-2).sp),
    titleLarge = base.titleLarge.copy(fontWeight = FontWeight.Bold),
    titleMedium = base.titleMedium.copy(fontWeight = FontWeight.SemiBold),
    labelLarge = base.labelLarge.copy(fontWeight = FontWeight.SemiBold, letterSpacing = 0.2.sp),
)

/** Rep counter: readable from a few metres away while squatting. */
val CounterStyle = TextStyle(fontSize = 56.sp, lineHeight = 56.sp, fontWeight = FontWeight.Black, letterSpacing = (-2).sp)

@Composable
fun SquatTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = SquatColors, typography = SquatType, content = content)
}
