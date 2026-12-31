package io.github.riquelmechile.clipoteca

import android.app.*
import android.content.*
import android.content.pm.ServiceInfo
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.net.Uri
import android.os.*
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import androidx.exifinterface.media.ExifInterface
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import java.io.File
import java.io.IOException
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean

internal const val GENERATED_CREDIT = "Generado en el teléfono con Neodragon (Qualcomm AI Research)"
internal const val GENERATED_NOTICE = "Este video tiene escenas generadas por IA: dilo al publicarlo"

internal data class GenerationRequest(
    val prompt: String, val video: Boolean = false, val seconds: Double = 2.0,
    val seed: Long = 0, val first: Uri? = null, val scene: String? = null,
    val sourceMovie: String? = null,
)
internal data class GeneratedResult(
    val request: GenerationRequest, val file: File, val elapsed: Double, val details: String,
) {
    fun uri(context: Context): Uri = FileProvider.getUriForFile(context, context.packageName + ".files", file)
}
internal sealed interface GeneratorJob {
    data class Fetch(val pack: PhoneGenerator.Pack, val wifiOnly: Boolean) : GeneratorJob
    data class Make(val request: GenerationRequest) : GeneratorJob
    data object Remove : GeneratorJob
}
internal data class GeneratorState(
    val job: GeneratorJob? = null, val done: Long = 0, val total: Long = 0,
    val fraction: Float = 0f, val part: Int = 1, val started: Long = 0,
    val result: GeneratedResult? = null, val error: String? = null,
    val retry: GeneratorJob.Fetch? = null, val unavailable: Boolean = false,
) {
    val busy get() = job != null
    val generating get() = job is GeneratorJob.Make
}

internal object GeneratorStore {
    val state = MutableStateFlow(GeneratorState())
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var releaseJob: Job? = null
    private var releaseAfterWork = false
    val cancelled = AtomicBoolean(false)
    fun directory(context: Context) = File(context.filesDir, "generados")
    fun start(context: Context, job: GeneratorJob) {
        val old = state.value
        if (old.busy || !PhoneGenerator.chipSupported()) return
        if (job is GeneratorJob.Make && (RenderStore.state.value.running || UpdateStore.state.value.busy)) {
            state.value = old.copy(error = "Hay un render, medición o actualización en curso")
            return
        }
        if (job is GeneratorJob.Fetch && old.unavailable) return
        releaseJob?.cancel()
        releaseAfterWork = false
        cancelled.set(false)
        state.value = old.copy(job = job, done = 0, total = 0, fraction = 0f, part = 1,
            started = SystemClock.elapsedRealtime(), error = null, retry = null)
        try {
            ContextCompat.startForegroundService(context, Intent(context, GeneratorService::class.java))
        } catch (e: Exception) {
            state.value = old.copy(error = e.message ?: "No se pudo iniciar")
        }
    }
    fun cancel() { cancelled.set(true) }
    fun releaseLater(immediate: Boolean = false) {
        if (immediate && state.value.generating) {
            releaseAfterWork = true
            return
        }
        val releaseNow = immediate || releaseAfterWork
        releaseAfterWork = false
        releaseJob?.cancel()
        releaseJob = scope.launch {
            if (!releaseNow) delay(60_000)
            if (!state.value.generating) PhoneGenerator.release()
        }
    }
    fun cleanup(context: Context) {
        val used = RenderStore.inputs.value.mapNotNull { it.uri?.lastPathSegment }.map { File(it).name }.toSet()
        scope.launch {
            val cutoff = System.currentTimeMillis() - 7L * 24 * 60 * 60 * 1000
            directory(context).listFiles()?.filter {
                it.isFile && it.name !in used && it.lastModified() < cutoff
            }?.forEach { it.delete() }
        }
    }
    fun discard() { if (!state.value.busy) state.value = state.value.copy(result = null, error = null) }
}

internal fun readGeneratorPhoto(context: Context, uri: Uri): Bitmap {
    val resolver = context.contentResolver
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    resolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
    require(bounds.outWidth > 0 && bounds.outHeight > 0) { "No se pudo leer la foto" }
    var sample = 1
    while (maxOf(bounds.outWidth, bounds.outHeight) / sample > 4096) sample *= 2
    val bitmap = resolver.openInputStream(uri)?.use {
        BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply { inSampleSize = sample })
    } ?: error("No se pudo leer la foto")
    // Camera photos keep the sensor orientation and say how to turn them in EXIF.
    val exif = runCatching { resolver.openInputStream(uri)?.use { ExifInterface(it) } }.getOrNull()
    val ratio = minOf(1.0, 2048.0 / maxOf(bitmap.width, bitmap.height)).toFloat()
    val turned = exif != null && (exif.isFlipped || exif.rotationDegrees != 0)
    if (ratio >= 1f && !turned) return bitmap
    val matrix = Matrix().apply {
        postScale(ratio, ratio)
        if (exif != null) {
            if (exif.isFlipped) postScale(-1f, 1f)
            postRotate(exif.rotationDegrees.toFloat())
        }
    }
    return Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, matrix, true)
        .also { if (it !== bitmap) bitmap.recycle() }
}

class GeneratorService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var worker: Job? = null
    override fun onBind(intent: Intent?): IBinder? = null
    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == "cancel") { GeneratorStore.cancel(); return START_NOT_STICKY }
        if (worker?.isActive == true) return START_NOT_STICKY
        val task = GeneratorStore.state.value.job ?: run { stopSelf(); return START_NOT_STICKY }
        val manager = requireNotNull(getSystemService(NotificationManager::class.java))
        manager.createNotificationChannel(NotificationChannel("generator", "Generación Clipoteca", NotificationManager.IMPORTANCE_LOW))
        val open = PendingIntent.getActivity(this, 22, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        val cancel = PendingIntent.getService(this, 23, Intent(this, GeneratorService::class.java).setAction("cancel"), PendingIntent.FLAG_IMMUTABLE)
        fun notification(label: String, fraction: Float) = NotificationCompat.Builder(this, "generator")
            .setSmallIcon(android.R.drawable.ic_menu_gallery).setContentTitle("Clipoteca").setContentText(label)
            .setContentIntent(open).setOngoing(true).setProgress(100, (fraction.coerceIn(0f, 1f) * 100).toInt(), false)
            .addAction(android.R.drawable.ic_menu_close_clear_cancel, "Cancelar", cancel).build()
        try {
            val n = notification("Iniciando", 0f)
            if (Build.VERSION.SDK_INT >= 35 && task is GeneratorJob.Make)
                startForeground(22, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROCESSING)
            else if (Build.VERSION.SDK_INT >= 29) startForeground(22, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
            else startForeground(22, n)
        } catch (e: Exception) {
            GeneratorStore.state.value = GeneratorStore.state.value.copy(job = null, error = e.message ?: "No se pudo iniciar")
            stopSelf()
            return START_NOT_STICKY
        }
        worker = scope.launch {
            val store = GeneratorStore
            var result: GeneratedResult? = null
            var failure: String? = null
            var retry: GeneratorJob.Fetch? = null
            var unavailable = store.state.value.unavailable
            try {
                withContext(Dispatchers.IO) {
                    fun checkCancelled() { if (store.cancelled.get()) throw CancellationException("Operación cancelada") }
                    when (task) {
                        is GeneratorJob.Fetch -> {
                            var shown = -1
                            PhoneGenerator.download(this@GeneratorService, task.pack, task.wifiOnly,
                                { store.cancelled.get() }) { done, total ->
                                store.state.value = store.state.value.copy(done = done, total = total)
                                // The system drops notification updates that come faster than a few per second.
                                val percent = if (total > 0) (done * 100 / total).toInt() else 0
                                if (percent != shown) {
                                    shown = percent
                                    manager.notify(22, notification("Descargando modelos", percent / 100f))
                                }
                            }
                        }
                        GeneratorJob.Remove -> { PhoneGenerator.remove(this@GeneratorService); unavailable = false }
                        is GeneratorJob.Make -> {
                            val req = task.request
                            val logs = mutableListOf<String>()
                            val start = SystemClock.elapsedRealtime()
                            val pm = requireNotNull(getSystemService(PowerManager::class.java))
                            val am = requireNotNull(getSystemService(ActivityManager::class.java))
                            fun thermal() = if (Build.VERSION.SDK_INT >= 29) pm.currentThermalStatus.toString() else "N/D"
                            fun memory() = ActivityManager.MemoryInfo().also { am.getMemoryInfo(it) }.availMem
                            val thermalStart = thermal()
                            val memStart = memory()
                            val dir = store.directory(this@GeneratorService).apply { mkdirs() }
                            val file = File(dir, UUID.randomUUID().toString() + if (req.video) ".mp4" else ".jpg")
                            try {
                                fun progress(f: Float, part: Int) {
                                    checkCancelled()
                                    store.state.value = store.state.value.copy(fraction = f, part = part)
                                    manager.notify(22, notification("Generando", f))
                                }
                                if (req.video) {
                                    val first = req.first?.let { readGeneratorPhoto(this@GeneratorService, it) }
                                    try {
                                        val duration = PhoneGenerator.clip(this@GeneratorService, req.prompt, req.seconds, file,
                                            req.seed, first, { store.cancelled.get() }, { logs.add(it) }, ::progress)
                                        require(duration >= req.seconds) { "El video generado es demasiado corto" }
                                    } finally { first?.recycle() }
                                } else {
                                    val bitmap = PhoneGenerator.image(this@GeneratorService, req.prompt, req.seed, { logs.add(it) }) { step, total ->
                                        progress(step.toFloat() / total.coerceAtLeast(1), 1)
                                    }
                                    try { file.outputStream().use { check(bitmap.compress(Bitmap.CompressFormat.JPEG, 95, it)) } }
                                    finally { bitmap.recycle() }
                                }
                                checkCancelled()
                                val elapsed = (SystemClock.elapsedRealtime() - start) / 1000.0
                                val detail = listOf(PhoneGenerator.chip(), "Tiempo: " + elapsed + " s",
                                    "Estado térmico: " + thermalStart + " → " + thermal(),
                                    "RAM libre (bytes): " + memStart + " → " + memory(),
                                    "Semilla: " + req.seed, "Texto: " + req.prompt, logs.joinToString("\n")).joinToString("\n")
                                result = GeneratedResult(req, file, elapsed, detail)
                            } catch (e: Throwable) { file.delete(); throw e }
                        }
                    }
                }
            } catch (e: CancellationException) {
                failure = "Operación cancelada"
            } catch (e: Throwable) {
                failure = e.message ?: "No se pudo completar la operación"
                if (task is GeneratorJob.Fetch) {
                    unavailable = e is PhoneGenerator.Unavailable
                    if (e is IOException) retry = task
                }
            } finally {
                store.state.value = store.state.value.copy(job = null, error = failure, retry = retry,
                    unavailable = unavailable, result = result ?: store.state.value.result)
                store.releaseLater()
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf()
            }
        }
        return START_NOT_STICKY
    }
    override fun onDestroy() {
        if (worker?.isActive == true) GeneratorStore.cancel()
        scope.cancel()
        super.onDestroy()
    }
}
