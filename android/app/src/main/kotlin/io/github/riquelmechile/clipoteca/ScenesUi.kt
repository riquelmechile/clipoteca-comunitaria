package io.github.riquelmechile.clipoteca

import android.graphics.Bitmap
import android.media.MediaMetadataRetriever
import android.net.Uri
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import io.github.riquelmechile.clipoteca.core.SceneResult
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@Composable
internal fun ScenesPanel(
    movie: Uri, scenes: List<SceneResult>, enabled: Boolean, replace: (SceneResult) -> Unit,
) {
    if (scenes.isEmpty()) return
    val context = LocalContext.current
    Text("Escenas", style = MaterialTheme.typography.titleLarge)
    for (scene in scenes) {
        key(movie, scene.id) {
            val thumbnail by produceState<Bitmap?>(null, movie, scene) {
                value = withContext(Dispatchers.IO) {
                    val retriever = MediaMetadataRetriever()
                    try {
                        retriever.setDataSource(context, movie)
                        if (android.os.Build.VERSION.SDK_INT >= 27) {
                            retriever.getScaledFrameAtTime((scene.startMs + scene.durationMs / 2) * 1000,
                                MediaMetadataRetriever.OPTION_CLOSEST_SYNC, 320, 180)
                        } else retriever.getFrameAtTime((scene.startMs + scene.durationMs / 2) * 1000,
                            MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
                    } catch (_: Exception) {
                        null
                    } finally {
                        retriever.release()
                    }
                }
            }
            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    thumbnail?.let {
                        Image(it.asImageBitmap(), "Miniatura de escena", Modifier.height(120.dp))
                    }
                    Text(scene.title.ifBlank { "Escena" })
                    for (credit in scene.clips.map { it.credit }.distinctBy { it.key }) {
                        Text(listOf(credit.source, credit.author, credit.license).filter { it.isNotBlank() }
                            .joinToString(" · "))
                    }
                    if (scene.replaceable) {
                        OutlinedButton(enabled = enabled, onClick = { replace(scene) }) { Text("Cambiar clip") }
                    } else Text("Medio propio")
                }
            }
        }
    }
}
