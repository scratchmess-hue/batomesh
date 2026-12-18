package np.org.batomesh.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

val GlacierSlate = Color(0xFF0F172A)
val SlateSurface = Color(0xFF1E293B)
val SlateCard = Color(0xFF263349)
val SignalAmber = Color(0xFFF59E0B)
val EmergencyCrimson = Color(0xFFDC2626)
val ClearEmerald = Color(0xFF10B981)
val SkyCyan = Color(0xFF38BDF8)

private val DarkColors = darkColorScheme(
    primary = SignalAmber,
    onPrimary = GlacierSlate,
    secondary = SkyCyan,
    onSecondary = GlacierSlate,
    tertiary = ClearEmerald,
    error = EmergencyCrimson,
    background = GlacierSlate,
    onBackground = Color(0xFFF8FAFC),
    surface = SlateSurface,
    onSurface = Color(0xFFF8FAFC),
    surfaceVariant = SlateCard,
    onSurfaceVariant = Color(0xFFCBD5E1)
)

private val LightColors = lightColorScheme(
    primary = Color(0xFFD97706),
    onPrimary = Color.White,
    secondary = Color(0xFF0284C7),
    onSecondary = Color.White,
    tertiary = ClearEmerald,
    error = EmergencyCrimson,
    background = Color(0xFFF1F5F9),
    onBackground = GlacierSlate,
    surface = Color.White,
    onSurface = GlacierSlate,
    surfaceVariant = Color(0xFFE2E8F0),
    onSurfaceVariant = Color(0xFF334155)
)

@Composable
fun BatoMeshTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    content: @Composable () -> Unit
) {
    MaterialTheme(
        colorScheme = if (darkTheme) DarkColors else LightColors,
        content = content
    )
}
