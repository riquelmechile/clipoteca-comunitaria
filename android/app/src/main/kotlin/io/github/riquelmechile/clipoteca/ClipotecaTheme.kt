package io.github.riquelmechile.clipoteca

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

internal val Noche = Color(0xFF0B1731)
internal val Tinta = Color(0xFF101F3D)
internal val Marco = Color(0xFF28466A)
internal val Papel = Color(0xFFF1F7FF)
internal val Bruma = Color(0xFFC5D8EF)
internal val Menta = Color(0xFF67F5CF)
internal val Ambar = Color(0xFFFFB571)
internal val Coral = Color(0xFFFFB4A9)

internal val TintaAlta = Color(0xFF16294D)
internal val Pelicula = Color(0xFF060E20)

private val colors = darkColorScheme(
    primary = Ambar, onPrimary = Noche, primaryContainer = Tinta, onPrimaryContainer = Papel,
    secondary = Menta, onSecondary = Noche, secondaryContainer = Tinta, onSecondaryContainer = Menta,
    tertiary = Color(0xFF5A9EF2), onTertiary = Noche,
    background = Noche, onBackground = Papel, surface = Noche, onSurface = Papel,
    surfaceVariant = Tinta, onSurfaceVariant = Bruma,
    surfaceContainerLowest = Tinta, surfaceContainerLow = Tinta, surfaceContainer = Tinta,
    surfaceContainerHigh = TintaAlta, surfaceContainerHighest = TintaAlta,
    outline = Marco, outlineVariant = Marco, error = Coral, onError = Noche,
)
// Big Shoulders Display ExtraBold (OFL, see android/third_party/big-shoulders): titles and figures.
internal val Cartel = FontFamily(
    Font(R.font.big_shoulders_display_extrabold, FontWeight.Bold),
    Font(R.font.big_shoulders_display_extrabold, FontWeight.ExtraBold),
)
internal val Cifra = TextStyle(fontFamily = Cartel, fontWeight = FontWeight.Bold, fontSize = 18.sp, lineHeight = 22.sp, fontFeatureSettings = "tnum")
private val type = Typography(
    displaySmall = TextStyle(fontFamily = Cartel, fontWeight = FontWeight.Bold, fontSize = 44.sp, lineHeight = 46.sp, fontFeatureSettings = "tnum"),
    headlineLarge = TextStyle(
        fontFamily = Cartel, fontWeight = FontWeight.Bold, fontSize = 40.sp, lineHeight = 42.sp,
        fontFeatureSettings = "tnum",
    ),
    titleLarge = TextStyle(
        fontFamily = Cartel, fontWeight = FontWeight.Bold, fontSize = 24.sp, lineHeight = 28.sp,
    ),
    titleMedium = TextStyle(fontWeight = FontWeight.Medium, fontSize = 16.sp, lineHeight = 22.sp),
    bodyLarge = TextStyle(fontSize = 16.sp, lineHeight = 24.sp),
    bodyMedium = TextStyle(fontSize = 14.sp, lineHeight = 20.sp),
    bodySmall = TextStyle(fontSize = 13.sp, lineHeight = 18.sp, fontFeatureSettings = "tnum"),
)

@Composable
internal fun ClipotecaTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = colors, typography = type,
        shapes = Shapes(
            extraSmall = RoundedCornerShape(6.dp), small = RoundedCornerShape(10.dp),
            medium = RoundedCornerShape(20.dp), large = RoundedCornerShape(28.dp),
            extraLarge = RoundedCornerShape(28.dp),
        ),
        content = content,
    )
}
