package io.github.riquelmechile.clipoteca

import android.net.Uri
import android.content.Context
import kotlinx.serialization.json.*
import java.util.UUID
import io.github.riquelmechile.clipoteca.core.*
import kotlinx.coroutines.flow.MutableStateFlow

enum class Source(val label: String) {
    BIBLIOTECA("Biblioteca"), VIDEO("Video propio"), FOTO("Foto")
}

data class DraftSettings(
    val title: String = "Paisajes de Chile",
    val aspect: String = "9:16",
    val music: Music = Music(),
    val voice: Voice = Voice(),
    val scriptEngine: String = "Sin IA",
    val musicEnabled: Boolean = true,
    val musicVolume: Double = 0.55,
    val musicKind: String = "compuesta",
    val musicGenre: String = "",
    val musicSeed: Int = 0,
    val titleStyle: String = "animado",
) {
    val effectiveGenre get() = musicGenre.ifBlank { if (music.mood == "chill") "lofi" else music.mood }
}
data class Input(val scene: Scene, val source: Source=Source.BIBLIOTECA, val uri:Uri?=null,
                 val start:String="0", val motion:String="auto", val framing:String="cover", val search:String="", val excluded: Set<String> = emptySet(),
                 val searchTerms: Map<String, List<String>> = emptyMap(),
                  val generatedPrompt: String? = null, val generatedSeed: Long? = null)
data class Request(
    val inputs: List<Input>,
    val allowSilence: Boolean = false,
    val benchmark: Boolean = false,
    val settings: DraftSettings = DraftSettings(),
    val voiceEngine: String = "LOCAL",
    val replaceScene: String? = null,
) {
    fun rawScript(): Script = Script(
        settings.title, settings.aspect, AppVideo.position(inputs.map { it.scene }),
        music = settings.music, voice = settings.voice
    )

    fun script(): Script = rawScript().validateApp()
    fun effectiveSeed(): Int = (listOf(settings.title) + inputs.map { it.scene.say }).hashCode() + settings.musicSeed
}
data class VoiceTiming(
    val line: String,
    val synthesisSeconds: Double,
    val audioSeconds: Double,
    val rtf: Double,
    val steps: Int,
    val threads: Int,
    val thermalStart: Int? = null,
    val thermalEnd: Int? = null,
    val loadSeconds: Double? = null
)
data class VoiceBenchmark(val rows: List<VoiceTiming>, val thermalStart: Int?, val thermalEnd: Int?)
data class Measurement(val seconds:Map<String,Double>,val model:String,val android:String,val ramBytes:Long,
                       val thermalStart:Int?,val thermalEnd:Int?,val bytes:Long,val voice:String,
                       val lufs: Double?, val peakDb: Double?, val voiceTimings: List<VoiceTiming> = emptyList(),
                       val aspect: String = "9:16", val sceneCount: Int = 0, val duration: Double = 0.0,
                       val reusedScenes: Int = 0, val thermalStages: Map<String, Int> = emptyMap(),
                       val scriptEngine: String = "Sin IA",
                       val credits: List<ClipCredit> = emptyList(),
                       val scenes: List<SceneResult> = emptyList(),
                       val warnings: List<String> = emptyList(),
                       val description: String = "",
                       val musicEnabled: Boolean = true, val musicMood: String = "upbeat",
                       val musicBpm: Int = 120, val musicVolume: Double = 0.55,
                       val musicKind: String = "simple", val musicGenre: String = "", val musicSeed: Int = 0,
                       val musicKey: String = "", val musicMode: String = "", val musicTempo: String = "",
                       val voiceGainDb: Double = 0.0, val voiceSynthesized: Int = 0,
                       val voiceCacheHits: Int = 0, val voiceTrimmedSeconds: Double = 0.0,
                       val quality: List<QualityGate> = emptyList(),
                       val alignedLines: Int = 0, val weightedLines: Int = 0, val retriedLines: Int = 0,
                       val singlePassClips: Int = 0, val singlePassFallbacks: Int = 0)
data class RenderState(val stage:String="", val running:Boolean=false,val progress:Float=0f,
                       val error:String?=null,val movie:Uri?=null,val measurement: Measurement? = null, val benchmark: VoiceBenchmark? = null)
object RenderStore {
    val state=MutableStateFlow(RenderState())
    var pending:Request?=null
    internal var lastRequest: Request? = null
    val settings = MutableStateFlow(DraftSettings())
    var draftError: String? = null
        private set
    private var initialized = false

    fun initialize(context: Context) {
        if (initialized) return
        initialized = true
        val text = context.getSharedPreferences("draft", Context.MODE_PRIVATE).getString("json", null) ?: return
        try {
            val root = Json.parseToJsonElement(text).jsonObject
            val script = Json.decodeFromJsonElement(Script.serializer(), root.getValue("script"))
            val local = root.getValue("local").jsonArray
            require(script.scenes.size in 1..AppVideo.MAX_SCENES && local.size == script.scenes.size)
            settings.value = DraftSettings(script.title, script.aspect, script.music, script.voice,
                root["script_engine"]?.jsonPrimitive?.contentOrNull?.takeIf { value ->
                    ScriptEngine.entries.any { it.label == value }
                } ?: "Sin IA",
                root["music_enabled"]?.jsonPrimitive?.booleanOrNull ?: true,
                root["music_volume"]?.jsonPrimitive?.doubleOrNull?.takeIf { it in listOf(0.35, 0.55, 0.8) }
                    ?: 0.55,
                root["music_kind"]?.jsonPrimitive?.contentOrNull?.takeIf { it in listOf("simple", "compuesta") }
                    ?: "compuesta",
                root["music_genre"]?.jsonPrimitive?.contentOrNull?.takeIf { it == "ambient" } ?: "",
                root["music_seed"]?.jsonPrimitive?.intOrNull ?: 0,
                root["title_style"]?.jsonPrimitive?.contentOrNull?.takeIf { it in listOf("animado", "fijo") }
                    ?: "animado")
            inputs.value = script.scenes.mapIndexed { i, scene ->
                val data = local[i].jsonObject
                val source = Source.valueOf(data.getValue("source").jsonPrimitive.content)
                val uri = data["uri"]?.jsonPrimitive?.contentOrNull?.let(Uri::parse)
                Input(scene, source, uri, data.getValue("start").jsonPrimitive.content,
                    data.getValue("motion").jsonPrimitive.content,
                    data.getValue("framing").jsonPrimitive.content,
                    data.getValue("search").jsonPrimitive.content,
                    (data["excluded"] as? JsonArray).orEmpty().mapNotNull {
                        (it as? JsonPrimitive)?.contentOrNull
                    }.toSet(), (data["search_terms"] as? JsonObject)?.mapValues { (_, value) ->
                        (value as? JsonArray).orEmpty().mapNotNull { (it as? JsonPrimitive)?.contentOrNull }
                    }.orEmpty(), data["generated_prompt"]?.jsonPrimitive?.contentOrNull,
                    data["generated_seed"]?.jsonPrimitive?.longOrNull)
            }
        } catch (_: Exception) {
            draftError = "No se pudo recuperar el borrador anterior"
        }
    }

    fun save(context: Context) {
        val request = Request(inputs.value, settings = settings.value)
        val data = buildJsonObject {
            put("script", Json.encodeToJsonElement(Script.serializer(), request.rawScript()))
            put("script_engine", settings.value.scriptEngine)
            put("music_enabled", settings.value.musicEnabled)
            put("music_volume", settings.value.musicVolume)
            put("music_kind", settings.value.musicKind)
            put("music_genre", settings.value.musicGenre)
            put("music_seed", settings.value.musicSeed)
            put("title_style", settings.value.titleStyle)
            putJsonArray("local") {
                request.inputs.forEach { input ->
                    add(buildJsonObject {
                        put("source", input.source.name)
                        input.generatedPrompt?.let { put("generated_prompt", it) }
                        input.generatedSeed?.let { put("generated_seed", it) }
                        put("uri", input.uri?.toString()?.let { JsonPrimitive(it) } ?: JsonNull)
                        put("start", input.start)
                        put("motion", input.motion)
                        put("framing", input.framing)
                        put("search", input.search)
                        putJsonObject("search_terms") {
                            input.searchTerms.forEach { (lang, terms) ->
                                putJsonArray(lang) { terms.forEach { add(JsonPrimitive(it)) } }
                            }
                        }
                        putJsonArray("excluded") { input.excluded.sorted().forEach { add(JsonPrimitive(it)) } }
                    })
                }
            }
        }
        context.getSharedPreferences("draft", Context.MODE_PRIVATE).edit().putString("json", data.toString()).apply()
    }

    fun newInput(): Input = Input(
        Scene(UUID.randomUUID().toString(), "fact", "", "", query = Query(listOf("paisaje"), listOf("landscape")),
            prompt = "Paisaje"),
        search = "paisaje"
    )

    fun importScript(script: Script, searchTerms: Map<String, Map<String, List<String>>> = emptyMap()) {
        settings.value = DraftSettings(script.title, script.aspect, script.music, script.voice)
        inputs.value = script.scenes.map { scene ->
            Input(scene, search = scene.query?.es?.firstOrNull() ?: scene.media?.ref ?: scene.title,
                motion = scene.media?.motion ?: "auto", framing = scene.media?.framing ?: "cover",
                searchTerms = searchTerms[scene.id].orEmpty())
        }
    }
    val inputs=MutableStateFlow(listOf(
        Input(Scene("valparaiso","intro","Valparaíso","Valparaíso se extiende entre cerros y el mar.",query=Query(listOf("Valparaíso puerto"),listOf("Valparaiso Chile port")),prompt="Puerto"),search="Valparaíso"),
        Input(Scene("atacama","fact","Atacama","El desierto de Atacama tiene paisajes de sal y roca.",query=Query(listOf("Atacama salar"),listOf("Atacama salt flats")),prompt="Desierto"),search="Atacama"),
        Input(Scene("paine","outro","Torres del Paine","Al sur, las Torres del Paine dominan el paisaje.",query=Query(listOf("Torres del Paine"),listOf("Patagonia mountains")),prompt="Montañas"),search="Torres del Paine")
    ))
}
