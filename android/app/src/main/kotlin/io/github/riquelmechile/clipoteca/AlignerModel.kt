package io.github.riquelmechile.clipoteca

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import com.k2fsa.sherpa.onnx.ForcedAligner
import com.k2fsa.sherpa.onnx.ForcedAlignerConfig
import io.github.riquelmechile.clipoteca.core.AlignmentWord
import io.github.riquelmechile.clipoteca.core.ForcedTiming
import io.github.riquelmechile.clipoteca.core.Pcm
import io.github.riquelmechile.clipoteca.core.Word
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.util.UUID
import java.util.zip.ZipFile

internal class AlignerModel(private val context: Context) {
    private data class Asset(val release: String, val name: String, val size: Long, val sha: String) {
        val url get() = "https://github.com/MontrealCorpusTools/mfa-models/releases/download/$release/$name"
    }

    private data class Model(val version: String, val acoustic: Asset, val dictionary: Asset) {
        val marker get() = acoustic.sha + "\n" + dictionary.sha
    }

    private companion object {
        val lock = Mutex()
        val names = setOf("final.alimdl", "tree", "lda.mat", "meta.json", "phones.txt", "graphemes.txt",
            "phone_lm.fst", "phone_pdf.counts", "rules.yaml")
        val models = mapOf(
            "es" to Model("3.3.0",
                Asset("acoustic-spanish_mfa-v3.3.0", "spanish_mfa.zip", 91852283,
                    "287f0a6a0f0c38380e794ea92e1eb04d5d61a6c24c8cd795b832e00d7939f15f"),
                Asset("dictionary-spanish_latin_america_mfa-v3.3.0", "spanish_latin_america_mfa.dict", 4134893,
                    "c7f0dd55a9feed3420767c887ccb8ce033f9e7f8abdba54cb75f0519b2d68e74")),
            "en" to Model("3.1.0",
                Asset("acoustic-english_mfa-v3.1.0", "english_mfa.zip", 92170811,
                    "2c08bd4f82c3943dd57ac09aeac99dbce17a1e1bfe9fd932c8d95cd13d971068"),
                Asset("dictionary-english_us_mfa-v3.1.0", "english_us_mfa.dict", 3113506,
                    "cbf4ed8cee1338e009b9b387bcb9ee789ce70b98c61ca9bc6ed4f4e63d4812d5")),
        )
    }

    private val parent = File(context.filesDir, "aligner")
    private fun installed(lang: String) = File(parent, lang + "-" + models.getValue(lang).version)

    fun ready(lang: String): Boolean {
        val model = models[lang] ?: return false
        val dir = installed(lang)
        return runCatching {
            File(dir, ".verified").readText() == model.marker &&
                (names + model.dictionary.name).all { File(dir, it).let { file -> file.isFile && file.length() > 0 } }
        }.getOrDefault(false)
    }

    fun open(lang: String): ForcedAligner {
        check(ready(lang)) { "Falta el modelo de subtítulos" }
        val model = models.getValue(lang)
        val dir = installed(lang)
        return ForcedAligner(config = ForcedAlignerConfig(
            modelDir = dir.absolutePath, lexicon = File(dir, model.dictionary.name).absolutePath,
        ))
    }

    private fun checkNetwork() {
        if (EngineSettings(context).get("stock", "wifiOnly", "true") != "true") return
        val manager = context.getSystemService(ConnectivityManager::class.java)
        val network = manager?.activeNetwork
        check(network != null && manager?.getNetworkCapabilities(network)
            ?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true) {
            "Descarga solo con Wi-Fi: conecta el teléfono a Wi-Fi"
        }
    }

    suspend fun install(lang: String, progress: (Float) -> Unit) = withContext(Dispatchers.IO) {
        lock.withLock {
            if (ready(lang)) return@withLock
            val model = models.getValue(lang)
            checkNetwork()
            check(parent.mkdirs() || parent.isDirectory)
            require(parent.usableSpace >= 200L * 1024 * 1024) { "Se necesitan 200 MB libres para instalar" }
            val work = File(parent, "install-" + UUID.randomUUID())
            try {
                check(work.mkdir())
                val archive = File(work, "model.zip")
                val dict = File(work, "lexicon.part")
                val stage = File(work, "model")
                val total = model.acoustic.size + model.dictionary.size
                suspend fun download(asset: Asset, file: File, offset: Long) {
                    request(asset.url) { input ->
                        file.outputStream().use { output ->
                            copyBounded(input, output, asset.size) {
                                checkNetwork()
                                progress(((offset + it).toDouble() / total * .9).toFloat())
                            }
                        }
                    }
                    require(file.length() == asset.size && sha256(file) == asset.sha) {
                        "Tamaño o SHA-256 incorrecto: " + asset.name
                    }
                }
                progress(0f)
                download(model.acoustic, archive, 0)
                download(model.dictionary, dict, model.acoustic.size)
                check(stage.mkdir())
                extract(archive, stage, model.acoustic.name.removeSuffix(".zip"))
                check(dict.renameTo(File(stage, model.dictionary.name)))
                File(stage, ".verified").writeText(model.marker)
                currentCoroutineContext().ensureActive()
                val target = installed(lang)
                if (target.exists()) check(target.deleteRecursively())
                check(stage.renameTo(target)) { "No se pudo instalar el modelo de subtítulos" }
                progress(1f)
            } finally {
                work.deleteRecursively()
            }
        }
    }

    private suspend fun extract(archive: File, stage: File, folder: String) {
        val seen = mutableSetOf<String>()
        var remaining = 100L * 1024 * 1024
        ZipFile(archive).use { zip ->
            val entries = zip.entries()
            var count = 0
            while (entries.hasMoreElements()) {
                currentCoroutineContext().ensureActive()
                val entry = entries.nextElement()
                val name = entry.name
                require(++count <= 100 && name.isNotBlank() && !name.startsWith("/") &&
                    !name.contains('\\') && !name.contains(':') && name.split('/').none { it == ".." }) {
                    "Ruta insegura en modelo"
                }
                if (entry.isDirectory) {
                    require(name.trimEnd('/') == folder)
                    continue
                }
                require(name.startsWith("$folder/"))
                val leaf = name.removePrefix("$folder/")
                require((leaf in names || leaf == "final.mdl") && seen.add(leaf)) { "Archivo de modelo inesperado" }
                if (leaf == "final.mdl") continue
                require(entry.size in 1..remaining)
                val file = File(stage, leaf)
                zip.getInputStream(entry).use { input ->
                    file.outputStream().use { output -> copyBounded(input, output, entry.size) }
                }
                require(file.length() == entry.size)
                remaining -= entry.size
            }
        }
        require(seen.containsAll(names)) { "Modelo de subtítulos incompleto" }
    }

    suspend fun remove(lang: String) = withContext(Dispatchers.IO) {
        lock.withLock {
            check(installed(lang).deleteRecursively()) { "No se pudo eliminar el modelo" }
        }
    }
}

internal fun alignWords(aligner: ForcedAligner, spoken: String, pcm: Pcm): List<Word>? {
    val sent = ForcedTiming.words(spoken)
    if (sent.isEmpty() || pcm.samples.isEmpty()) return null
    val stream = aligner.createStream()
    try {
        stream.acceptWaveform(pcm.samples, pcm.rate)
        val result = aligner.compute(stream, sent.joinToString(" "))
        val tier = result.tiers.firstOrNull { it.name == "words" } ?: return null
        return ForcedTiming.align(sent, tier.intervals.map {
            AlignmentWord(it.text, it.start.toDouble(), it.end.toDouble())
        }, pcm.seconds)
    } finally {
        stream.release()
    }
}

internal fun exactCaptions(settings: EngineSettings): Boolean =
    settings.get("voice", "exactCaptions", "false") == "true"
