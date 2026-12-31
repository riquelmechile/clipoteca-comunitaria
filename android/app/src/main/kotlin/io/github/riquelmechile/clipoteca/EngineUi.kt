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
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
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


    var sheet by rememberSaveable { mutableStateOf<String?>(null) }
    var revision by remember { mutableIntStateOf(0) }
    val state = nanoStatus?.state
    val nanoReady = state == FeatureStatus.AVAILABLE
    fun keyStatus(id: String): String {
        revision
        return runCatching {
            if (settings.key(id).isBlank()) "Falta tu clave" else "Clave guardada"
        }.getOrDefault("No se pudo consultar")
    }
    fun selectScript(next: ScriptEngine) {
        settings.setScriptDefault(next)
        script = next
        onChange()
    }
    fun selectVoice(next: VoiceEngine) {
        settings.setVoiceDefault(next)
        voice = next
        onChange()
    }
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        ScreenTitle("Ajustes")
        Text("Cada motor usa tu propia cuenta. Las claves quedan cifradas en este teléfono.", color = Bruma)
        Text("Guion con IA", style = MaterialTheme.typography.titleLarge)
        SettingsRow("Gemini Nano", when {
            checking -> "Comprobando disponibilidad"
            downloading -> "Descargando"
            nanoReady -> "Listo en este teléfono, sin clave"
            state == FeatureStatus.DOWNLOADABLE -> "Falta descargar el modelo"
            state == FeatureStatus.DOWNLOADING -> "Descargando"
            nanoStatus?.error != null -> "No responde. Abre para ver el detalle"
            aiCore.missing -> "Este teléfono no trae Gemini Nano"
            else -> "Android no se lo ofrece a esta app por ahora"
        }, nanoReady, script == ScriptEngine.NANO) { sheet = "NANO" }
        for (motor in listOf(ScriptEngine.OPENAI, ScriptEngine.CLAUDE, ScriptEngine.GEMINI)) {
            val status = keyStatus(motor.name)
            SettingsRow(motor.label, status, status == "Clave guardada", script == motor) {
                sheet = motor.name
            }
        }
        SettingsRow("Sin IA", "Guion manual, sin clave", true, script == ScriptEngine.MANUAL) { sheet = "MANUAL" }
        Text("Voz", style = MaterialTheme.typography.titleLarge)
        val localReady = VoiceModel(context).ready()
        SettingsRow("Supertonic", if (localReady) "Listo en este teléfono, sin clave"
            else "Falta descargar el modelo", localReady, voice == VoiceEngine.LOCAL) { sheet = "LOCAL" }
        val elevenStatus = keyStatus("ELEVEN")
        SettingsRow("ElevenLabs", elevenStatus, elevenStatus == "Clave guardada", voice == VoiceEngine.ELEVEN) {
            sheet = "ELEVEN"
        }
        ExactCaptionsPanel(settings, enabled, onChange)
        Text("Clips", style = MaterialTheme.typography.titleLarge)
        StockPanel(settings, enabled)
        VisualReviewPanel(settings, enabled, onChange)
        GeneratorModels(settings)
    }
    sheet?.let { id ->
        val label = when (id) {
            "NANO" -> "Gemini Nano"
            "LOCAL" -> "Supertonic"
            "ELEVEN" -> "ElevenLabs"
            else -> ScriptEngine.valueOf(id).label
        }
        ClipSheet(label, { sheet = null }) {
            when (id) {
                "NANO" -> {
        if (script == ScriptEngine.NANO && state == FeatureStatus.DOWNLOADABLE && !downloading) {
            Text("Este teléfono lo trae. Falta bajar el modelo una vez.")
            SecondaryAction(enabled = enabled && !nanoBusy && !checking, onClick = { download() }) {
                Text("Descargar")
            }
        }
        Text("Español experimental")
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
            SecondaryAction(enabled = enabled && !nanoBusy && !checking, onClick = { download() }) {
                Text("Descargar")
            }
        }
        if (state == FeatureStatus.AVAILABLE) {
            SecondaryAction(enabled = enabled && !nanoBusy && !checking, onClick = {
                nanoBusy = true
                nanoError = null
                scope.launch {
                    val start = SystemClock.elapsedRealtime()
                    try {
                        val response = NanoEngine.generate("Responde en español", "Di hola", GenerationOptions(64, 0.2f)).text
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
        SecondaryAction(enabled = !nanoBusy && !checking, onClick = { refresh++ }) {
            Text("Volver a comprobar")
        }
        TextButton(onClick = { expanded = !expanded }) {
            Text(if (expanded) "Ocultar detalles" else "Detalles")
        }
        if (expanded) {
            val diagnosis = nanoDiagnosis(nanoStatus, nanoError, aiCore)
            Text(diagnosis, style = MaterialTheme.typography.bodySmall)
            SecondaryAction(onClick = {
                val clipboard = context.getSystemService(ClipboardManager::class.java)
                clipboard?.setPrimaryClip(ClipData.newPlainText("Diagnóstico Gemini Nano", diagnosis))
            }) { Text("Copiar diagnóstico") }
        }

                    SecondaryAction(enabled = enabled && nanoStatus?.selectable == true, onClick = {
                        selectScript(ScriptEngine.NANO)
                    }) { Text("Usar este motor") }
                }
                "LOCAL", "MANUAL" -> {
                    Text(if (id == "LOCAL") "Voz local, sin clave. Se descarga con consentimiento al crear video."
                        else "Escribe o pega tu guion sin usar un motor de IA.")
                    SecondaryAction(enabled = enabled, onClick = {
                        if (id == "LOCAL") selectVoice(VoiceEngine.LOCAL) else selectScript(ScriptEngine.MANUAL)
                    }) { Text("Usar este motor") }
                }
                else -> {
                    CloudCard(settings, id, label, enabled) { revision++; onChange() }
                    if (id == "ELEVEN") Text("El plan gratuito de ElevenLabs no incluye uso comercial.")
                    val hasKey = keyStatus(id) == "Clave guardada"
                    if (!hasKey) Text("Guarda tu clave para poder usarlo.", color = Bruma)
                    SecondaryAction(enabled = enabled && hasKey, onClick = {
                        if (id == "ELEVEN") selectVoice(VoiceEngine.ELEVEN)
                        else selectScript(ScriptEngine.valueOf(id))
                    }) { Text("Usar este motor") }
                }
            }
        }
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
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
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
            if (models.isNotEmpty()) Choice("Modelo disponible", models.map { it.first + ", " + it.second },
                model, enabled && !busy) { selected ->
                model = models.first { it.first + ", " + it.second == selected }.first
                action { message = "Modelo guardado" }
            }
            if (id == "ELEVEN") {
                OutlinedTextField(voice, { voice = it }, label = { Text("ID de voz") },
                    enabled = enabled && !busy, modifier = Modifier.fillMaxWidth())
                if (voices.isNotEmpty()) Choice("Voz disponible", voices.map { it.first + ", " + it.second },
                    voice, enabled && !busy) { selected ->
                    voice = voices.first { it.first + ", " + it.second == selected }.first
                    action { message = "Voz guardada" }
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                SecondaryAction(enabled = enabled && !busy, onClick = {
                    action { message = "Guardado" }
                }) { Text("Guardar") }
                SecondaryAction(enabled = enabled && !busy, onClick = {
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
                SecondaryAction(enabled = enabled && !busy, onClick = {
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
                SecondaryAction(enabled = enabled && !busy, onClick = {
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

/**
 * The diagnostic of the last script written with Gemini Nano. The sheet that shows it closes by
 * itself when the script goes straight to a video, so the video's technical details offer it too.
 */
internal object ScriptDiagnostic {
    var last by mutableStateOf("")
}

@Composable
internal fun GenerateDialog(
    settings: EngineSettings,
    aspect: String,
    replacing: Boolean,
    dismiss: () -> Unit,
    topic: String = "",
    duration: String? = null,
    autoStart: Boolean = false,
    accept: (Script, ScriptEngine, Map<String, Map<String, List<String>>>, Boolean) -> Unit,
) {
    var topic by rememberSaveable { mutableStateOf(topic.take(1000)) }
    var duration by rememberSaveable { mutableStateOf(duration ?: "30 s") }
    var format by rememberSaveable { mutableStateOf(aspect) }
    var engine by rememberSaveable { mutableStateOf(settings.scriptDefault()) }
    var nanoStatus by remember { mutableStateOf<NanoStatus?>(null) }
    var message by remember { mutableStateOf("") }
    var job by remember { mutableStateOf<Job?>(null) }
    var generating by remember { mutableStateOf(false) }
    var partial by remember { mutableStateOf(false) }
    var details by remember { mutableStateOf(false) }
    var diagnosticText by remember { mutableStateOf("") }
    var step by remember { mutableIntStateOf(0) }
    var steps by remember { mutableIntStateOf(0) }
    var capped by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val view = LocalView.current
    val running = job != null
    val short = engine == ScriptEngine.NANO
    val nanoDurations = listOf("30 s", "1 min", "2 min", "3 min", "5 min")
    LaunchedEffect(Unit) { nanoStatus = NanoEngine.status() }
    LaunchedEffect(short, duration) {
        if (short && duration !in nanoDurations) {
            duration = "5 min"
            capped = true
        }
        if (!short) capped = false
    }
    DisposableEffect(view, generating) {
        val previous = view.keepScreenOn
        if (generating) view.keepScreenOn = true
        onDispose { if (generating) view.keepScreenOn = previous }
    }
    fun cancel() {
        job?.cancel()
        dismiss()
    }
    val canGenerate = !running && topic.isNotBlank() && engine != ScriptEngine.MANUAL &&
        (!short || nanoStatus?.state == FeatureStatus.AVAILABLE)
    fun startGeneration() {
        if (!canGenerate) return
        if (short && duration !in nanoDurations) duration = "5 min"
        generating = true
        message = ""
        details = false
        diagnosticText = ""
        step = 0
        steps = 0
        job = scope.launch {
            val motor = if (short) NanoEngine else CloudScript(engine, settings)
            val seconds = if (duration == "30 s") 30 else duration.substringBefore(" ").toInt() * 60
            val diagnostic = ChainDiagnostic()
            fun refreshDiagnostic() {
                diagnosticText = buildString {
                    appendLine("Modelo: " + (nanoStatus?.model ?: "desconocido"))
                    appendLine("Teléfono: " + Build.MANUFACTURER + " " + Build.MODEL)
                    appendLine("Android: " + Build.VERSION.RELEASE)
                    appendLine("Clipoteca: " + BuildConfig.VERSION_NAME + " (" + BuildConfig.VERSION_CODE + ")")
                    appendLine("Tema: " + topic.replace(Regex("\\s+"), " ").take(80))
                    appendLine("Segundos pedidos: $seconds")
                    appendLine("Escenas pedidas: " + GenerativeScript.count(seconds))
                    appendLine("Escenas logradas: " + diagnostic.achieved)
                    appendLine("Llamadas: " + diagnostic.calls + " | Tiempo: " + diagnostic.elapsedMs + " ms")
                    appendLine("Ancla del tema: " + diagnostic.anchor.entries.joinToString(" · ") { "${it.key}: ${it.value}" }.ifBlank { "sin ancla" })
                    diagnostic.warning?.let { appendLine(it) }
                    diagnostic.entries.forEach { appendLine(it.toString()) }
                }
                ScriptDiagnostic.last = diagnosticText
            }
            try {
                if (short) {
                    message = "Preparando Gemini Nano"
                    NanoEngine.warmup()
                }
                val script = GenerativeScript.create(motor, topic, seconds, format, diagnostic,
                    { current, total, label ->
                        step = current
                        steps = total
                        message = "Paso $current de $total: $label"
                    }) { from, to, total ->
                    message = "Escenas $from a $to de $total"
                }
                if (short) refreshDiagnostic()
                val warning = diagnostic.warning
                accept(script, engine, diagnostic.searchTerms.toMap(), warning == null)
                if (warning != null) {
                    partial = true
                    message = warning
                } else {
                    // Keep the local diagnostic available after a successful run.
                    if (short) {
                        partial = true
                        message = "Guion creado"
                    } else dismiss()
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: IllegalArgumentException) {
                message = e.message ?: "No se pudo generar el guion"
            } catch (e: Exception) {
                message = e.message ?: "No se pudo generar el guion"
            } finally {
                if (short) refreshDiagnostic()
                generating = false
                job = null
            }
        }
    }
    var autoAttempted by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(nanoStatus, autoStart) {
        if (autoStart && !autoAttempted && nanoStatus != null) {
            autoAttempted = true
            if (canGenerate) startGeneration()
        }
    }
    ClipSheet("Crear con IA", { cancel() }) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (replacing && !partial) Text("Al generar correctamente se reemplazará el guion actual.")
            OutlinedTextField(topic, { topic = it.take(1000) }, label = { Text("Tema") },
                enabled = !running && !partial)
            val durations = if (short) nanoDurations else nanoDurations + listOf("10 min", "15 min", "30 min")
            Choice("Duración", durations, duration, !running && !partial) { duration = it }
            Choice("Formato", VideoFormat.entries.map { it.aspect }, format, !running && !partial) { format = it }
            Choice("Motor", ScriptEngine.entries.filter {
                it != ScriptEngine.MANUAL && (it != ScriptEngine.NANO || nanoStatus?.selectable == true)
            }.map { it.label }, engine.label, !running && !partial) { label ->
                engine = ScriptEngine.entries.first { it.label == label }
            }
            if (short) {
                Text("Gemini Nano trabaja por pasos cortos dentro del teléfono. Mantén la app abierta.")
                if (capped) Text("Con Gemini Nano, hasta 5 minutos")
            }
            if (short && nanoStatus?.state == FeatureStatus.DOWNLOADABLE) {
                Text("Este teléfono lo trae. Falta bajar el modelo una vez.")
                SecondaryAction(enabled = !running, onClick = {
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
            if (short && nanoStatus?.selectable != true) {
                Text("Consulta la disponibilidad y los detalles de Gemini Nano en Ajustes.")
            }
            if (engine != ScriptEngine.MANUAL && !short) {
                Text("El tema se enviará al proveedor seleccionado y puede generar costos.")
            }
            if (running) {
                if (short && generating && steps > 0) {
                    LinearProgressIndicator(
                        progress = { (step - 1).coerceAtLeast(0).toFloat() / steps },
                        modifier = Modifier.fillMaxWidth(),
                    )
                } else LinearProgressIndicator(Modifier.fillMaxWidth())
            }
            Text(message)
            if (diagnosticText.isNotBlank()) {
                TextButton(onClick = { details = !details }) { Text("Detalles") }
                if (details) Text(diagnosticText, style = MaterialTheme.typography.bodySmall)
                TextButton(onClick = {
                    val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                    clipboard.setPrimaryClip(ClipData.newPlainText("Diagnóstico", diagnosticText))
                }) { Text("Copiar diagnóstico") }
            }
        }
        if (partial) {
            PrimaryAction(onClick = dismiss) { Text("Listo") }
        } else PrimaryAction(enabled = canGenerate, onClick = { startGeneration() }) { Text(if (replacing) "Crear y reemplazar" else "Crear") }
    }
}
