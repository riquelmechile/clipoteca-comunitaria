package io.github.riquelmechile.clipoteca

import android.util.Base64
import io.github.riquelmechile.clipoteca.core.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runInterruptible
import kotlinx.serialization.json.*
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.URL
import java.net.URLEncoder
import java.nio.ByteBuffer
import java.nio.ByteOrder
import javax.net.ssl.HttpsURLConnection

private class ProviderError(val status: Int) : IllegalArgumentException(
    when (status) {
        401, 403 -> "Clave inválida o sin permisos"
        402, 429 -> "Sin saldo o límite del proveedor alcanzado"
        404 -> "Modelo, voz o dirección inexistente"
        else -> "El proveedor rechazó la petición (HTTP " + status + ")"
    }
)

private suspend fun request(
    url: String,
    headers: Map<String, String>,
    body: JsonObject? = null,
): JsonElement = runInterruptible(Dispatchers.IO) {
    val connection = URL(url).openConnection() as HttpsURLConnection
    try {
        connection.instanceFollowRedirects = false
        connection.connectTimeout = 15000
        connection.readTimeout = 90000
        connection.requestMethod = if (body == null) "GET" else "POST"
        headers.forEach { (name, value) -> connection.setRequestProperty(name, value) }
        if (body != null) {
            connection.doOutput = true
            connection.setRequestProperty("Content-Type", "application/json")
            connection.outputStream.use { it.write(body.toString().toByteArray()) }
        }
        val status = connection.responseCode
        if (status !in 200..299) throw ProviderError(status)
        val output = ByteArrayOutputStream()
        connection.inputStream.use { input ->
            val buffer = ByteArray(8192)
            var total = 0
            while (true) {
                val count = input.read(buffer)
                if (count < 0) break
                total += count
                require(total <= 4 * 1024 * 1024) { "Respuesta del proveedor supera 4 MiB" }
                output.write(buffer, 0, count)
            }
        }
        val raw = output.toString("UTF-8")
        try {
            Json.parseToJsonElement(raw)
        } catch (_: Exception) {
            throw IllegalArgumentException("Respuesta vacía o inválida del proveedor")
        }
    } catch (_: IOException) {
        throw IllegalArgumentException("Sin red o el proveedor no respondió")
    } finally {
        connection.disconnect()
    }
}

private fun JsonObject.array(name: String): JsonArray = this[name] as? JsonArray ?: JsonArray(emptyList())
private fun JsonObject.string(name: String): String = (this[name] as? JsonPrimitive)?.contentOrNull.orEmpty()
private fun JsonElement.obj(): JsonObject = this as? JsonObject ?: JsonObject(emptyMap())
private fun segment(value: String) = URLEncoder.encode(value, "UTF-8").replace("+", "%20")

internal class CloudScript(
    private val engine: ScriptEngine,
    private val settings: EngineSettings,
) : MotorGuionGenerativo {
    override val capabilities = Capabilities(true, false, true)
    private val id = engine.name
    private val key = settings.key(id).also { require(it.isNotBlank()) { "Configura la clave en Motores" } }
    private val model = settings.get(id, "model")
    private val base = when (engine) {
        ScriptEngine.OPENAI -> secureBase(settings.base())
        ScriptEngine.CLAUDE -> "https://api.anthropic.com/v1"
        ScriptEngine.GEMINI -> "https://generativelanguage.googleapis.com/v1beta"
        else -> error("Motor no compatible")
    }
    private val headers = when (engine) {
        ScriptEngine.OPENAI -> mapOf("Authorization" to ("Bearer " + key))
        ScriptEngine.CLAUDE -> mapOf("x-api-key" to key, "anthropic-version" to "2023-06-01")
        else -> mapOf("x-goog-api-key" to key)
    }

    suspend fun models(): List<String> {
        val root = request(base + "/models", headers).obj()
        return if (engine == ScriptEngine.GEMINI) {
            root.array("models").map { it.obj() }
                .filter { it.array("supportedGenerationMethods").any { m -> m.jsonPrimitive.content == "generateContent" } }
                .map { it.string("name").removePrefix("models/") }.filter { it.isNotBlank() }
        } else {
            root.array("data").map { it.obj().string("id") }.filter { it.isNotBlank() }
        }
    }

    override suspend fun generate(
        system: String, prompt: String, options: GenerationOptions,
    ): GenerationResponse = GenerationResponse(generateCloud(system, prompt))

    private suspend fun generateCloud(system: String, prompt: String): String {
        require(model.isNotBlank()) { "Selecciona o escribe un modelo en Motores" }
        fun messages(vararg items: Pair<String, String>) = buildJsonArray {
            items.forEach { (role, value) -> add(buildJsonObject { put("role", role); put("content", value) }) }
        }
        fun parts(value: String) = buildJsonArray { add(buildJsonObject { put("text", value) }) }
        return when (engine) {
            ScriptEngine.OPENAI -> {
                val body = buildJsonObject {
                    put("model", model)
                    put("messages", messages("system" to system, "user" to prompt))
                    putJsonObject("response_format") { put("type", "json_object") }
                }
                val response = try {
                    request(base + "/chat/completions", headers, body)
                } catch (e: ProviderError) {
                    if (e.status != 400) throw e
                    request(base + "/chat/completions", headers, JsonObject(body - "response_format"))
                }
                response.obj().array("choices").firstOrNull()?.obj()?.get("message")?.obj()
                    ?.string("content").orEmpty()
            }
            ScriptEngine.CLAUDE -> {
                val body = buildJsonObject {
                    put("model", model)
                    put("max_tokens", 4096)
                    put("system", system)
                    put("messages", messages("user" to prompt))
                }
                val response = request(base + "/messages", headers, body).obj()
                if (response.string("stop_reason") == "max_tokens") return ""
                response.array("content").map { it.obj() }.filter { it.string("type") == "text" }
                    .joinToString("") { it.string("text") }
            }
            ScriptEngine.GEMINI -> {
                val body = buildJsonObject {
                    putJsonObject("systemInstruction") { put("parts", parts(system)) }
                    putJsonArray("contents") {
                        add(buildJsonObject { put("role", "user"); put("parts", parts(prompt)) })
                    }
                    putJsonObject("generationConfig") { put("responseMimeType", "application/json") }
                }
                val response = request(
                    base + "/models/" + segment(model.removePrefix("models/")) + ":generateContent", headers, body
                )
                response.obj().array("candidates").firstOrNull()?.obj()?.get("content")?.obj()
                    ?.array("parts")?.joinToString("") { it.obj().string("text") }.orEmpty()
            }
            else -> error("Motor no compatible")
        }
    }
}

internal class ElevenVoice(private val settings: EngineSettings) : MotorVoz {
    override val capabilities = Capabilities(true, true, true)
    override val label = "ElevenLabs"
    private val base = "https://api.elevenlabs.io/v1"
    private val headers = mapOf("xi-api-key" to settings.key("ELEVEN").also {
        require(it.isNotBlank()) { "Configura la clave de ElevenLabs en Motores" }
    })
    private val selectedVoice = settings.get("ELEVEN", "voice")
    private val model = settings.get("ELEVEN", "model")

    suspend fun voices(): List<Pair<String, String>> = request(base + "/voices", headers).obj()
        .array("voices").map { it.obj().let { v -> v.string("voice_id") to v.string("name") } }
        .filter { it.first.isNotBlank() }

    suspend fun models(): List<Pair<String, String>> = request(base + "/models", headers).jsonArray
        .map { it.obj() }.filter { it["can_do_text_to_speech"]?.jsonPrimitive?.booleanOrNull == true }
        .map { it.string("model_id") to it.string("name") }.filter { it.first.isNotBlank() }

    override suspend fun synthesize(
        text: String, language: String, voice: String, speed: Double, steps: Int, threads: Int,
    ): Pcm {
        require(selectedVoice.isNotBlank() && model.isNotBlank()) { "Configura la voz y modelo de ElevenLabs" }
        val body = buildJsonObject { put("text", text); put("model_id", model) }
        val result = request(
            base + "/text-to-speech/" + segment(selectedVoice) + "/with-timestamps?output_format=pcm_24000",
            headers, body
        ).obj()
        val bytes = Base64.decode(result.string("audio_base64"), Base64.DEFAULT)
        require(bytes.isNotEmpty() && bytes.size % 2 == 0) { "Audio vacío o inválido" }
        val buffer = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        val samples = FloatArray(bytes.size / 2) { buffer.short / 32768f }
        val alignment = result["alignment"]?.obj() ?: throw IllegalArgumentException("Sin tiempos de voz")
        val words = CharacterAlignment.words(
            alignment.array("characters").map { it.jsonPrimitive.content },
            alignment.array("character_start_times_seconds").map { it.jsonPrimitive.double },
            alignment.array("character_end_times_seconds").map { it.jsonPrimitive.double },
        )
        require(words.isNotEmpty() && words.all { it.end <= samples.size / 24000.0 + 0.1 }) {
            "Tiempos de voz inválidos"
        }
        return Pcm(samples, 24000, words)
    }
}

