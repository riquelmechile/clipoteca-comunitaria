package io.github.riquelmechile.clipoteca

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import io.github.riquelmechile.clipoteca.core.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

@Composable
internal fun EnginesPanel(settings: EngineSettings, enabled: Boolean, onChange: () -> Unit) {
    var script by remember { mutableStateOf(settings.scriptDefault()) }
    var voice by remember { mutableStateOf(settings.voiceDefault()) }
    var nanoStatus by remember { mutableIntStateOf(-1) }
    var nanoMessage by remember { mutableStateOf("") }
    var nanoBusy by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    LaunchedEffect(Unit) {
        nanoStatus = runCatching { NanoEngine.status() }.getOrDefault(0)
    }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("Guion", style = MaterialTheme.typography.titleLarge)
        Choice("Motor por defecto", ScriptEngine.entries.filter {
            it != ScriptEngine.NANO || nanoStatus == 3
        }.map { it.label }, script.label, enabled) { label ->
            script = ScriptEngine.entries.first { it.label == label }
            settings.setScriptDefault(script)
            onChange()
        }
        for (engine in listOf(ScriptEngine.OPENAI, ScriptEngine.CLAUDE, ScriptEngine.GEMINI)) {
            CloudCard(settings, engine.name, engine.label, enabled, onChange)
        }
        Text("Gemini Nano · español experimental")
        Text(when (nanoStatus) {
            0 -> "Este teléfono no trae Gemini Nano"
            1 -> "Disponible para descargar"
            2 -> "Descargando"
            3 -> "Disponible sin clave y sin costo"
            else -> "Comprobando disponibilidad"
        })
        if (nanoStatus == 1 || nanoStatus == 2) {
            OutlinedButton(enabled = enabled && !nanoBusy, onClick = {
                scope.launch {
                    nanoBusy = true
                    try {
                        NanoEngine.download { nanoMessage = it }
                        nanoStatus = NanoEngine.status()
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Exception) {
                        nanoMessage = "No se pudo descargar Gemini Nano"
                    } finally {
                        nanoBusy = false
                    }
                }
            }) { Text("Descargar Nano") }
        }
        if (nanoStatus == 3) {
            OutlinedButton(enabled = enabled && !nanoBusy, onClick = {
                scope.launch {
                    nanoBusy = true
                    try {
                        nanoMessage = if (NanoEngine.generate("Responde en español", "Di hola").isNotBlank())
                            "Nano respondió" else "Respuesta vacía"
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Exception) {
                        nanoMessage = "Nano no respondió. Mantén la app en primer plano."
                    } finally {
                        nanoBusy = false
                    }
                }
            }) { Text("Probar Nano") }
        }
        Text(nanoMessage)
        HorizontalDivider()
        Text("Voz", style = MaterialTheme.typography.titleLarge)
        Choice("Motor por defecto", VoiceEngine.entries.map { it.label }, voice.label, enabled) { label ->
            voice = VoiceEngine.entries.first { it.label == label }
            settings.setVoiceDefault(voice)
            onChange()
        }
        CloudCard(settings, "ELEVEN", "ElevenLabs", enabled, onChange)
        Text("El plan gratuito de ElevenLabs no incluye uso comercial.")
        HorizontalDivider()
        Text("Clips", style = MaterialTheme.typography.titleLarge)
        StockPanel(settings, enabled)
    }
}

@Composable
private fun CloudCard(
    settings: EngineSettings, id: String, label: String, enabled: Boolean, onChange: () -> Unit,
) {
    var secret by remember { mutableStateOf("") }
    var model by remember { mutableStateOf(settings.get(id, "model")) }
    var voice by remember { mutableStateOf(settings.get(id, "voice")) }
    var base by remember { mutableStateOf(settings.base()) }
    var suffix by remember { mutableStateOf(runCatching { settings.key(id).takeLast(4) }.getOrDefault("")) }
    var message by remember { mutableStateOf("") }
    var models by remember { mutableStateOf(emptyList<Pair<String, String>>()) }
    var voices by remember { mutableStateOf(emptyList<Pair<String, String>>()) }
    var busy by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    fun save() {
        if (id == "OPENAI") settings.saveBase(base)
        if (secret.isNotBlank()) settings.saveKey(id, secret.trim())
        secret = ""
        suffix = settings.key(id).takeLast(4)
        settings.set(id, "model", model.trim())
        if (id == "ELEVEN") settings.set(id, "voice", voice.trim())
        onChange()
    }
    fun action(block: suspend () -> Unit) {
        scope.launch {
            busy = true
            try {
                save()
                block()
            } catch (e: CancellationException) {
                throw e
            } catch (e: IllegalArgumentException) {
                message = e.message ?: "Configuración inválida"
            } catch (_: Exception) {
                message = "No se pudo completar la operación"
            } finally {
                busy = false
            }
        }
    }
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(label, style = MaterialTheme.typography.titleMedium)
            Text("El costo lo cobra el proveedor a tu cuenta.")
            if (id == "OPENAI") {
                OutlinedTextField(base, { base = it }, label = { Text("Dirección base HTTPS") },
                    enabled = enabled && !busy, modifier = Modifier.fillMaxWidth())
                Text("Cambiar la dirección borra la clave anterior. Solo usa un proveedor de confianza.")
            }
            OutlinedTextField(secret, { secret = it }, label = {
                Text(if (suffix.isBlank()) "Clave" else "Clave guardada ••••" + suffix)
            }, visualTransformation = PasswordVisualTransformation(), singleLine = true,
                enabled = enabled && !busy, modifier = Modifier.fillMaxWidth())
            OutlinedTextField(model, { model = it }, label = { Text("Modelo") },
                enabled = enabled && !busy, modifier = Modifier.fillMaxWidth())
            if (models.isNotEmpty()) Choice("Modelo disponible", models.map { it.first + " · " + it.second },
                model, enabled && !busy) { selected ->
                model = models.first { it.first + " · " + it.second == selected }.first
                action { message = "Modelo guardado" }
            }
            if (id == "ELEVEN") {
                OutlinedTextField(voice, { voice = it }, label = { Text("ID de voz") },
                    enabled = enabled && !busy, modifier = Modifier.fillMaxWidth())
                if (voices.isNotEmpty()) Choice("Voz disponible", voices.map { it.first + " · " + it.second },
                    voice, enabled && !busy) { selected ->
                    voice = voices.first { it.first + " · " + it.second == selected }.first
                    action { message = "Voz guardada" }
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                OutlinedButton(enabled = enabled && !busy, onClick = {
                    action { message = "Guardado" }
                }) { Text("Guardar") }
                OutlinedButton(enabled = enabled && !busy, onClick = {
                    try {
                        settings.deleteKey(id)
                        secret = ""
                        suffix = ""
                        message = "Clave borrada"
                        onChange()
                    } catch (_: Exception) {
                        message = "No se pudo borrar la clave"
                    }
                }) { Text("Borrar clave") }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                OutlinedButton(enabled = enabled && !busy, onClick = {
                    action {
                        if (id == "ELEVEN") {
                            val motor = ElevenVoice(settings)
                            models = motor.models()
                            voices = motor.voices()
                        } else {
                            models = CloudScript(ScriptEngine.valueOf(id), settings).models().map { it to it }
                        }
                        message = "Lista actualizada"
                    }
                }) { Text("Actualizar lista") }
                OutlinedButton(enabled = enabled && !busy, onClick = {
                    action {
                        val ok = if (id == "ELEVEN") {
                            ElevenVoice(settings).synthesize("Hola.", "es", "", 1.0, 0, 0).samples.isNotEmpty()
                        } else {
                            CloudScript(ScriptEngine.valueOf(id), settings)
                                .generate("Devuelve JSON.", "Devuelve un objeto con ok: true.").isNotBlank()
                        }
                        message = if (ok) "El motor respondió correctamente" else "Respuesta vacía"
                    }
                }) { Text("Probar") }
            }
            Text(if (busy) "Consultando…" else message)
        }
    }
}

@Composable
internal fun GenerateDialog(
    settings: EngineSettings,
    aspect: String,
    replacing: Boolean,
    dismiss: () -> Unit,
    accept: (Script, ScriptEngine) -> Unit,
) {
    var topic by remember { mutableStateOf("") }
    var duration by remember { mutableStateOf("30 s") }
    var format by remember { mutableStateOf(aspect) }
    var engine by remember { mutableStateOf(settings.scriptDefault()) }
    var nanoAvailable by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf("") }
    var job by remember { mutableStateOf<Job?>(null) }
    val scope = rememberCoroutineScope()
    val running = job != null
    LaunchedEffect(Unit) { nanoAvailable = runCatching { NanoEngine.status() == 3 }.getOrDefault(false) }
    fun cancel() {
        job?.cancel()
        dismiss()
    }
    AlertDialog(
        onDismissRequest = { cancel() },
        title = { Text("Crear con IA") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                if (replacing) Text("Al generar correctamente se reemplazará el guion actual.")
                OutlinedTextField(topic, { topic = it.take(1000) }, label = { Text("Tema") }, enabled = !running)
                Choice("Duración", listOf("30 s", "1 min", "2 min", "3 min", "5 min", "10 min", "15 min", "30 min"), duration, !running) {
                    duration = it
                }
                Choice("Formato", VideoFormat.entries.map { it.aspect }, format, !running) { format = it }
                Choice("Motor", ScriptEngine.entries.filter {
                    it != ScriptEngine.MANUAL && (it != ScriptEngine.NANO || nanoAvailable)
                }.map { it.label }, engine.label, !running) { label ->
                    engine = ScriptEngine.entries.first { it.label == label }
                }
                if (engine != ScriptEngine.MANUAL && engine != ScriptEngine.NANO) {
                    Text("El tema se enviará al proveedor seleccionado y puede generar costos.")
                }
                if (running) LinearProgressIndicator(Modifier.fillMaxWidth())
                Text(message)
            }
        },
        confirmButton = {
            TextButton(enabled = !running && topic.isNotBlank() && engine != ScriptEngine.MANUAL &&
                (engine != ScriptEngine.NANO || nanoAvailable), onClick = {
                job = scope.launch {
                    try {
                        val motor = if (engine == ScriptEngine.NANO) NanoEngine else CloudScript(engine, settings)
                        val seconds = if (duration == "30 s") 30 else duration.substringBefore(" ").toInt() * 60
                        val script = GenerativeScript.create(motor, topic, seconds, format) { from, to, total ->
                            message = "Escenas " + from + " a " + to + " de " + total
                        }
                        accept(script, engine)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: IllegalArgumentException) {
                        message = e.message ?: "No se pudo generar el guion"
                    } catch (_: Exception) {
                        message = "No se pudo generar el guion"
                    } finally {
                        job = null
                    }
                }
            }) { Text(if (replacing) "Generar y reemplazar" else "Generar") }
        },
        dismissButton = { TextButton(onClick = { cancel() }) { Text("Cancelar") } }
    )
}

