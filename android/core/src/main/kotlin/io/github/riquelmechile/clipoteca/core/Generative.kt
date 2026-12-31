package io.github.riquelmechile.clipoteca.core

import kotlinx.serialization.json.*
import kotlin.math.roundToInt

interface MotorGuionGenerativo {
    val capabilities: Capabilities
    val tareasCortas: Boolean get() = false
    suspend fun generate(system: String, prompt: String, options: GenerationOptions): GenerationResponse
    suspend fun generate(system: String, prompt: String): String =
        generate(system, prompt, GenerationOptions()).text

    suspend fun waitAfterBusy() { Thread.sleep(5000) }
}

object GenerativeScript {
    const val SYSTEM = "Devuelve JSON con scenes: arreglo de objetos title, say, es, en, zh, ru. " +
        "Título de 2 a 5 palabras, narración en español neutro de 12 a 28 palabras, sin emojis ni marcas. " +
        "es, en, zh y ru: 1 a 3 términos visuales concretos, en español, inglés, chino simplificado y ruso. " +
        "avoid opcional: arreglo de frases que no deben aparecer en el clip."

    fun count(seconds: Int): Int = (seconds / 7.0).roundToInt().coerceIn(3, AppVideo.MAX_SCENES)

    private fun words(text: String) = text.trim().split(Regex("\\s+")).filter { it.isNotBlank() }

    fun parse(text: String): List<Scene> = parseWithTerms(text).map { it.first }

    fun parseWithTerms(text: String): List<Pair<Scene, Map<String, List<String>>>> {
        val first = text.indexOf('[')
        val last = text.lastIndexOf(']')
        if (first < 0 || last <= first) return emptyList()
        val array = runCatching { Json.parseToJsonElement(text.substring(first, last + 1)).jsonArray }
            .getOrNull() ?: return emptyList()
        return array.mapNotNull { item ->
            runCatching {
                val obj = item.jsonObject
                fun string(key: String): String {
                    val value = obj.getValue(key).jsonPrimitive
                    require(value.isString)
                    return value.content
                }
                fun terms(key: String): List<String> = (obj[key] as? JsonArray).orEmpty().mapNotNull {
                    val value = it as? JsonPrimitive
                    value?.takeIf { v -> v.isString }?.content?.trim()
                        ?.takeIf { v -> SearchTerms.valid(v, key) }
                }.distinct().take(3)
                val title = words(string("title")).take(5).joinToString(" ").take(60).trim()
                val say = words(string("say")).take(28).joinToString(" ").take(400).trim()
                val es = terms("es")
                val en = terms("en")
                require(words(title).size >= 2 && words(say).size >= 12 && es.isNotEmpty() && en.isNotEmpty())
                val avoid = (obj["avoid"] as? JsonArray).orEmpty().mapNotNull {
                    (it as? JsonPrimitive)?.takeIf { value -> value.isString }?.content?.trim()
                        ?.takeIf { value -> value.isNotBlank() && value.length <= 80 }
                }.distinct().take(12)
                Scene("pending", "fact", title, say, query = Query(es, en), prompt = title, avoid = avoid) to
                    SearchTerms.expand(mapOf("es" to es, "en" to en, "zh" to terms("zh"), "ru" to terms("ru")))
            }.getOrNull()
        }
    }

    suspend fun create(
        motor: MotorGuionGenerativo,
        topic: String,
        seconds: Int,
        aspect: String,
        diagnostic: ChainDiagnostic = ChainDiagnostic(),
        stepProgress: (Int, Int, String) -> Unit = { _, _, _ -> },
        progress: (Int, Int, Int) -> Unit,
    ): Script {
        require(topic.isNotBlank() && topic.length <= 1000) { "Escribe un tema de hasta 1000 caracteres" }
        if (motor.tareasCortas) {
            return ChainedScript.create(motor, topic, seconds, aspect, diagnostic, stepProgress)
        }
        diagnostic.searchTerms.clear()
        val total = count(seconds)
        val scenes = mutableListOf<Scene>()
        while (scenes.size < total) {
            val size = minOf(6, total - scenes.size)
            progress(scenes.size + 1, scenes.size + size, total)
            val prompt = "Tema: " + topic + "\nIdioma: español. Escenas " + (scenes.size + 1) +
                " a " + (scenes.size + size) + " de " + total +
                ". No repitas títulos: " + scenes.joinToString(", ") { it.title } +
                ". Genera exactamente " + size + " escenas."
            fun fresh(response: String) = parseWithTerms(response).distinctBy { it.first.title.lowercase() }
                .filter { (scene, _) -> scenes.none { it.title.equals(scene.title, ignoreCase = true) } }.take(size)
            var batch = fresh(motor.generate(SYSTEM, prompt))
            if (batch.isEmpty()) batch = fresh(motor.generate(SYSTEM, prompt))
            require(batch.isNotEmpty()) { "Respuesta vacía o inválida; vuelve a intentar" }
            scenes += batch.mapIndexed { i, (scene, terms) ->
                val id = "ia-" + (scenes.size + i + 1)
                diagnostic.searchTerms[id] = terms
                scene.copy(id = id)
            }
        }
        return Script(topic.take(120), aspect, AppVideo.position(scenes)).validateApp()
    }
}

object CharacterAlignment {
    fun words(characters: List<String>, starts: List<Double>, ends: List<Double>): List<Word> {
        require(characters.size == starts.size && starts.size == ends.size) { "Tiempos de voz inválidos" }
        val result = mutableListOf<Word>()
        val word = StringBuilder()
        var start = 0.0
        var end = 0.0
        fun flush() {
            if (word.isNotEmpty()) {
                result += Word(word.toString(), start, end)
                word.clear()
            }
        }
        characters.forEachIndexed { i, character ->
            require(starts[i].isFinite() && ends[i].isFinite() && starts[i] >= 0 && ends[i] >= starts[i])
            if (character.isBlank()) {
                flush()
            } else {
                if (word.isEmpty()) start = starts[i]
                word.append(character)
                end = ends[i]
            }
        }
        flush()
        return result
    }
}

