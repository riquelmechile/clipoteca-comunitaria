package io.github.riquelmechile.clipoteca

import com.google.mlkit.genai.common.DownloadStatus
import com.google.mlkit.genai.common.FeatureStatus
import com.google.mlkit.genai.prompt.Generation
import com.google.mlkit.genai.prompt.SystemInstruction
import com.google.mlkit.genai.prompt.TextPart
import com.google.mlkit.genai.prompt.generateContentRequest
import io.github.riquelmechile.clipoteca.core.Capabilities
import io.github.riquelmechile.clipoteca.core.MotorGuionGenerativo
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.collect

internal object NanoEngine : MotorGuionGenerativo {
    override val capabilities = Capabilities(false, false, false)

    suspend fun status(): Int {
        val client = Generation.getClient()
        return try {
            client.checkStatus()
        } finally {
            client.close()
        }
    }

    suspend fun download(progress: (String) -> Unit) {
        val client = Generation.getClient()
        try {
            client.download().collect { state ->
                when (state) {
                    is DownloadStatus.DownloadStarted -> progress("Iniciando descarga")
                    is DownloadStatus.DownloadProgress -> progress(
                        "Descargados " + state.totalBytesDownloaded / 1048576 + " MiB"
                    )
                    DownloadStatus.DownloadCompleted -> progress("Descarga completa")
                    is DownloadStatus.DownloadFailed -> throw IllegalArgumentException("No se pudo descargar Nano")
                    else -> Unit
                }
            }
        } finally {
            client.close()
        }
    }

    override suspend fun generate(system: String, prompt: String): String {
        val client = Generation.getClient()
        try {
            require(client.checkStatus() == FeatureStatus.AVAILABLE) { "Gemini Nano no está disponible todavía" }
            val limit = client.getTokenLimit()
            val estimatedInput = (system.length + prompt.length) / 2 + 64
            val output = (limit - estimatedInput).coerceAtMost(1536)
            require(output >= 256) { "El tema excede el contexto de Gemini Nano" }
            val request = if (client.isSystemPromptAvailable()) {
                generateContentRequest(SystemInstruction(system), TextPart(prompt)) {
                    temperature = 0.4f
                    maxOutputTokens = output
                }
            } else {
                generateContentRequest(TextPart(system + "\n" + prompt)) {
                    temperature = 0.4f
                    maxOutputTokens = output
                }
            }
            return client.generateContent(request).candidates.firstOrNull()?.text.orEmpty()
        } catch (e: CancellationException) {
            throw e
        } catch (e: IllegalArgumentException) {
            throw e
        } catch (_: Exception) {
            throw IllegalArgumentException("Gemini Nano no respondió. Mantén Clipoteca en primer plano.")
        } finally {
            client.close()
        }
    }
}

