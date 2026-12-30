package io.github.riquelmechile.clipoteca

import android.graphics.Typeface
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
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

private val colors = darkColorScheme(
    primary = Ambar, onPrimary = Noche, primaryContainer = Tinta, onPrimaryContainer = Papel,
    secondary = Menta, onSecondary = Noche, secondaryContainer = Tinta, onSecondaryContainer = Menta,
    tertiary = Color(0xFF5A9EF2), onTertiary = Noche,
    background = Noche, onBackground = Papel, surface = Noche, onSurface = Papel,
    surfaceVariant = Tinta, onSurfaceVariant = Bruma,
    surfaceContainerLowest = Tinta, surfaceContainerLow = Tinta, surfaceContainer = Tinta,
    surfaceContainerHigh = Tinta, surfaceContainerHighest = Tinta,
    outline = Marco, outlineVariant = Marco, error = Coral, onError = Noche,
)
private val condensed = FontFamily(Typeface.create("sans-serif-condensed", Typeface.BOLD))
private val type = Typography(
    headlineLarge = TextStyle(
        fontFamily = condensed, fontWeight = FontWeight.Bold, fontSize = 34.sp, lineHeight = 40.sp,
        fontFeatureSettings = "tnum",
    ),
    titleLarge = TextStyle(
        fontFamily = condensed, fontWeight = FontWeight.Bold, fontSize = 20.sp, lineHeight = 26.sp,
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
            medium = RoundedCornerShape(10.dp), large = RoundedCornerShape(28.dp),
            extraLarge = RoundedCornerShape(28.dp),
        ),
        content = content,
    )
}
