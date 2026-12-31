package io.github.riquelmechile.clipoteca

import android.Manifest
import android.content.*
import android.content.pm.PackageManager
import android.net.Uri
import android.os.*
import androidx.activity.ComponentActivity
import androidx.activity.enableEdgeToEdge
import androidx.activity.SystemBarStyle
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.activity.compose.setContent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import io.github.riquelmechile.clipoteca.core.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import androidx.media3.common.MediaItem
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.PlayerView
import kotlinx.serialization.json.*
import java.io.File
import java.util.Locale

@androidx.annotation.OptIn(UnstableApi::class)
class MainActivity : ComponentActivity() {
    private var resumeCount by mutableIntStateOf(0)
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
        )
        RenderStore.initialize(applicationContext)
        GeneratorStore.cleanup(applicationContext)
        UpdateStore.initialize(applicationContext)
        scheduleUpdateChecks(applicationContext)
        setContent {
            ClipotecaTheme {
                Surface(Modifier.fillMaxSize()) { App(resumeCount) }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        resumeCount++
        UpdateStore.check(applicationContext, manual = false)
    }
}
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun App(resumeCount: Int){
    val context=LocalContext.current
    val state by RenderStore.state.collectAsState()
    val inputs by RenderStore.inputs.collectAsState()
    val settings by RenderStore.settings.collectAsState()
    val update by UpdateStore.state.collectAsState()
    val generator by GeneratorStore.state.collectAsState()
    val canRender = !state.running && !update.busy && !generator.generating
    // Also while models download: with the screen off the phone may put the transfer to sleep.
    DisposableEffect(generator.busy) {
        val window = (context as? ComponentActivity)?.window
        if (generator.busy) window?.addFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        onDispose { window?.clearFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON) }
    }
    var tab by rememberSaveable { mutableStateOf("Guion") }
    var notice by rememberSaveable { mutableStateOf(RenderStore.draftError) }
    var paste by rememberSaveable { mutableStateOf<String?>(null) }
    val engines = remember { EngineSettings(context) }
    var voiceEngine by rememberSaveable { mutableStateOf(engines.voiceDefault()) }
    var generate by rememberSaveable { mutableStateOf(false) }
    val draft = Request(inputs, settings = settings, voiceEngine = voiceEngine.name)
    val estimated = AppVideo.estimate(draft.rawScript())
    val videoFormat = VideoFormat.of(settings.aspect)
    val available = AppVideo.availableSeconds(android.os.StatFs(context.cacheDir.path).availableBytes,
        videoFormat, !VoiceModel(context).ready() && voiceEngine != VoiceEngine.ELEVEN)
    fun saveInputs(next: List<Input>) {
        RenderStore.inputs.value = next
        RenderStore.save(context)
    }
    fun saveSettings(next: DraftSettings) {
        RenderStore.settings.value = next
        RenderStore.save(context)
    }
    val notification = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {}
    LaunchedEffect(generator.busy) {
        if (generator.busy && Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED)
            notification.launch(Manifest.permission.POST_NOTIFICATIONS)
    }
    var consent by remember { mutableStateOf<Request?>(null) }
    fun launch(request: Request) {
        if (RenderStore.state.value.running || UpdateStore.state.value.busy || GeneratorStore.state.value.generating) return
        try {
            RenderStore.pending = request
            RenderStore.state.value = RenderStore.state.value.copy(stage = "Iniciando", running = true, error = null)
            ContextCompat.startForegroundService(context, Intent(context, RenderService::class.java))
            tab = "Video"
            if (Build.VERSION.SDK_INT >= 33 &&
                ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) !=
                PackageManager.PERMISSION_GRANTED
            ) notification.launch(Manifest.permission.POST_NOTIFICATIONS)
        } catch (e: Exception) {
            RenderStore.pending = null
            RenderStore.state.value = RenderState("Sin iniciar")
            notice = e.message ?: "No se pudo iniciar"
        }
    }
    fun chooseVoice(request: Request) {
        if ((!request.benchmark && request.voiceEngine == "ELEVEN") || VoiceModel(context).ready()) {
            launch(request)
        } else consent = request
    }
    LaunchedEffect(tab, resumeCount) {
        if (tab == "Guion" && engines.scriptDefault() == ScriptEngine.NANO) NanoEngine.warmup()
    }
    LaunchedEffect(state.running, state.movie, state.benchmark) {
        if (state.running) tab = "Video"
        else if (state.movie != null || state.benchmark != null) tab = "Video"
    }
    val destinations = listOf("Guion", "Video") +
        (if (PhoneGenerator.chipSupported()) listOf("Generar") else emptyList()) + listOf("Motores", "Acerca")
    val navColors = NavigationBarItemDefaults.colors(
        selectedIconColor = Menta, selectedTextColor = Menta, indicatorColor = Marco,
        unselectedIconColor = Bruma, unselectedTextColor = Bruma,
    )
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val wide = maxWidth >= 600.dp
        Scaffold(
            containerColor = Noche,
            bottomBar = {
                if (!wide) NavigationBar(containerColor = Tinta) {
                    destinations.forEach { name ->
                        NavigationBarItem(
                            selected = tab == name, onClick = { tab = name },
                            icon = { ClipIcon(name) }, label = { Text(name) }, colors = navColors,
                        )
                    }
                }
            },
        ) { padding ->
            Row(Modifier.fillMaxSize().padding(padding)) {
                if (wide) NavigationRail(containerColor = Tinta) {
                    destinations.forEach { name ->
                        NavigationRailItem(
                            selected = tab == name, onClick = { tab = name },
                            icon = { ClipIcon(name) }, label = { Text(name) },
                            colors = NavigationRailItemDefaults.colors(
                                selectedIconColor = Menta, selectedTextColor = Menta, indicatorColor = Marco,
                                unselectedIconColor = Bruma, unselectedTextColor = Bruma,
                            ),
                        )
                    }
                }
                Box(Modifier.weight(1f).fillMaxHeight(), contentAlignment = Alignment.TopCenter) {
                    Column(Modifier.widthIn(max = 840.dp).fillMaxSize().padding(horizontal = 20.dp)) {
                        Spacer(Modifier.height(16.dp))
                        val feed = update.feed
                        if (feed != null && tab != "Acerca") {
                            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                Text("Versión ${feed.versionName} disponible", Modifier.weight(1f), color = Menta)
                                TextButton(onClick = { tab = "Acerca" }) { Text("Actualizar") }
                            }
                        }
                        when (tab) {
                            "Guion" -> ScriptScreen(
                                inputs, settings, voiceEngine, estimated, available, canRender, wide,
                                engines, draft, { saveInputs(it) }, { saveSettings(it) },
                                { voiceEngine = it }, { generate = true }, { paste = "" },
                                { chooseVoice(it) }, { notice = it },
                            )
                            "Video" -> VideoScreen(
                                state, inputs, settings, engines, canRender, wide, { saveInputs(it) },
                                { launch(it) }, { notice = it }, { tab = "Guion" }, { tab = "Motores" },
                            )
                            "Generar" -> GeneratorScreen(engines) { tab = "Motores" }
                            "Motores" -> EnginesPanel(engines, canRender, resumeCount) {
                                voiceEngine = engines.voiceDefault()
                            }
                            "Acerca" -> AboutScreen(update, state.running || generator.generating, canRender) { notice = it }
                        }
                    }
                }
            }
        }
    }
    if (generate) GenerateDialog(engines, settings.aspect, inputs.isNotEmpty(), { generate = false }) { script, motor, terms ->
        RenderStore.importScript(script, terms)
        RenderStore.settings.value = RenderStore.settings.value.copy(scriptEngine = motor.label)
        RenderStore.save(context)
    }
    paste?.let { value ->
        AlertDialog(
            onDismissRequest = { paste = null },
            title = { Text("Pegar guion JSON") },
            text = { OutlinedTextField(value, { paste = it }, modifier = Modifier.fillMaxWidth(),
                minLines = 4, maxLines = 10) },
            confirmButton = {
                TextButton(onClick = {
                    try {
                        val script = Script.parseApp(value)
                        RenderStore.importScript(script)
                        RenderStore.save(context)
                        paste = null
                    } catch (e: Exception) {
                        notice = "No se pudo importar: " + (e.message ?: "JSON inválido").take(240)
                    }
                }) { Text("Importar") }
            },
            dismissButton = { TextButton(onClick = { paste = null }) { Text("Cancelar") } }
        )
    }
    consent?.let { request ->
        AlertDialog(
            onDismissRequest = { consent = null },
            title = { Text("Descargar voz local") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Supertonic 3 pesa unos 123 MiB. Se recomienda Wi-Fi. " +
                        "Su licencia OpenRAIL-M restringe ciertos usos.")
                    TextButton(onClick = {
                        context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(MODEL_LICENSE)))
                    }) { Text("Leer licencia OpenRAIL-M") }
                    if (!request.benchmark) {
                        TextButton(onClick = {
                            consent = null
                            launch(request.copy(allowSilence = true))
                        }) { Text("Continuar sin voz (silencio)") }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    consent = null
                    launch(request)
                }) { Text("Aceptar y descargar") }
            },
            dismissButton = { TextButton(onClick = { consent = null }) { Text("Cancelar") } }
        )
    }
    notice?.let {
        AlertDialog(onDismissRequest = { notice = null }, text = { Text(it) },
            confirmButton = { TextButton(onClick = { notice = null }) { Text("Cerrar") } })
    }
}
