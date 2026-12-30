package io.github.riquelmechile.clipoteca

import com.google.mlkit.genai.common.DownloadStatus
import com.google.mlkit.genai.common.FeatureStatus
import com.google.mlkit.genai.common.GenAiException
import com.google.mlkit.genai.prompt.Feature
import com.google.mlkit.genai.prompt.Generation
import com.google.mlkit.genai.prompt.GenerativeModel
import com.google.mlkit.genai.prompt.SystemInstruction
import com.google.mlkit.genai.prompt.TextPart
import com.google.mlkit.genai.prompt.generateContentRequest
import io.github.riquelmechile.clipoteca.core.Capabilities
import io.github.riquelmechile.clipoteca.core.MotorGuionGenerativo
import io.github.riquelmechile.clipoteca.core.GenerationOptions
import io.github.riquelmechile.clipoteca.core.GenerationResponse
import io.github.riquelmechile.clipoteca.core.GenerationBusy
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull

internal data class NanoFailure(
    val type: String, val code: Int?, val message: String?, val brief: String? = message,
) {
    fun userMessage(): String = when (code) {
        GenAiException.ErrorCode.BUSY -> "Android pidió esperar un momento"
        GenAiException.ErrorCode.PER_APP_BATTERY_USE_QUOTA_EXCEEDED ->
            "Se acabó por hoy el uso que Android le da a esta app"
        GenAiException.ErrorCode.BACKGROUND_USE_BLOCKED -> "Mantén Clipoteca en pantalla"
        else -> listOfNotNull(type, code?.let { "Código $it" }, brief).joinToString(": ")
    }

    companion object {
        fun from(error: Throwable): NanoFailure {
            val chain = generateSequence(error) { it.cause?.takeIf { cause -> cause !== it } }.take(16).toList()
            val cause = chain.firstOrNull { it is GenAiException } ?: error
            val frames = cause.stackTrace.take(14).joinToString(" < ") {
                it.className + "." + it.methodName + ":" + it.lineNumber
            }
            val others = chain.filter { it !== cause }.joinToString(" <- ") {
                it.javaClass.name + ": " + it.message.orEmpty()
            }
            val detail = listOfNotNull(
                cause.message,
                frames.takeIf { it.isNotEmpty() }?.let { "Traza: $it" },
                others.takeIf { it.isNotEmpty() }?.let { "Cadena: $it" },
            ).joinToString(" | ").ifEmpty { null }
            return NanoFailure(cause.javaClass.name, (cause as? GenAiException)?.errorCode, detail, cause.message)
        }
    }
}

internal data class NanoStatus(
    val state: Int? = null,
    val model: String? = null,
    val error: NanoFailure? = null,
) {
    val selectable: Boolean
        get() = state == FeatureStatus.AVAILABLE || state == FeatureStatus.DOWNLOADABLE

    val name: String
        get() = when (state) {
            FeatureStatus.AVAILABLE -> "AVAILABLE"
            FeatureStatus.DOWNLOADABLE -> "DOWNLOADABLE"
            FeatureStatus.DOWNLOADING -> "DOWNLOADING"
            FeatureStatus.UNAVAILABLE -> "UNAVAILABLE"
            null -> "sin respuesta"
            else -> "desconocido ($state)"
        }
}

internal object NanoEngine : MotorGuionGenerativo {
    override val capabilities = Capabilities(false, false, false)
    override val tareasCortas = true
    override suspend fun waitAfterBusy() { delay(5000L) }
    private val client: GenerativeModel by lazy { Generation.getClient() }
    private val inference = Mutex()

    // Keep one process-wide client; closing it after a call can mask the actual result.
    suspend fun status(): NanoStatus {
        val state = try {
            client.checkStatus()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            return NanoStatus(error = NanoFailure.from(e))
        } catch (e: LinkageError) {
            return NanoStatus(error = NanoFailure.from(e))
        }
        if (state != FeatureStatus.AVAILABLE) return NanoStatus(state)
        return try {
            NanoStatus(state, client.getBaseModelName())
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            NanoStatus(state, error = NanoFailure.from(e))
        } catch (e: LinkageError) {
            NanoStatus(state, error = NanoFailure.from(e))
        }
    }

    suspend fun download(progress: (String) -> Unit) {
        client.download().collect { state ->
            when (state) {
                is DownloadStatus.DownloadStarted -> progress("Iniciando descarga")
                is DownloadStatus.DownloadProgress ->
                    progress("Descargados " + state.totalBytesDownloaded / 1048576 + " MiB")
                DownloadStatus.DownloadCompleted -> progress("Descarga completa")
                is DownloadStatus.DownloadFailed -> throw state.e
                else -> Unit
            }
        }
    }

    suspend fun warmup() {
        try {
            withTimeout(15000L) {
                inference.withLock {
                    if (client.checkStatus() == FeatureStatus.AVAILABLE) client.warmup()
                }
            }
        } catch (_: TimeoutCancellationException) {
            // Optional optimization; generation will report actual errors.
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            // Optional optimization; generation will report actual errors.
        } catch (_: LinkageError) {
            // Optional optimization; status will report actual errors.
        }
    }

    override suspend fun generate(
        system: String, prompt: String, options: GenerationOptions,
    ): GenerationResponse {
        try {
            return withTimeoutOrNull(options.timeoutMs) {
                inference.withLock {
                    require(client.checkStatus() == FeatureStatus.AVAILABLE) {
                        "Gemini Nano no está disponible todavía"
                    }
                    val limit = client.getTokenLimit()
                    val estimatedInput = (system.length + prompt.length) / 2 + 64
                    val output = options.maxOutputTokens
                    require(limit - estimatedInput >= output) { "El tema excede el contexto de Gemini Nano" }
                    val features = try {
                        client.getAvailableFeatures()
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Exception) {
                        emptyList()
                    } catch (_: LinkageError) {
                        emptyList()
                    }
                    val hasSystem = Feature.SYSTEM_PROMPT in features
                    val input = if (hasSystem) prompt else "$system\n$prompt"
                    val request = generateContentRequest(TextPart(input)) {
                        if (hasSystem) systemInstruction = SystemInstruction(system)
                        if (Feature.THINKING_MODE in features) enableThinking = false
                        temperature = options.temperature
                        maxOutputTokens = output
                    }
                    val response = try {
                        client.generateContent(request)
                    } catch (e: GenAiException) {
                        if (e.errorCode != GenAiException.ErrorCode.BUSY) throw e
                        delay(1500L)
                        client.generateContent(request)
                    }
                    val candidate = response.candidates.firstOrNull()
                    val reason = when (val code = candidate?.finishReason) {
                        null -> null
                        0 -> "STOP"
                        1 -> "MAX_TOKENS"
                        -100 -> "OTHER"
                        else -> code.toString()
                    }
                    GenerationResponse(candidate?.text.orEmpty(), reason)
                }
            } ?: throw IllegalArgumentException(
                "Gemini Nano superó los " + options.timeoutMs / 1000 + " segundos de espera"
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: GenAiException) {
            if (e.errorCode == GenAiException.ErrorCode.BUSY) {
                throw GenerationBusy(NanoFailure.from(e).userMessage(), e)
            }
            throw IllegalArgumentException(NanoFailure.from(e).userMessage(), e)
        } catch (e: IllegalArgumentException) {
            throw e
        } catch (e: Exception) {
            throw IllegalArgumentException(NanoFailure.from(e).userMessage(), e)
        } catch (e: LinkageError) {
            throw IllegalArgumentException(NanoFailure.from(e).userMessage(), e)
        }
    }
}
