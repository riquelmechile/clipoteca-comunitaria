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
internal fun VisualReviewPanel(settings: EngineSettings, enabled: Boolean, onChange: () -> Unit) {
    val context = LocalContext.current
    val model = remember(context) { VisualModel(context) }
    var ready by remember { mutableStateOf(model.ready()) }
    var active by remember { mutableStateOf(ready && visualRequested(settings)) }
    var job by remember { mutableStateOf<Job?>(null) }
    var removing by remember { mutableStateOf(false) }
    var fraction by remember { mutableFloatStateOf(0f) }
    var message by remember { mutableStateOf("") }
    val scope = rememberCoroutineScope()
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("Revisión visual")
        Switch(active, { value ->
            settings.set("stock", "visualReview", value.toString())
            active = value
            onChange()
        }, enabled = enabled && ready && job == null)
    }
    Text("Compara cuadros con la escena en el teléfono. Descarga de 156 MB (una vez).")
    when {
        removing -> Text("Eliminando")
        job != null -> {
            Text("Descargando " + (fraction * 100).toInt() + "%")
            OutlinedButton(onClick = { job?.cancel() }) { Text("Cancelar") }
        }
        ready -> {
            Text("Lista")
            OutlinedButton(enabled = enabled, onClick = {
                removing = true
                message = ""
                settings.set("stock", "visualReview", "false")
                active = false
                onChange()
                job = scope.launch {
                    try {
                        model.remove()
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Throwable) {
                        message = e.message ?: "No se pudo eliminar"
                    } finally {
                        ready = model.ready()
                        removing = false
                        job = null
                    }
                }
            }) { Text("Eliminar") }
        }
        else -> {
            Text("Sin descargar")
            OutlinedButton(enabled = enabled, onClick = {
                message = ""
                fraction = 0f
                job = scope.launch {
                    try {
                        model.install { fraction = it }
                    } catch (e: CancellationException) {
                        message = "Descarga cancelada"
                        throw e
                    } catch (e: Throwable) {
                        message = e.message ?: "No se pudo descargar el modelo"
                    } finally {
                        ready = model.ready()
                        job = null
                    }
                }
            }) { Text("Descargar") }
        }
    }
    if (message.isNotBlank()) Text(message)
}
