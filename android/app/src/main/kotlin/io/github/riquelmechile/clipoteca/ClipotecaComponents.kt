package io.github.riquelmechile.clipoteca

import android.content.*
import android.net.Uri
import android.os.*
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.*
import androidx.compose.animation.core.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.*
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.riquelmechile.clipoteca.core.*
import kotlinx.serialization.json.*
import java.util.Locale

import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics

@Composable
internal fun ScreenTitle(title: String) {
    Text(title, style = MaterialTheme.typography.headlineLarge)
}

@Composable
internal fun ClipIcon(name: String, description: String? = null, color: Color = LocalContentColor.current) {
    Canvas(Modifier.size(24.dp).then(
        if (description == null) Modifier else Modifier.semantics { contentDescription = description }
    )) {
        val u = size.width / 24f
        fun line(x: Float, y: Float, x2: Float, y2: Float) {
            drawLine(color, Offset(x * u, y * u), Offset(x2 * u, y2 * u), 2 * u, StrokeCap.Round)
        }
        when (name) {
            "Guion" -> (6..18 step 6).forEach { line(3f, it.toFloat(), 21f, it.toFloat()) }
            "Video" -> {
                drawRoundRect(color, Offset(2*u, 4*u), Size(20*u, 16*u), CornerRadius(3*u), style = Stroke(2*u))
                drawPath(Path().apply {
                    moveTo(10*u, 8*u); lineTo(16*u, 12*u); lineTo(10*u, 16*u); close()
                }, color)
            }
            "Generar" -> {
                line(12f, 2f, 12f, 22f); line(2f, 12f, 22f, 12f)
                line(5f, 5f, 19f, 19f); line(5f, 19f, 19f, 5f)
            }
            "Motores" -> for ((y, x) in listOf(5f to 8f, 12f to 16f, 19f to 10f)) {
                line(3f, y, 21f, y)
                drawCircle(color, 3*u, Offset(x*u, y*u))
            }
            "Acerca" -> {
                drawCircle(color, 10*u, Offset(12*u, 12*u), style = Stroke(2*u))
                drawCircle(color, u, Offset(12*u, 7*u))
                line(12f, 11f, 12f, 17f)
            }
            "Más" -> (5..19 step 7).forEach { drawCircle(color, 1.6f*u, Offset(it*u, 12*u)) }
            "Agregar" -> { line(12f, 4f, 12f, 20f); line(4f, 12f, 20f, 12f) }
            "Atrás" -> { line(19f, 12f, 5f, 12f); line(11f, 6f, 5f, 12f); line(5f, 12f, 11f, 18f) }
            "Flecha" -> { line(5f, 12f, 19f, 12f); line(13f, 6f, 19f, 12f); line(19f, 12f, 13f, 18f) }
            else -> drawPath(Path().apply {
                moveTo(7*u, 4*u); lineTo(20*u, 12*u); lineTo(7*u, 20*u); close()
            }, color)
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ClipSheet(title: String, dismiss: () -> Unit, content: @Composable ColumnScope.() -> Unit) {
    ModalBottomSheet(
        onDismissRequest = dismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = TintaAlta, shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
    ) {
        Column(
            Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp)
                .padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(title, style = MaterialTheme.typography.titleLarge)
            content()
            TextButton(onClick = dismiss) { Text("Cerrar") }
        }
    }
}

@Composable
internal fun SettingsRow(name: String, status: String, ready: Boolean, selected: Boolean = false, open: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 56.dp).clickable(onClick = open).padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Column(Modifier.weight(1f)) {
            Text(name, style = MaterialTheme.typography.titleMedium)
            Text(status, color = if (ready) Menta else Bruma, style = MaterialTheme.typography.bodyMedium)
        }
        if (selected) Text("En uso", color = Menta, style = MaterialTheme.typography.bodySmall)
        ClipIcon("Flecha")
    }
    HorizontalDivider(color = Marco)
}

internal fun clockTime(seconds: Double): String {
    val s = seconds.toInt().coerceAtLeast(0)
    return String.format(Locale.ROOT, "%d:%02d", s / 60, s % 60)
}

internal fun uiDecimal(value: Double) = String.format(Locale.ROOT, "%.3f", value)

internal fun mediaReadable(context: Context, uri: Uri?): Boolean = uri != null && runCatching {
    context.contentResolver.openAssetFileDescriptor(uri, "r")?.use { true } ?: false
}.getOrDefault(false)

@Composable
internal fun Choice(label:String,values:List<String>,value:String,enabled:Boolean,onSelect:(String)->Unit){
    var open by remember{mutableStateOf(false)}
    Box{
        SecondaryAction(label + ": " + value, enabled, onClick = { open = true })
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            values.forEach { v ->
                DropdownMenuItem(text = { Text(v) }, onClick = { open = false; onSelect(v) })
            }
        }
    }
}

@Composable
internal fun ClipMark(modifier: Modifier = Modifier, primero: Color = Menta, medio: Color = Ambar, armando: Boolean = false) {
    val context = LocalContext.current
    val animationsEnabled = remember(context, armando) {
        android.provider.Settings.Global.getFloat(context.contentResolver, android.provider.Settings.Global.ANIMATOR_DURATION_SCALE, 1f) != 0f
    }
    val animate = armando && animationsEnabled
    val shift = if (animate) {
        val transition = rememberInfiniteTransition(label = "clip")
        val x by transition.animateFloat(14f, 0f, infiniteRepeatable(
            animation = keyframes {
                durationMillis = 1500
                14f at 0 using LinearOutSlowInEasing
                0f at 1200
                0f at 1500
            }
        ), label = "entrada")
        x
    } else 0f
    Canvas(modifier) {
        val u = minOf(size.width, size.height) / 108f
        val ox = (size.width - 108*u)/2
        val oy = (size.height - 108*u)/2
        fun piece(color: Color, dx: Float, vararg points: Pair<Float, Float>) {
            val path = Path().apply {
                points.forEachIndexed { i, (x,y) ->
                    if (i == 0) moveTo(ox+(x+dx)*u, oy+y*u) else lineTo(ox+(x+dx)*u, oy+y*u)
                }
                close()
            }
            drawPath(path, color)
            drawPath(path, color, style = Stroke(width = 3.2f*u, join = StrokeJoin.Round))
        }
        piece(primero, 0f, 30f to 27f, 57.26f to 43f, 30f to 43f)
        piece(medio, shift, 35f to 46f, 67.37f to 46f, 81f to 54f, 67.37f to 62f, 35f to 62f)
        piece(primero, 0f, 30f to 65f, 57.26f to 65f, 30f to 81f)
    }
}

@Composable
internal fun PrimaryAction(text: String, enabled: Boolean = true, onClick: () -> Unit, modifier: Modifier = Modifier, mark: Boolean = true) {
    Button(onClick = onClick, enabled = enabled, modifier = modifier.heightIn(min = 56.dp),
        shape = RoundedCornerShape(50), colors = ButtonDefaults.buttonColors(containerColor = Ambar, contentColor = Noche)) {
        if (mark) { ClipMark(Modifier.size(24.dp), LocalContentColor.current, LocalContentColor.current); Spacer(Modifier.width(8.dp)) }
        Text(text, fontWeight = FontWeight.Bold, fontSize = 17.sp)
    }
}

@Composable
internal fun SecondaryAction(text: String, enabled: Boolean = true, onClick: () -> Unit, modifier: Modifier = Modifier) {
    OutlinedButton(onClick = onClick, enabled = enabled, modifier = modifier.heightIn(min = 48.dp),
        shape = RoundedCornerShape(50), border = BorderStroke(1.dp, Marco),
        colors = ButtonDefaults.outlinedButtonColors(contentColor = Papel)) { Text(text) }
}

@Composable
internal fun ChoiceChip(text: String, selected: Boolean, enabled: Boolean, onClick: () -> Unit) {
    FilterChip(selected = selected, onClick = onClick, enabled = enabled,
        modifier = Modifier.minimumInteractiveComponentSize().height(40.dp), shape = RoundedCornerShape(50),
        colors = FilterChipDefaults.filterChipColors(selectedContainerColor = Menta, selectedLabelColor = Noche),
        label = { Text(text, fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal) })
}

@Composable
internal fun FilmHoles(modifier: Modifier = Modifier, vertical: Boolean = true) {
    Canvas(modifier) {
        val w = if (vertical) 5.dp.toPx() else 6.dp.toPx()
        val h = if (vertical) 7.dp.toPx() else 4.dp.toPx()
        val length = if (vertical) size.height else size.width
        val count = if (vertical) 3 else (length / 18.dp.toPx()).toInt().coerceAtLeast(1)
        repeat(count) { i ->
            val center = length * (i + 0.5f) / count
            drawRoundRect(Marco, Offset(if (vertical) (size.width-w)/2 else center-w/2,
                if (vertical) center-h/2 else (size.height-h)/2), Size(w,h), CornerRadius(1.6.dp.toPx()))
        }
    }
}

@Composable
internal fun SecondaryAction(onClick: () -> Unit, enabled: Boolean = true, modifier: Modifier = Modifier,
    content: @Composable RowScope.() -> Unit) {
    OutlinedButton(onClick = onClick, enabled = enabled, modifier = modifier.heightIn(min = 48.dp),
        shape = RoundedCornerShape(50), border = BorderStroke(1.dp, Marco),
        colors = ButtonDefaults.outlinedButtonColors(contentColor = Papel), content = content)
}

@Composable
internal fun PrimaryAction(onClick: () -> Unit, enabled: Boolean = true, modifier: Modifier = Modifier,
    content: @Composable RowScope.() -> Unit) {
    Button(onClick = onClick, enabled = enabled, modifier = modifier.heightIn(min = 56.dp),
        shape = RoundedCornerShape(50), colors = ButtonDefaults.buttonColors(containerColor = Ambar, contentColor = Noche)) {
        ProvideTextStyle(MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold, fontSize = 17.sp)) { content() }
    }
}
