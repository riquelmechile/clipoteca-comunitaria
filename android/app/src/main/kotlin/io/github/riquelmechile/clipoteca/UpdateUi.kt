package io.github.riquelmechile.clipoteca

import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp

@Composable
internal fun UpdateCard(state: UpdateState, renderRunning: Boolean) {
    val feed = state.feed ?: return
    val context = LocalContext.current
    Card(Modifier.fillMaxWidth().padding(bottom = 8.dp)) {
        Column(Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text("Versión ${feed.versionName} disponible", style = MaterialTheme.typography.titleMedium)
            Text("Tienes la ${BuildConfig.VERSION_NAME}.")
            if (feed.notes.isNotBlank()) {
                Text(feed.notes, Modifier.heightIn(max = 72.dp).verticalScroll(rememberScrollState()))
            }
            val mb = (feed.size + 999999) / 1000000
            Text("Pesa $mb MB. Tus datos y el modelo de voz se mantienen.")
            when {
                state.installing -> Text("La app se cerrará sola. Te avisaremos cuando esté lista.")
                state.downloading -> {
                    Text("Descargando ${state.progress} %")
                    LinearProgressIndicator(progress = { state.progress / 100f }, modifier = Modifier.fillMaxWidth())
                    SecondaryAction(onClick = { UpdateStore.cancel() }) { Text("Cancelar") }
                }
                else -> {
                    if (renderRunning) Text("Termina el render o la medición antes de actualizar.")
                    if (!context.packageManager.canRequestPackageInstalls()) {
                        Text("Android necesita permiso para instalar aplicaciones desde Clipoteca.")
                    }
                    PrimaryAction(
                        enabled = !renderRunning && !state.checking,
                        onClick = {
                            if (!context.packageManager.canRequestPackageInstalls()) {
                                try {
                                    context.startActivity(
                                        Intent(
                                            Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                                            Uri.parse("package:" + context.packageName)
                                        )
                                    )
                                } catch (_: Exception) {
                                    UpdateStore.state.value = state.copy(
                                        error = "Abre Ajustes y permite instalar apps desde Clipoteca."
                                    )
                                }
                            } else {
                                UpdateStore.start(context)
                            }
                        }
                    ) { Text("Actualizar ahora") }
                }
            }
            state.error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        }
    }
}

@Composable
internal fun UpdateAbout(state: UpdateState) {
    val context = LocalContext.current
    Text("Versión instalada: ${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})")
    SecondaryAction(
        enabled = !state.checking && !state.busy,
        onClick = { UpdateStore.check(context.applicationContext, manual = true) }
    ) { Text(if (state.checking) "Buscando…" else "Buscar actualización") }
    if (state.checked && state.feed == null && state.error == null && !state.checking) Text("Estás al día.")
    if (state.feed == null) {
        if (state.installing) Text("La app se cerrará sola. Te avisaremos cuando esté lista.")
        state.error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
    }
}
