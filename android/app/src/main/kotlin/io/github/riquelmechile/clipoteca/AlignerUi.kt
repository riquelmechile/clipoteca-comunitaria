package io.github.riquelmechile.clipoteca

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

@Composable
internal fun ExactCaptionsPanel(settings: EngineSettings, enabled: Boolean, onChange: () -> Unit) {
    val context = LocalContext.current
    val model = remember(context) { AlignerModel(context) }
    // The app currently validates only Spanish scripts and local voice.
    val lang = "es"
    var exact by remember { mutableStateOf(exactCaptions(settings)) }
    var ready by remember { mutableStateOf(model.ready(lang)) }
    var job by remember { mutableStateOf<Job?>(null) }
    var fraction by remember { mutableFloatStateOf(0f) }
    var message by remember { mutableStateOf("") }
    var removing by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("Subtítulos exactos")
        Switch(exact, {
            settings.set("voice", "exactCaptions", it.toString())
            exact = it
            onChange()
        }, enabled = enabled && job == null)
    }
    if (!exact && job == null && !ready) return
    Text("Modelo de español · Descarga de 96 MB (una vez); ocupa 55 MB en el teléfono")
    when {
        removing -> Text("Eliminando")
        job != null -> {
            Text("Descargando " + (fraction * 100).toInt() + "%")
            OutlinedButton(onClick = { job?.cancel() }) { Text("Cancelar") }
        }
        ready -> {
            Text("Listo")
            OutlinedButton(enabled = enabled, onClick = {
                removing = true
                message = ""
                job = scope.launch {
                    try {
                        model.remove(lang)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        message = e.message ?: "No se pudo eliminar"
                    } finally {
                        ready = model.ready(lang)
                        removing = false
                        job = null
                    }
                }
            }) { Text("Eliminar") }
        }
        exact -> {
            Text("Sin descargar")
            OutlinedButton(enabled = enabled, onClick = {
                message = ""
                fraction = 0f
                job = scope.launch {
                    try {
                        model.install(lang) { fraction = it }
                    } catch (e: CancellationException) {
                        message = "Descarga cancelada"
                        throw e
                    } catch (e: Exception) {
                        message = e.message ?: "No se pudo descargar el modelo"
                    } finally {
                        ready = model.ready(lang)
                        job = null
                    }
                }
            }) { Text("Descargar") }
        }
    }
    if (message.isNotBlank()) Text(message)
}
