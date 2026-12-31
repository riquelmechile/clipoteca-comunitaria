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

import android.graphics.Bitmap
import android.media.MediaMetadataRetriever
import io.github.riquelmechile.clipoteca.core.SceneResult
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@Composable
internal fun ScenesPanel(
    movie: Uri, scenes: List<SceneResult>, enabled: Boolean,
    own: (SceneResult, Uri) -> Unit, goToModels: () -> Unit,
    generated: (SceneResult, GeneratedResult) -> Unit, replace: (SceneResult) -> Unit,
) {
    if (scenes.isEmpty()) return
    val context = LocalContext.current
    var selected by rememberSaveable(movie.toString()) { mutableStateOf<String?>(null) }
    val scene = scenes.firstOrNull { it.id == selected }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        val current = scene
        if (uri != null && current != null) {
            selected = null
            own(current, uri)
        }
    }
    Text("Escenas", style = MaterialTheme.typography.titleLarge)
    val aspect = RenderStore.state.value.measurement?.aspect ?: "9:16"
    val ratio = if (aspect == "9:16") 9f / 16 else if (aspect == "16:9") 16f / 9 else 1f
    BoxWithConstraints {
        val columns = if (maxWidth >= 480.dp) 4 else 3
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            for (group in scenes.chunked(columns)) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    for (item in group) {
                        key(movie, item.id) {
                            val thumbnail by produceState<Bitmap?>(null, movie, item) {
                                value = withContext(Dispatchers.IO) {
                                    val retriever = MediaMetadataRetriever()
                                    try {
                                        retriever.setDataSource(context, movie)
                                        if (Build.VERSION.SDK_INT >= 27) retriever.getScaledFrameAtTime(
                                            (item.startMs + item.durationMs / 2) * 1000,
                                            MediaMetadataRetriever.OPTION_CLOSEST_SYNC,
                                            if (ratio < 1) 180 else 320, if (ratio > 1) 180 else 320,
                                        ) else retriever.getFrameAtTime(
                                            (item.startMs + item.durationMs / 2) * 1000,
                                            MediaMetadataRetriever.OPTION_CLOSEST_SYNC,
                                        )
                                    } catch (_: Exception) {
                                        null
                                    } finally {
                                        retriever.release()
                                    }
                                }
                            }
                            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(6.dp)).background(Pelicula).padding(horizontal = 4.dp)) {
                                FilmHoles(Modifier.fillMaxWidth().height(10.dp), vertical = false)
                                Box(Modifier.fillMaxWidth().aspectRatio(ratio).clip(RoundedCornerShape(6.dp))
                                    .background(Tinta).clickable { selected = item.id },
                                    contentAlignment = Alignment.Center) {
                                    thumbnail?.let {
                                        Image(it.asImageBitmap(), "Miniatura de escena", Modifier.fillMaxSize(),
                                            contentScale = ContentScale.Crop)
                                    } ?: ClipIcon("Reproducir")
                                }
                                FilmHoles(Modifier.fillMaxWidth().height(10.dp), vertical = false)
                                }
                                Text(item.title.ifBlank { "Escena" }, maxLines = 2)
                                if (item.approximate) Text("aproximado", color = Bruma)
                                TextButton(enabled = enabled, onClick = { selected = item.id },
                                    contentPadding = PaddingValues(0.dp)) {
                                    Text(if (item.replaceable) "Cambiar clip" else "Cambiar medio",
                                        color = if (item.replaceable) Menta else Ambar)
                                }
                            }
                        }
                    }
                    repeat(columns - group.size) { Spacer(Modifier.weight(1f)) }
                }
            }
        }
    }
    if (scene != null) ClipSheet(scene.title.ifBlank { "Escena" }, { selected = null }) {
        if (scene.foundBy.isNotBlank()) Text("Encontrado en " + scene.foundBy)
        scene.clips.mapNotNull { it.visual }.forEach {
            Text("Parecido con la escena: " + String.format(Locale.getDefault(), "%.2f", it.sim))
        }
        val matched = scene.clips.flatMap { it.matchedWords }.distinct()
        if (matched.isNotEmpty()) Text("Coincide con: " + matched.joinToString(", "))
        if (scene.approximate) Text("Clip aproximado: ninguna fuente tenía uno que coincidiera con la escena")
        for (credit in scene.clips.map { it.credit }.distinctBy { it.key }) {
            Text(listOf(credit.source, credit.author, credit.license).filter { it.isNotBlank() }
                .joinToString(", "))
        }
        SecondaryAction(enabled = enabled, onClick = { selected = null; replace(scene) }) {
            Text(if (scene.replaceable) "Cambiar clip" else "Volver a buscar clip")
        }
        SecondaryAction(enabled = enabled, onClick = {
            picker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageAndVideo))
        }) { Text(if (scene.replaceable) "Usar foto o video mío" else "Cambiar medio") }
        SceneGenerator(scene, movie, enabled, goToModels) { result ->
            selected = null
            generated(scene, result)
        }
    }
}
