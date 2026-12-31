package io.github.riquelmechile.clipoteca

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.content.pm.PackageManager
import android.os.Build
import android.os.SystemClock
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import androidx.core.content.IntentCompat
import androidx.core.content.pm.PackageInfoCompat
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import io.github.riquelmechile.clipoteca.core.UpdateFeed
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private const val PREFS = "app_updates"
private const val PREVIOUS = "previous_version"
private const val INSTALL_SESSION = "install_session"
private const val INSTALL_ERROR = "install_error"
private const val LAST_NOTIFIED = "last_notified"
private const val CHANNEL = "updates"

private fun prefs(context: Context) = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

internal suspend fun findUpdate(): UpdateFeed? = withContext(Dispatchers.IO) {
    val out = ByteArrayOutputStream()
    try {
        request(BuildConfig.UPDATES_URL + "latest.json") {
            copyBounded(it, out, UpdateFeed.MAX_FEED_BYTES.toLong())
        }
    } catch (e: DownloadHttpException) {
        if (e.status == 404) return@withContext null
        throw e
    }
    UpdateFeed.parse(out.toString("UTF-8"), BuildConfig.UPDATES_URL)
        .takeIf { it.isNewerThan(BuildConfig.VERSION_CODE) }
}

private suspend fun downloadUpdate(context: Context, feed: UpdateFeed, progress: (Int) -> Unit): File {
    val dir = File(context.cacheDir, "updates")
    check(dir.isDirectory || dir.mkdirs()) { "No se pudo preparar la descarga" }
    val target = File(dir, "${feed.versionCode}.apk")
    dir.listFiles().orEmpty().filter { it != target }.forEach { it.delete() }
    fun valid(file: File) = file.isFile && file.length() == feed.size && sha256(file) == feed.sha256
    if (valid(target)) {
        progress(100)
        return target
    }
    target.delete()
    val part = File.createTempFile("update-", ".part", dir)
    try {
        request(feed.apkUrl) { input ->
            part.outputStream().use { output ->
                copyBounded(input, output, feed.size) { bytes ->
                    progress((bytes * 100 / feed.size).toInt())
                }
            }
        }
        currentCoroutineContext().ensureActive()
        require(valid(part)) { "El APK no coincide con el tamaño o SHA-256 esperado" }
        check(part.renameTo(target)) { "No se pudo guardar el APK" }
        return target
    } finally {
        part.delete()
    }
}

private fun installApk(context: Context, file: File, feed: UpdateFeed) {
    val pm = context.packageManager
    require(feed.isNewerThan(BuildConfig.VERSION_CODE)) { "La versión no es más nueva" }
    require(pm.canRequestPackageInstalls()) { "Falta el permiso para instalar aplicaciones" }
    require(file.isFile && file.length() == feed.size && sha256(file) == feed.sha256) {
        file.delete()
        "El APK no coincide con el tamaño o SHA-256 esperado"
    }
    @Suppress("DEPRECATION")
    val archive = pm.getPackageArchiveInfo(file.absolutePath, 0)
    require(archive != null && archive.packageName == context.packageName &&
        PackageInfoCompat.getLongVersionCode(archive) == feed.versionCode.toLong()) {
        file.delete()
        "El APK no corresponde a esta aplicación o versión"
    }
    val installer = pm.packageInstaller
    installer.mySessions.forEach { installer.abandonSession(it.sessionId) }
    val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL).apply {
        setAppPackageName(context.packageName)
        setSize(feed.size)
        if (Build.VERSION.SDK_INT >= 31) {
            setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED)
        }
    }
    val id = installer.createSession(params)
    try {
        installer.openSession(id).use { session ->
            session.openWrite("base.apk", 0, feed.size).use { output ->
                file.inputStream().use { it.copyTo(output) }
                session.fsync(output)
            }
            check(prefs(context).edit().putString(PREVIOUS, BuildConfig.VERSION_NAME)
                .putInt(INSTALL_SESSION, id).remove(INSTALL_ERROR).commit()) { "No se pudo registrar la actualización" }
            val callback = Intent(context, InstallStatusReceiver::class.java)
            val flags = PendingIntent.FLAG_UPDATE_CURRENT or
                (if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0)
            val sender = PendingIntent.getBroadcast(context, id, callback, flags).intentSender
            session.commit(sender)
        }
    } catch (e: Exception) {
        runCatching { installer.abandonSession(id) }
        prefs(context).edit().remove(PREVIOUS).remove(INSTALL_SESSION).apply()
        throw e
    }
}

internal data class UpdateState(
    val feed: UpdateFeed? = null,
    val checking: Boolean = false,
    val checked: Boolean = false,
    val downloading: Boolean = false,
    val progress: Int = 0,
    val installing: Boolean = false,
    val error: String? = null
) {
    val busy: Boolean get() = downloading || installing
}

internal object UpdateStore {
    val state = MutableStateFlow(UpdateState())
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var downloadJob: Job? = null
    private var lastCheck: Long? = null

    fun initialize(context: Context) {
        val settings = prefs(context)
        val id = settings.getInt(INSTALL_SESSION, -1)
        val installer = context.packageManager.packageInstaller
        val active = if (id >= 0) installer.getSessionInfo(id) != null
        else installer.mySessions.any { it.isActive }
        // Keep the previous version until the replacement broadcast or explicit failure.
        // An installation may finish between activity recreation and that broadcast.
        state.update {
            it.copy(
                installing = (active && settings.contains(PREVIOUS)) || (downloadJob?.isActive == true && it.installing),
                error = settings.getString(INSTALL_ERROR, null) ?: it.error
            )
        }
    }

    fun check(context: Context, manual: Boolean) {
        if (state.value.checking || state.value.busy) return
        val now = SystemClock.elapsedRealtime()
        if (!manual && lastCheck?.let { now - it < 15 * 60 * 1000L } == true) return
        lastCheck = now
        state.update { it.copy(checking = true, error = if (manual) null else it.error) }
        scope.launch {
            try {
                val feed = findUpdate()
                state.update { it.copy(feed = feed, checked = true) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (manual) {
                    state.update { it.copy(error = "No se pudo buscar la actualización: " + e.message.orEmpty()) }
                }
            } finally {
                state.update { it.copy(checking = false) }
            }
        }
    }

    fun start(context: Context) {
        val app = context.applicationContext
        val feed = state.value.feed ?: return
        if (state.value.busy || RenderStore.state.value.running || GeneratorStore.state.value.generating) return
        if (!app.packageManager.canRequestPackageInstalls()) {
            state.update {
                it.copy(error = "Permite instalar aplicaciones de esta fuente para actualizar Clipoteca.")
            }
            return
        }
        prefs(app).edit().remove(INSTALL_ERROR).apply()
        state.update { it.copy(downloading = true, progress = 0, error = null) }
        downloadJob = scope.launch {
            try {
                val apk = withContext(Dispatchers.IO) {
                    downloadUpdate(app, feed) { percent ->
                        state.update { it.copy(progress = percent) }
                    }
                }
                currentCoroutineContext().ensureActive()
                kotlin.check(!RenderStore.state.value.running && !GeneratorStore.state.value.generating) { "Hay un render o medición en curso" }
                state.update { it.copy(downloading = false, installing = true) }
                withContext(Dispatchers.IO) { installApk(app, apk, feed) }
            } catch (e: CancellationException) {
                state.update { it.copy(downloading = false, installing = false) }
                throw e
            } catch (e: Exception) {
                state.update {
                    it.copy(
                        downloading = false,
                        installing = false,
                        error = "No se pudo actualizar: " + e.message.orEmpty()
                    )
                }
            }
        }
    }

    fun cancel() {
        if (state.value.downloading) downloadJob?.cancel()
    }

    fun installationFailed(context: Context, detail: String) {
        val message = "No se pudo instalar la actualización: " + detail.take(300)
        prefs(context).edit().remove(PREVIOUS).remove(INSTALL_SESSION).putString(INSTALL_ERROR, message).apply()
        state.update { it.copy(installing = false, downloading = false, error = message) }
    }
}

class InstallStatusReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        when (intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)) {
            PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                val confirmation = IntentCompat.getParcelableExtra(intent, Intent.EXTRA_INTENT, Intent::class.java)
                try {
                    requireNotNull(confirmation) { "Android no entregó la confirmación" }
                    context.startActivity(confirmation.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                } catch (e: Exception) {
                    UpdateStore.installationFailed(context, e.message ?: "No se pudo abrir la confirmación")
                }
            }
            PackageInstaller.STATUS_SUCCESS -> Unit
            else -> UpdateStore.installationFailed(
                context,
                intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE) ?: "Android rechazó el APK"
            )
        }
    }
}

class UpdatedReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Intent.ACTION_MY_PACKAGE_REPLACED) return
        val settings = prefs(context)
        val previous = settings.getString(PREVIOUS, null) ?: return
        settings.edit().remove(PREVIOUS).remove(INSTALL_SESSION).remove(INSTALL_ERROR).apply()
        notifyUpdate(
            context, 3, "Clipoteca quedó actualizada",
            "Pasaste de la " + previous + " a la " + BuildConfig.VERSION_NAME + ". Toca para abrirla."
        )
    }
}

private fun notifyUpdate(context: Context, id: Int, title: String, body: String): Boolean {
    if (Build.VERSION.SDK_INT >= 33 &&
        ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) !=
        PackageManager.PERMISSION_GRANTED
    ) return false
    val manager = context.getSystemService(NotificationManager::class.java) ?: return false
    if (!manager.areNotificationsEnabled()) return false
    return try {
        manager.createNotificationChannel(
            NotificationChannel(CHANNEL, "Actualizaciones", NotificationManager.IMPORTANCE_DEFAULT)
        )
        if (manager.getNotificationChannel(CHANNEL)?.importance == NotificationManager.IMPORTANCE_NONE) return false
        val open = PendingIntent.getActivity(
            context, id, Intent(context, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        manager.notify(
            id,
            NotificationCompat.Builder(context, CHANNEL)
                .setSmallIcon(android.R.drawable.stat_sys_download_done)
                .setContentTitle(title)
                .setContentText(body)
                .setStyle(NotificationCompat.BigTextStyle().bigText(body))
                .setContentIntent(open)
                .setAutoCancel(true)
                .build()
        )
        true
    } catch (_: SecurityException) {
        false
    }
}

class UpdateWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        try {
            val feed = findUpdate() ?: return Result.success()
            val settings = prefs(applicationContext)
            if (settings.getInt(LAST_NOTIFIED, 0) < feed.versionCode &&
                notifyUpdate(
                    applicationContext, 2, "Hay una versión nueva de Clipoteca",
                    "Tienes la " + BuildConfig.VERSION_NAME + ". Toca para ver qué trae la " +
                        feed.versionName + " y actualizar."
                )
            ) settings.edit().putInt(LAST_NOTIFIED, feed.versionCode).apply()
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            // La comprobación periódica no interrumpe al usuario.
        }
        return Result.success()
    }
}

internal fun scheduleUpdateChecks(context: Context) {
    val periodic = PeriodicWorkRequestBuilder<UpdateWorker>(12, TimeUnit.HOURS)
        .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
        .setInitialDelay(12, TimeUnit.HOURS)
        .build()
    WorkManager.getInstance(context).enqueueUniquePeriodicWork(
        "clipoteca-updates", ExistingPeriodicWorkPolicy.KEEP, periodic
    )
}
