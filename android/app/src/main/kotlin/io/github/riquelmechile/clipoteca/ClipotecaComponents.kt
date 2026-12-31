package io.github.riquelmechile.clipoteca

import android.content.*
import android.net.Uri
import android.os.*
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.*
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
        containerColor = Tinta, shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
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
        OutlinedButton(enabled=enabled,onClick={open=true}){Text(label+": "+value)}
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            values.forEach { v ->
                DropdownMenuItem(text = { Text(v) }, onClick = { open = false; onSelect(v) })
            }
        }
    }
}
