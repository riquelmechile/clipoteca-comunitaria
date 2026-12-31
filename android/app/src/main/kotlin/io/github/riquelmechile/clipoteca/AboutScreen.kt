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

@Composable
internal fun AboutScreen(update: UpdateState, running: Boolean, canRender: Boolean, notice: (String) -> Unit) {
    val context = LocalContext.current
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(16.dp)) {
        ClipMark(Modifier.size(64.dp))
        ScreenTitle("Acerca")
        Text("Clipoteca Comunitaria, MIT", style = MaterialTheme.typography.titleLarge)
        UpdateAbout(update)
        UpdateCard(update, running)
        SecondaryAction(enabled = canRender, onClick = {
            LastRenderCache.clear(context)
            notice("Caché borrada")
        }) { Text("Borrar caché") }
        Text("Kotlin, AndroidX Compose Material 3 y Media3: Apache-2.0. " +
            "El prototipo no utiliza FFmpeg. sherpa-onnx 2.0.4 ejecuta la voz en el dispositivo.")
        Text("Supertonic 3 int8: OpenRAIL-M. Modelo descargado solo con consentimiento; no está incluido en el APK. " +
            "El uso está sujeto a las restricciones de su licencia; no es una licencia MIT ni Apache.")
        Text("Neodragon (Qualcomm AI Research): BSD-3-Clause-Clear y licencia de IA responsable de Qualcomm. " +
            "neodragon-demo (Abraham Paul J.): BSD-3-Clause-Clear. Qualcomm AI Runtime: licencia de Qualcomm.")
        Text("Revisión visual: CLIP ViT-B/32 (OpenAI, MIT; conversión Xenova) y ONNX Runtime (Microsoft, MIT).")
        Text("Tipografía de títulos: Big Shoulders (The Big Shoulders Project Authors), SIL Open Font License 1.1.")
        Text("Los subtítulos exactos usan modelos del Montreal Forced Aligner (McAuliffe y Sonderegger), " +
            "licencia CC BY 4.0: spanish_mfa y spanish_latin_america_mfa 3.3.0; " +
            "english_mfa y english_us_mfa 3.1.0.")
        TextButton(onClick = {
            context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(MODEL_LICENSE)))
        }) { Text("Licencia y restricciones completas del modelo") }
                Text(
                    "Los medios personales permanecen en el teléfono. La descarga inicial del modelo y la " +
                        "búsqueda y descarga de la biblioteca usan internet. La app consulta a GitHub si hay " +
                        "una versión nueva y la descarga de allí. Sin analítica. Los motores de nube envían " +
                        "el tema o narración al proveedor elegido con tu clave. Nano y Sin IA no envían el tema " +
                        "a un proveedor de guion; Supertonic sintetiza localmente. Si activas Pexels o Pixabay, " +
                        "los términos de búsqueda se envían a ese banco con tu clave."
                )
        TextButton(onClick = {
            runCatching {
                context.startActivity(Intent(Intent.ACTION_VIEW,
                    Uri.parse("https://github.com/riquelmechile/clipoteca-comunitaria")))
            }
        }) { Text("Repositorio de Clipoteca") }
    }
}
