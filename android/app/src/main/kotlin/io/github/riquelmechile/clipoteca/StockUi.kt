package io.github.riquelmechile.clipoteca

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import io.github.riquelmechile.clipoteca.core.ClipCredit
import io.github.riquelmechile.clipoteca.core.StockClips
import io.github.riquelmechile.clipoteca.core.creditText
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

@Composable
internal fun StockPanel(settings: EngineSettings, enabled: Boolean) {
    var mode by remember { mutableStateOf(settings.clipMode()) }
    Choice("Fuentes", ClipMode.entries.map { it.label }, mode.label, enabled) { label ->
        mode = ClipMode.entries.first { it.label == label }
        settings.setClipMode(mode)
    }
    Text("Biblioteca de Clipoteca · sin clave")
    StockCard(settings, "PEXELS", "Pexels", enabled)
    StockCard(settings, "PIXABAY", "Pixabay", enabled)
}

@Composable
private fun StockCard(settings: EngineSettings, id: String, label: String, enabled: Boolean) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var input by remember { mutableStateOf("") }
    var suffix by remember { mutableStateOf(runCatching { settings.key(id).takeLast(4) }.getOrDefault("")) }
    var status by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    fun save() {
        if (input.isNotBlank()) settings.saveKey(id, input.trim())
        input = ""
        suffix = settings.key(id).takeLast(4)
    }
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(label, style = MaterialTheme.typography.titleMedium)
            Text("Muestra la fuente y acredita al autor con el enlace del clip. Uso sujeto a límites del banco.")
            OutlinedTextField(
                input, { input = it }, label = { Text(if (suffix.isEmpty()) "Clave" else "Guardada ••••$suffix") },
                visualTransformation = PasswordVisualTransformation(), singleLine = true,
                enabled = enabled && !busy, modifier = Modifier.fillMaxWidth()
            )
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                OutlinedButton(enabled = enabled && !busy, onClick = {
                    try {
                        save()
                        status = "Guardada"
                    } catch (_: Exception) {
                        status = "No se pudo guardar la clave"
                    }
                }) { Text("Guardar") }
                OutlinedButton(enabled = enabled && !busy, onClick = {
                    try {
                        settings.deleteKey(id)
                        input = ""
                        suffix = ""
                        status = "Clave borrada"
                    } catch (_: Exception) {
                        status = "No se pudo borrar la clave"
                    }
                }) { Text("Borrar clave") }
            }
            OutlinedButton(enabled = enabled && !busy, onClick = {
                scope.launch {
                    busy = true
                    try {
                        save()
                        val key = settings.key(id)
                        val source = if (id == "PEXELS") PexelsSource(context, key) else PixabaySource(context, key)
                        status = if (source.test()) "El banco respondió correctamente"
                        else "El banco respondió sin resultados"
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: StockError) {
                        status = e.message ?: "No se pudo probar"
                    } catch (_: Exception) {
                        status = "No se pudo probar el banco"
                    } finally {
                        busy = false
                    }
                }
            }) { Text("Probar") }
            Text(if (busy) "Consultando…" else status)
        }
    }
}

@Composable
internal fun CreditsPanel(credits: List<ClipCredit>) {
    val context = LocalContext.current
    if (credits.isEmpty()) return
    Text("Créditos", style = MaterialTheme.typography.titleLarge)
    fun open(url: String) {
        if (StockClips.safeUrl(url)) {
            runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) }
        }
    }
    if (credits.any { it.source == "Pexels" }) {
        TextButton(onClick = { open("https://www.pexels.com/") }) { Text("Videos de Pexels") }
    }
    for (credit in credits.distinctBy { it.key }) {
        Text(creditText(listOf(credit)).substringAfterLast("\n"))
        if (credit.page.isNotBlank()) {
            TextButton(onClick = { open(credit.page) }) { Text("Abrir página del clip") }
        }
    }
    OutlinedButton(onClick = {
        val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        clipboard.setPrimaryClip(ClipData.newPlainText("Créditos del video", creditText(credits)))
    }) { Text("Copiar créditos") }
}

