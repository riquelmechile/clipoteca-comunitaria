package io.github.riquelmechile.clipoteca

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.ui.unit.dp
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import com.google.mlkit.genai.common.FeatureStatus
import io.github.riquelmechile.clipoteca.core.ClipCredit
import io.github.riquelmechile.clipoteca.core.ChainedScript
import io.github.riquelmechile.clipoteca.core.GenerationOptions
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

internal fun publicationText(title: String, credits: List<ClipCredit>): String =
    listOf(title, credits.distinctBy { it.key }.joinToString("\n") {
        listOf(it.source, it.author, it.license, it.origin).filter(String::isNotBlank).joinToString(" · ")
    }).filter(String::isNotBlank).joinToString("\n\n")

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun PublishPanel(
    movie: Uri, measurement: Measurement, settings: EngineSettings,
    change: (String) -> Unit, notice: (String) -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var busy by remember(movie) { mutableStateOf(false) }
    var description by remember(movie) { mutableStateOf(
        context.getSharedPreferences("publication", Context.MODE_PRIVATE)
            .getString(movie.toString(), measurement.description) ?: measurement.description
    ) }
    val motor = settings.scriptDefault()
    var nanoAvailable by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        nanoAvailable = runCatching { NanoEngine.status().state == FeatureStatus.AVAILABLE }.getOrDefault(false)
    }
    val configured = motor != ScriptEngine.MANUAL &&
        if (motor == ScriptEngine.NANO) nanoAvailable else runCatching {
            settings.key(motor.name).isNotBlank()
        }.getOrDefault(false)
    val targets = remember(movie) {
        listOf(
            "TikTok" to listOf("com.zhiliaoapp.musically", "com.ss.android.ugc.trill"),
            "Instagram" to listOf("com.instagram.android"),
            "YouTube" to listOf("com.google.android.youtube"),
            "Facebook" to listOf("com.facebook.katana"),
            "X" to listOf("com.twitter.android"),
            "WhatsApp" to listOf("com.whatsapp")
        ).mapNotNull { (name, packages) ->
            packages.firstOrNull { pkg ->
                runCatching { context.packageManager.getPackageInfo(pkg, 0) }.isSuccess
            }?.let { name to it }
        }
    }
    fun update(text: String) {
        description = text
        change(text)
    }
    fun shareTo(pkg: String?) {
        val publication = if (measurement.credits.any { it.generatedPrompt != null })
            description + "\n\nContenido con escenas generadas por IA (Neodragon)." else description
        val send = Intent(Intent.ACTION_SEND).setType("video/mp4").apply {
            putExtra(Intent.EXTRA_STREAM, movie)
            putExtra(Intent.EXTRA_TEXT, publication)
            clipData = ClipData.newRawUri("Video Clipoteca", movie)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            if (pkg != null) setPackage(pkg)
        }
        try {
            context.getSystemService(ClipboardManager::class.java)
                ?.setPrimaryClip(ClipData.newPlainText("Descripción", publication))
            context.startActivity(if (pkg == null) Intent.createChooser(send, "Publicar video") else send)
            if (pkg != null) android.widget.Toast.makeText(context,
                "Descripción copiada: pégala al publicar", android.widget.Toast.LENGTH_LONG).show()
        } catch (_: Exception) {
            notice("La aplicación no acepta el video. Prueba con Publicar video.")
        }
    }
    var editing by rememberSaveable { mutableStateOf(false) }
    if (measurement.credits.any { it.generatedPrompt != null }) Text(GENERATED_NOTICE, color = Ambar)
    // The one filled action of the screen opens the system chooser; installed apps follow as shortcuts.
    PrimaryAction("Publicar video", onClick = { shareTo(null) }, modifier = Modifier.fillMaxWidth(), mark = false)
    if (targets.isNotEmpty()) {
        Text("O directo en", color = Bruma, style = MaterialTheme.typography.bodySmall)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            targets.forEach { (name, pkg) ->
                SecondaryAction(name, onClick = { shareTo(pkg) })
            }
        }
    }
    Text("La descripción queda copiada para pegarla al publicar", color = Bruma)
    TextButton(onClick = { editing = true }) { Text("Editar descripción") }
    if (editing) ClipSheet("Descripción", { editing = false }) {
    OutlinedTextField(description, { update(it) }, label = { Text("Descripción para publicar") },
        modifier = Modifier.fillMaxWidth(), minLines = 3, maxLines = 8)
    if (configured) SecondaryAction(enabled = !busy, onClick = {
        scope.launch {
            busy = true
            try {
                val engine = if (motor == ScriptEngine.NANO) NanoEngine else CloudScript(motor, settings)
                val title = RenderStore.lastRequest?.settings?.title.orEmpty()
                val generated = if (engine.tareasCortas) {
                    val response = engine.generate(
                        ChainedScript.SYSTEM,
                        "## Tarea\nEscribe una oración de hasta 30 palabras para describir el video." +
                            "\n## Tema\n<tema>\n$title\n</tema>",
                        GenerationOptions(96, 0.6f, 60000L),
                    )
                    ChainedScript.cleanDescription(response.text).also {
                        require(it.isNotBlank()) { "Descripción vacía" }
                    }
                } else engine.generate(
                    "Escribe en español una descripción breve para publicar un video y hasta 8 hashtags.",
                    title
                ).take(1600)
                val regex = Regex("#[\\p{L}\\p{N}_]+")
                val tags = regex.findAll(generated).map { it.value }.distinct().take(8).toList()
                val body = regex.replace(generated, "").trim()
                update(listOf(title, body, tags.joinToString(" "),
                    publicationText("", measurement.credits)).filter(String::isNotBlank).joinToString("\n\n"))
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                notice("No se pudo crear la descripción con IA")
            } finally {
                busy = false
            }
        }
    }) { Text("Crear descripción con IA") }
    }
}
