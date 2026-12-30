package io.github.riquelmechile.clipoteca

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.os.SystemClock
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
import com.google.mlkit.genai.common.FeatureStatus
import java.util.Locale

@Composable
internal fun EnginesPanel(
    settings: EngineSettings, enabled: Boolean, resumeCount: Int, onChange: () -> Unit,
) {
    var script by remember { mutableStateOf(settings.scriptDefault()) }
    var voice by remember { mutableStateOf(settings.voiceDefault()) }
    var nanoStatus by remember { mutableStateOf<NanoStatus?>(null) }
    var nanoMessage by remember { mutableStateOf("") }
    var nanoError by remember { mutableStateOf<NanoFailure?>(null) }
    var nanoBusy by remember { mutableStateOf(false) }
    var downloading by remember { mutableStateOf(false) }
    var checking by remember { mutableStateOf(true) }
    var refresh by remember { mutableIntStateOf(0) }
    var expanded by remember { mutableStateOf(false) }
    val context = LocalContext.current
    var aiCore by remember { mutableStateOf(readAiCore(context)) }
    val scope = rememberCoroutineScope()

    LaunchedEffect(resumeCount, refresh, nanoBusy) {
        if (!nanoBusy) {
            checking = true
            try {
                aiCore = readAiCore(context)
                nanoStatus = NanoEngine.status()
            } finally {
                checking = false
            }
        }
    }
    fun download() {
        if (nanoBusy || checking) return
        nanoBusy = true
        downloading = true
        nanoError = null
        nanoMessage = "Iniciando descarga"
        scope.launch {
            try {
                NanoEngine.download { nanoMessage = it }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                nanoError = NanoFailure.from(e)
                nanoMessage = "No se pudo descargar Gemini Nano: " + nanoError?.userMessage()
            } catch (e: LinkageError) {
                nanoError = NanoFailure.from(e)
                nanoMessage = "No se pudo descargar Gemini Nano: " + nanoError?.userMessage()
            } finally {
                downloading = false
                nanoBusy = false
            }
        }
    }

    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Text("Guion", style = MaterialTheme.typography.titleLarge)
        Choice("Motor por defecto", ScriptEngine.entries.filter {
            it != ScriptEngine.NANO || nanoStatus?.selectable == true
        }.map { it.label }, script.label, enabled) { label ->
            script = ScriptEngine.entries.first { it.label == label }
            settings.setScriptDefault(script)
            onChange()
        }
        val state = nanoStatus?.state
        if (script == ScriptEngine.NANO && state == FeatureStatus.DOWNLOADABLE && !downloading) {
            Text("Este teléfono lo trae. Falta bajar el modelo una vez.")
            OutlinedButton(enabled = enabled && !nanoBusy && !checking, onClick = { download() }) {
                Text("Descargar")
            }
        }
        for (engine in listOf(ScriptEngine.OPENAI, ScriptEngine.CLAUDE, ScriptEngine.GEMINI)) {
            CloudCard(settings, engine.name, engine.label, enabled, onChange)
        }
        Text("Gemini Nano · español experimental")
        Text(when {
            downloading -> "Descargando"
            checking -> "Comprobando disponibilidad"
            state == FeatureStatus.AVAILABLE -> "Listo en este teléfono"
            state == FeatureStatus.DOWNLOADABLE -> "Este teléfono lo trae. Falta bajar el modelo una vez."
            state == FeatureStatus.DOWNLOADING -> "Descargando"
            nanoStatus?.error != null -> "No se pudo consultar Gemini Nano"
            aiCore.missing -> "Este teléfono no trae Gemini Nano"
            state == FeatureStatus.UNAVAILABLE -> "Android no le ofrece Gemini Nano a esta app en este momento"
            else -> "No se pudo consultar Gemini Nano"
        })
        nanoStatus?.model?.let { Text("Modelo: $it") }
        if (downloading || state == FeatureStatus.DOWNLOADING || checking) {
            LinearProgressIndicator(Modifier.fillMaxWidth())
        }
        if (state == FeatureStatus.DOWNLOADABLE && script != ScriptEngine.NANO) {
            OutlinedButton(enabled = enabled && !nanoBusy && !checking, onClick = { download() }) {
                Text("Descargar")
            }
        }
        if (state == FeatureStatus.AVAILABLE) {
            OutlinedButton(enabled = enabled && !nanoBusy && !checking, onClick = {
                nanoBusy = true
                nanoError = null
                scope.launch {
                    val start = SystemClock.elapsedRealtime()
                    try {
                        val response = NanoEngine.generate("Responde en español", "Di hola")
                        val seconds = (SystemClock.elapsedRealtime() - start) / 1000.0
                        val elapsed = String.format(Locale.ROOT, "%.2f s", seconds)
                        nanoMessage = (response.ifBlank { "Respuesta vacía" }) + "\nTiempo: " + elapsed
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        nanoError = NanoFailure.from(e)
                        nanoMessage = e.message ?: "Nano no respondió"
                    } finally {
                        nanoBusy = false
                    }
                }
            }) { Text("Probar") }
        }
        Text(nanoMessage)
        OutlinedButton(enabled = !nanoBusy && !checking, onClick = { refresh++ }) {
            Text("Volver a comprobar")
        }
        TextButton(onClick = { expanded = !expanded }) {
            Text(if (expanded) "Ocultar detalles" else "Detalles")
        }
        if (expanded) {
            val diagnosis = nanoDiagnosis(nanoStatus, nanoError, aiCore)
            Text(diagnosis, style = MaterialTheme.typography.bodySmall)
            OutlinedButton(onClick = {
                val clipboard = context.getSystemService(ClipboardManager::class.java)
                clipboard?.setPrimaryClip(ClipData.newPlainText("Diagnóstico Gemini Nano", diagnosis))
            }) { Text("Copiar diagnóstico") }
        }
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


private data class AiCoreInfo(val version: String, val missing: Boolean = false)

@Suppress("DEPRECATION")
private fun readAiCore(context: Context): AiCoreInfo = try {
    val info = context.packageManager.getPackageInfo("com.google.android.aicore", 0)
    val code = if (Build.VERSION.SDK_INT >= 28) info.longVersionCode else info.versionCode.toLong()
    AiCoreInfo("${info.versionName ?: "sin nombre"} ($code)")
} catch (_: PackageManager.NameNotFoundException) {
    AiCoreInfo("no instalado", missing = true)
} catch (e: Exception) {
    AiCoreInfo("no se pudo consultar: ${e.javaClass.simpleName}: ${e.message.orEmpty()}")
}

private fun nanoDiagnosis(status: NanoStatus?, operationError: NanoFailure?, aiCore: AiCoreInfo): String =
    buildString {
        appendLine("Estado: ${status?.name ?: "sin consultar"}")
        appendLine("Modelo Nano: ${status?.model ?: "N/D"}")
        fun appendError(label: String, error: NanoFailure?) {
            appendLine("$label: ${error?.type ?: "ninguno"}")
            appendLine("Código: ${error?.code ?: "N/D"}")
            appendLine("Mensaje: ${error?.message ?: "N/D"}")
        }
        appendError("Error de consulta", status?.error)
        appendError("Error de operación", operationError)
        appendLine("AICore: ${aiCore.version}")
        appendLine("Teléfono: ${Build.MANUFACTURER} ${Build.MODEL}")
        appendLine("Android: ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})")
        append("Clipoteca: ${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})")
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
    var nanoStatus by remember { mutableStateOf<NanoStatus?>(null) }
    var message by remember { mutableStateOf("") }
    var job by remember { mutableStateOf<Job?>(null) }
    val scope = rememberCoroutineScope()
    val running = job != null
    LaunchedEffect(Unit) { nanoStatus = NanoEngine.status() }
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
                    it != ScriptEngine.MANUAL && (it != ScriptEngine.NANO || nanoStatus?.selectable == true)
                }.map { it.label }, engine.label, !running) { label ->
                    engine = ScriptEngine.entries.first { it.label == label }
                }
                if (engine == ScriptEngine.NANO && nanoStatus?.state == FeatureStatus.DOWNLOADABLE) {
                    Text("Este teléfono lo trae. Falta bajar el modelo una vez.")
                    OutlinedButton(enabled = !running, onClick = {
                        job = scope.launch {
                            try {
                                NanoEngine.download { message = it }
                            } catch (e: CancellationException) {
                                throw e
                            } catch (e: Exception) {
                                message = NanoFailure.from(e).userMessage()
                            } catch (e: LinkageError) {
                                message = NanoFailure.from(e).userMessage()
                            } finally {
                                try {
                                    nanoStatus = NanoEngine.status()
                                } finally {
                                    job = null
                                }
                            }
                        }
                    }) { Text("Descargar") }
                }
                if (engine == ScriptEngine.NANO && nanoStatus?.selectable != true) {
                    Text("Consulta la disponibilidad y los detalles de Gemini Nano en Motores.")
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
                (engine != ScriptEngine.NANO || nanoStatus?.state == FeatureStatus.AVAILABLE), onClick = {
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

