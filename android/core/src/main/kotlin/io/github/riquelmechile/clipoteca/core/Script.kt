package io.github.riquelmechile.clipoteca.core

import kotlinx.serialization.Serializable
import kotlinx.serialization.SerialName
import kotlinx.serialization.json.Json

@Serializable data class Music(val mood: String = "upbeat", val bpm: Int = 120)
@Serializable data class Voice(val voice: String = "F1", val speed: Double = 1.2, val lexicon: Map<String,String> = emptyMap())
@Serializable data class Related(val es: List<String> = emptyList(), val en: List<String> = emptyList())
@Serializable data class Query(val es: List<String>, val en: List<String>, val related: Related? = null)
@Serializable data class Media(val ref: String, val motion: String = "auto", val framing: String = "cover", val start: Double? = null, val end: Double? = null)
@Serializable data class Scene(
    val id: String, val type: String, val title: String, val say: String,
    val sub: String = "", val caption: String? = null, val query: Query? = null,
    val prompt: String? = null, val avoid: List<String> = emptyList(),
    val media: Media? = null, @SerialName("on_error") val onError: String = "fail"
)
@Serializable data class Script(
    val title: String, val aspect: String, val scenes: List<Scene>,
    val language: String = "es", val music: Music = Music(), val voice: Voice = Voice()
) {
    fun validate(): Script = validateFor(3..12)

    fun validateApp(): Script = validateFor(1..AppVideo.MAX_SCENES)

    private fun validateFor(count: IntRange): Script {
        require(title.length in 1..120 && aspect in listOf("9:16", "16:9", "1:1") && language == "es") {
            "Título, formato o idioma inválido"
        }
        require(scenes.size in count && scenes.map { it.id }.distinct().size == scenes.size) {
            "Cantidad de escenas fuera de ${count.first} a ${count.last}, o identificadores repetidos"
        }
        require(music.bpm in 60..180 && music.mood in listOf("upbeat","chill","epic"))
        require(voice.voice.matches(Regex("[MF][1-5]")) && voice.speed in 0.8..1.5)
        scenes.forEachIndexed { index, s ->
            try {
            require(s.id.matches(Regex("[a-zA-Z0-9_-]{1,64}")) && s.type in listOf("intro","fact","outro"))
            require(s.title.length <= 60 && s.say.length in 1..400 && s.sub.length <= 80)
            require(s.caption == null || s.caption.length in 1..400)
            require(s.onError in listOf("fail","search"))
            if (s.media == null || s.onError == "search") require(s.query != null && !s.prompt.isNullOrEmpty())
            s.query?.let { require(it.es.size in 1..4 && it.en.size in 1..6 && (it.es + it.en).all { q -> q.length in 1..80 }) }
            s.media?.let { require(it.motion in Motion.modes && it.framing in listOf("cover","contain")) }
            } catch (e: IllegalArgumentException) {
                throw IllegalArgumentException(
                    "Escena ${index + 1}: revisa identificador, narración, texto, consulta y medio",
                    e
                )
            }
        }
        return this
    }
    companion object {
        fun parse(text: String) = Json.decodeFromString<Script>(text).validate()
        fun parseApp(text: String) = Json.decodeFromString<Script>(text).validateApp()
    }
}
data class Capabilities(val necesitaRed: Boolean, val entregaTiemposPorPalabra: Boolean, val tieneCosto: Boolean)
interface MotorGuion { val capabilities: Capabilities; fun script(): Script }
data class Pcm(val samples: FloatArray, val rate: Int, val words: List<Word> = emptyList()) { init { require(rate > 0) }; val seconds get() = samples.size.toDouble() / rate }
interface MotorVoz {
    val capabilities: Capabilities
    val label: String
    suspend fun synthesize(text: String, language: String, voice: String, speed: Double, steps: Int, threads: Int): Pcm
}
interface FuenteClips { val capabilities: Capabilities; suspend fun resolve(query: String): String }
class FixedScript(private val value: Script) : MotorGuion {
    override val capabilities = Capabilities(false,false,false)
    override fun script() = value
}
class SilenceVoice : MotorVoz {
    override val capabilities = Capabilities(false,false,false)
    override val label = "Silencio (sin TTS)"
    override suspend fun synthesize(text: String, language: String, voice: String, speed: Double, steps: Int, threads: Int): Pcm {
        require(speed > 0)
        return Pcm(FloatArray(((text.trim().split(Regex("\\s+")).size / (2.5 * speed)).coerceAtLeast(0.3) * 48000).toInt()),48000)
    }
}
