package io.github.riquelmechile.clipoteca.core

import kotlin.coroutines.cancellation.CancellationException

data class GenerationOptions(
    val maxOutputTokens: Int = 256,
    val temperature: Float = 0.4f,
    val timeoutMs: Long = 60000L,
)

data class GenerationResponse(val text: String, val finishReason: String? = null)
class GenerationBusy(message: String, cause: Throwable? = null) : IllegalArgumentException(message, cause)

data class ChainEntry(
    val step: String, val scene: Int, val attempt: Int, val elapsedMs: Long,
    val inputChars: Int, val outputChars: Int, val finishReason: String?,
    val result: String, val raw: String,
) {
    override fun toString(): String = "$step | escena $scene | intento $attempt | $elapsedMs ms | " +
        "entrada $inputChars | salida $outputChars | fin " + (finishReason ?: "-") + " | $result | $raw"
}

class ChainDiagnostic(private val changed: () -> Unit = {}) {
    private val log = mutableListOf<ChainEntry>()
    val entries: List<ChainEntry> get() = log.toList()
    var calls = 0
        private set
    val searchTerms = mutableMapOf<String, Map<String, List<String>>>()
    var anchor: Map<String, String> = emptyMap()
        internal set
    var achieved = 0
        internal set
    var warning: String? = null
        internal set
    private var started = System.nanoTime()
    private var ended: Long? = null
    val elapsedMs: Long get() = ((ended ?: System.nanoTime()) - started) / 1_000_000

    internal fun start() {
        log.clear()
        searchTerms.clear()
        anchor = emptyMap()
        calls = 0
        achieved = 0
        warning = null
        started = System.nanoTime()
        ended = null
        changed()
    }

    internal fun finish() {
        ended = System.nanoTime()
        changed()
    }

    internal fun add(entry: ChainEntry) {
        calls++
        log += entry
        if (log.size > 120) log.removeAt(0)
        changed()
    }
}

object ChainedScript {
    const val SYSTEM = "Eres guionista de videos cortos. Escribes en español neutro. " +
        "Respondes solo con lo pedido, sin explicaciones, sin comillas y sin formato."

    private const val OUTLINE = """
## Tarea
{task}

## Reglas
- Exactamente {n} líneas, una idea por línea.
- Cada idea tiene de 3 a 6 palabras.
- Cada idea trata un aspecto distinto: no empieces dos ideas con la misma palabra.
- Sin numeración, sin guiones y sin punto final.

## Ejemplo
Tema: el café
Origen del café en Etiopía
Los primeros cafetales árabes
Llegada del café a Europa
El café en la vida diaria

## Ya cubierto
<ya_cubierto>
{covered}
</ya_cubierto>

## Tema
<tema>
{topic}
</tema>
"""
    private const val NARRATION = """
## Tarea
Escribe lo que dice el narrador en una escena de un video.

## Reglas
- Una sola oración de 14 a 24 palabras.
- Un dato concreto sobre la idea de la escena, sin saludar y sin repetir la narración anterior.
- Sin comillas, sin emojis y sin título.

## Ejemplo
Idea: Llegada del café a Europa
En el siglo diecisiete los comerciantes venecianos llevaron el café a Europa y pronto abrieron las primeras cafeterías.

## Tema
<tema>
{topic}
</tema>

## Narración anterior
<anterior>
{previous}
</anterior>

## Idea de esta escena
<idea>
{idea}
</idea>
"""
    private const val ANCHOR = """
## Tarea
Di de qué trata el tema con su palabra principal, la que se escribiría para buscar videos de eso.
## Reglas
- Cuatro líneas: es:, en:, zh: y ru:; UNA cosa de una o dos palabras por idioma, la misma en los cuatro.
- Es la cosa que el tema nombra, traducida; no otra que la acompañe o se le parezca.
## Ejemplo
Tema: el café en Colombia
es: café
en: coffee
zh: 咖啡
ru: кофе
## Tema
<tema>
{topic}
</tema>
"""
    private const val ANCHOR_WORDS = """
## Tarea
Di de qué trata el tema con su palabra principal, la que se escribiría para buscar videos de eso.
## Reglas
- Cuatro líneas: es:, en:, zh: y ru:; UNA cosa de una o dos palabras por idioma, la misma en los cuatro.
- Tiene que ser una de estas palabras del tema, traducida a cada idioma: {words}.
## Ejemplo
Tema: el café en Colombia
es: café
en: coffee
zh: 咖啡
ru: кофе
## Tema
<tema>
{topic}
</tema>
"""
    private const val IMAGES = """
## Tarea
Elige qué se ve en pantalla mientras el narrador dice la frase.

## Reglas
- Responde con cuatro líneas: es:, en:, zh: y ru:.
- En cada línea, las mismas 2 cosas concretas que se puedan filmar, de una a tres palabras, separadas por coma.
- Usa español, inglés, chino simplificado y ruso respectivamente.
- Cada cosa debe poder verse y tener relación con el tema; si sola no lo muestra, nómbrala junto al tema.

## Ejemplo
Tema: el café
Frase: En el siglo diecisiete los comerciantes venecianos llevaron el café a Europa.
es: sacos de café, barco mercante
en: coffee sacks, merchant ship
zh: 咖啡袋, 商船
ru: мешки кофе, торговое судно

## Tema
<tema>
{topic}
</tema>

## Frase
<frase>
{say}
</frase>
"""
    private const val CONDENSE = """
## Tarea
Resume el tema en una frase de hasta 25 palabras. Conserva nombres propios y fechas.

## Tema
<tema>
{topic}
</tema>
"""
    private val examples = setOf(
        "origen del café en etiopía", "los primeros cafetales árabes",
        "llegada del café a europa", "el café en la vida diaria", "el café",
    )
    private val narrationExample = "En el siglo diecisiete los comerciantes venecianos llevaron el café " +
        "a Europa y pronto abrieron las primeras cafeterías."
    private val stopWords = setOf(
        "el", "la", "los", "las", "un", "una", "unos", "unas", "de", "del", "a", "al", "en", "por",
        "para", "con", "sin", "y", "e", "o", "u", "que", "se", "su", "sus", "es", "como", "sobre",
        "the", "and", "for", "with", "from", "about",
    )
    private fun words(value: String) = value.split(Regex("\\s+")).filter { it.isNotBlank() }

    fun cleanLines(raw: String): List<String> = raw.lineSequence()
        .filterNot { it.trim().startsWith("\u0060\u0060\u0060") || it.trim().startsWith("~~~") }
        .map { line ->
            line.replace(Regex("[\"'«»“”‘’„‟‹›*]"), "").trim()
                .replace(Regex("^(?:(?:\\d+[.)]|[\\-•–—])\\s*)+"), "")
                .replace(Regex("^(?:narración|narracion|idea|respuesta|tema|frase|descripción)\\s*:\\s*",
                    RegexOption.IGNORE_CASE), "")
                .replace(Regex("\\s+"), " ").trim()
        }.filter { it.isNotEmpty() }.toList()

    fun cleanDescription(raw: String): String =
        words(cleanLines(raw).joinToString(" ")).take(30).joinToString(" ")

    private fun normalize(value: String) = value.trim().trimEnd('.', '!', '?').lowercase()

    /** The words that carry what an idea is about, folded and without plural endings. */
    private fun contentWords(text: String): List<String> = Regex("[\\p{L}\\p{M}]+")
        .findAll(SearchTerms.normalize(text)).map { it.value }
        .filter { it.length > 2 && it !in stopWords }
        .map { word ->
            when {
                word.length > 4 && word.endsWith("es") -> word.dropLast(2)
                word.length > 3 && word.endsWith("s") -> word.dropLast(1)
                else -> word
            }
        }.toList()

    /** The words of [topic] as typed that say what it is about, to show them to the model. */
    private fun topicWords(topic: String): List<String> = Regex("[\\p{L}\\p{M}]+").findAll(topic)
        .map { it.value }
        .filter { word -> SearchTerms.normalize(word).let { it.length > 2 && it !in stopWords } }
        .distinctBy(SearchTerms::normalize).take(6).toList()

    private val han = Regex("[\u3400-\u9fff]")

    /**
     * Whether [anchor], the topic said in several languages, names the [topic] itself and not
     * something that goes with it: in one of the languages it shares a word with the topic. Asked
     * for something to film about «el cigarro tabaco», a small model answered «humo», and the search
     * for «factories smoke» brought factory chimneys. Chinese has no spaces between words, so there
     * the answer has to appear inside the topic. A topic with no word to compare passes.
     */
    fun namesTopic(anchor: Collection<String>, topic: String): Boolean {
        val named = contentWords(topic).toSet()
        if (named.isEmpty()) return true
        val whole = SearchTerms.normalize(topic)
        return anchor.any { value ->
            val key = SearchTerms.normalize(value)
            if (han.containsMatchIn(key)) key in whole else contentWords(value).any { it in named }
        }
    }

    /**
     * Whether [idea] says again what one of [earlier] already covers: it opens with the same word, or
     * at least two thirds of the words of the shorter one are shared. A small model asked for nine
     * ideas opens several of them with the same noun. Words of the [topic] do not count, because
     * distinct ideas about a topic are bound to name it.
     */
    fun repeats(idea: String, earlier: List<String>, topic: String): Boolean {
        val named = contentWords(topic).toSet()
        val words = contentWords(idea).filterNot { it in named }
        if (words.isEmpty()) return false
        return earlier.any { other ->
            val seen = contentWords(other).filterNot { it in named }
            if (seen.isEmpty()) return@any false
            if (words.first() == seen.first()) return@any true
            val shared = words.toSet().intersect(seen.toSet()).size
            val smaller = minOf(words.toSet().size, seen.toSet().size)
            smaller >= 2 && shared * 3 >= smaller * 2
        }
    }
    private fun fill(template: String, vararg data: Pair<String, String>): String {
        val values = data.toMap()
        // Android's regex engine rejects an unescaped closing brace that the desktop JVM accepts.
        return Regex("\\{(\\w+)\\}").replace(template.trim()) { values[it.groupValues[1]].orEmpty() }
    }

    /**
     * Which of the [earlier] narrations [narration] tells again, or -1: three of its content words in
     * a row are the same, or six in ten of the words of the shorter one. A small model writing the
     * fourth scene of «cigarro tabaco» repeated the first one almost word for word («El humo se
     * elevaba lentamente, llevando consigo el aroma…»), and both scenes searched the same pictures.
     */
    fun retold(narration: String, earlier: List<String>): Int {
        val words = contentWords(narration)
        if (words.size < 4) return -1
        return earlier.indexOfFirst { other ->
            val seen = contentWords(other)
            if (seen.size < 4) return@indexOfFirst false
            val shared = words.toSet().intersect(seen.toSet()).size
            shared * 10 >= minOf(words.toSet().size, seen.toSet().size) * 6 || commonRun(words, seen) >= 3
        }
    }

    /** Length of the longest stretch of words that [a] and [b] have in the same order, side by side. */
    private fun commonRun(a: List<String>, b: List<String>): Int {
        var best = 0
        var row = IntArray(b.size + 1)
        for (x in a) {
            val next = IntArray(b.size + 1)
            for (j in b.indices) if (x == b[j]) {
                next[j + 1] = row[j] + 1
                if (next[j + 1] > best) best = next[j + 1]
            }
            row = next
        }
        return best
    }

    private fun narration(raw: String, previous: String): String? {
        var value = cleanLines(raw).joinToString(" ")
        if (words(value).size > 28) {
            val end = value.indices.lastOrNull { value[it] == '.' && words(value.take(it + 1)).size <= 28 }
            if (end != null) value = value.take(end + 1)
        }
        return value.takeIf {
            words(it).size in 8..32 && it.length <= 400 &&
                normalize(it) != normalize(previous) && normalize(it) != normalize(narrationExample)
        }
    }

    private fun terms(raw: String, language: String): List<String> =
        cleanLines(raw).filter { it.substringBefore(':').trim().equals(language, true) }
            .flatMap { it.substringAfter(':').split(',') }.map { it.trim() }
            .filter { SearchTerms.valid(it, language) }
            .distinctBy { it.lowercase() }.take(3)

    private fun fallback(idea: String): List<String> {
        val all = Regex("[\\p{L}\\p{M}]+").findAll(idea).map { it.value }.toList()
        return all.filterNot { it.lowercase() in stopWords }.distinctBy { it.lowercase() }
            .sortedByDescending { it.length }.take(2).ifEmpty { all.take(2) }
            .ifEmpty { listOf("tema") }.map { it.take(40) }
    }

    suspend fun create(
        motor: MotorGuionGenerativo, original: String, seconds: Int, aspect: String,
        diagnostic: ChainDiagnostic, progress: (Int, Int, String) -> Unit,
    ): Script {
        diagnostic.start()
        val target = GenerativeScript.count(seconds)
        val groups = (target + 7) / 8
        val total = groups + 1 + 3 * target + if (original.length > 200) 1 else 0
        var step = 0
        var topic = original
        val ideas = mutableListOf<String>()
        val scenes = mutableListOf<Scene>()
        var currentScene = 0

        fun next(label: String) {
            step++
            progress(step, total, label)
        }

        suspend fun <T> call(
            label: String, scene: Int, attempt: Int, prompt: String, tokens: Int, temperature: Float,
            validate: (String) -> Pair<T, String>,
        ): T {
            var busyRetry = false
            while (true) {
                val options = GenerationOptions(tokens, temperature, if (diagnostic.calls == 0) 60000 else 30000)
                val start = System.nanoTime()
                val number = (attempt - 1) * 2 + if (busyRetry) 2 else 1
                var response: GenerationResponse? = null
                fun record(result: String) {
                    val raw = response?.text.orEmpty()
                    diagnostic.add(ChainEntry(
                        label, scene, number, (System.nanoTime() - start) / 1_000_000,
                        SYSTEM.length + prompt.length, raw.length, response?.finishReason,
                        result, raw.replace(Regex("\\s+"), " ").take(160),
                    ))
                }
                try {
                    response = motor.generate(SYSTEM, prompt, options)
                    val (value, result) = validate(response.text)
                    record(result)
                    return value
                } catch (e: CancellationException) {
                    record("excepción: " + e.javaClass.simpleName + ": " + e.message.orEmpty())
                    throw e
                } catch (e: Exception) {
                    record("excepción: " + e.javaClass.simpleName + ": " + e.message.orEmpty())
                    if (label == "ancla" || e !is GenerationBusy || busyRetry) throw e
                    busyRetry = true
                    motor.waitAfterBusy()
                }
            }
        }

        fun result(): Script = Script(
            original.take(120), aspect, AppVideo.position(scenes),
        ).validateApp()

        try {
            if (original.length > 200) {
                next("condensar tema")
                topic = try {
                    call("condensar", 0, 1, fill(CONDENSE, "topic" to original), 64, 0.2f) { raw ->
                        val value = cleanLines(raw).joinToString(" ").takeIf { words(it).size in 1..25 }
                        value to if (value != null) "aceptada" else "rechazada: resumen inválido"
                    } ?: original.take(200)
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    original.take(200)
                }
            }
            repeat(groups) { group ->
                next("temario " + (group + 1))
                val goal = minOf(target, (group + 1) * 8)
                // A third attempt, because ideas that repeat an earlier one are now left out.
                for (attempt in 1..3) {
                    val missing = minOf(8, goal - ideas.size)
                    if (missing <= 0) break
                    val first = ideas.isEmpty()
                    val task = if (first) {
                        "Divide el tema en $missing ideas para las escenas de un video, en orden. " +
                            "La primera presenta el tema."
                    } else {
                        "Agrega $missing ideas nuevas para las escenas de un video, " +
                            "que sigan a las ya cubiertas sin repetirlas."
                    } + if (group == groups - 1) " La última lo cierra." else ""
                    val prompt = fill(
                        OUTLINE, "task" to task, "n" to missing.toString(),
                        "covered" to ideas.joinToString("\n").ifEmpty { "nada" }, "topic" to topic,
                    )
                    val added = call("temario", 0, attempt, prompt, 160, 0.6f) { raw ->
                        val valid = cleanLines(raw).map { it.trimEnd('.') }
                            .filter { words(it).size in 2..8 && it.length <= 60 && normalize(it) !in examples }
                            .distinctBy { normalize(it) }
                            .filter { line -> ideas.none { normalize(it) == normalize(line) } }
                            .fold(emptyList<String>()) { kept, line ->
                                if (repeats(line, ideas + kept, topic)) kept else kept + line
                            }.take(missing)
                        valid to if (valid.size == missing) "aceptada"
                        else "rechazada parcialmente: " + valid.size + " de $missing ideas"
                    }
                    ideas += added
                }
            }
            require(ideas.size >= 3) {
                "Gemini Nano no logró dividir el tema; prueba con un tema más concreto"
            }
            next("ancla")
            val languages = listOf("es", "en", "zh", "ru")
            val coffee = listOf("cafe", "coffee", "咖啡", "кофе").any { it in SearchTerms.normalize(topic) }
            val anchorExample = listOf("café", "coffee", "咖啡", "кофе")
            val imageExample = listOf("sacos de café", "barco mercante", "coffee sacks", "merchant ship",
                "咖啡袋", "商船", "мешки кофе", "торговое судно")
            fun anchorOf(raw: String): Map<String, String> = languages.mapIndexedNotNull { i, lang ->
                // A model that names two things still gave a usable first one.
                val value = terms(raw, lang).firstOrNull()
                value?.takeIf { words(it).size <= 2 &&
                    (coffee || SearchTerms.normalize(it) != SearchTerms.normalize(anchorExample[i])) }
                    ?.let { lang to it }
            }.toMap()
            fun said(values: Map<String, String>) = values.entries.joinToString(", ") { "${it.key}: ${it.value}" }
            diagnostic.anchor = try {
                val first = call("ancla", 0, 1, fill(ANCHOR, "topic" to topic), 48, 0.2f) { raw ->
                    val values = anchorOf(raw)
                    values to when {
                        values.isEmpty() -> "rechazada: ancla inválida"
                        namesTopic(values.values, topic) -> "aceptada: " + said(values)
                        else -> "no nombra el tema: " + said(values)
                    }
                }
                if (first.isEmpty() || namesTopic(first.values, topic)) first else {
                    // The answer goes with the topic without naming it: asked once more with the words of
                    // the topic spelled out. Without a better answer the first one stays.
                    val second = try {
                        call("ancla", 0, 2, fill(ANCHOR_WORDS, "topic" to topic,
                            "words" to topicWords(topic).joinToString(", ")), 48, 0.2f) { raw ->
                            val values = anchorOf(raw)
                            values to when {
                                values.isEmpty() -> "rechazada: ancla inválida; queda la anterior"
                                namesTopic(values.values, topic) -> "aceptada: " + said(values)
                                else -> "tampoco nombra el tema; queda la anterior: " + said(values)
                            }
                        }
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Exception) {
                        emptyMap()
                    }
                    if (second.isNotEmpty() && namesTopic(second.values, topic)) second else first
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                emptyMap()
            }
            var previous = ""
            // What each accepted scene says, with its number, to catch a scene that tells one again.
            val told = mutableListOf<Pair<Int, String>>()
            for ((index, idea) in ideas.withIndex()) {
                currentScene = index + 1
                next("narración de la escena $currentScene")
                var say: String? = null
                // A first answer that tells an earlier scene again is asked once more, showing the
                // model that scene as what not to repeat. It is kept in case the second is unusable.
                var spare: String? = null
                var avoid: String? = null
                for (attempt in 1..2) {
                    say = call("narración", currentScene, attempt, fill(
                        NARRATION, "topic" to topic, "idea" to idea,
                        "previous" to (avoid ?: previous).ifEmpty { "ninguna: esta escena abre el video" },
                    ), 96, 0.6f) { raw ->
                        val valid = narration(raw, avoid ?: previous)
                        val like = if (valid == null) -1 else retold(valid, told.map { it.second })
                        when {
                            valid == null -> null to "rechazada: narración inválida o repetida"
                            like < 0 -> valid to "aceptada"
                            attempt == 1 -> {
                                spare = valid
                                avoid = told[like].second
                                null to "rechazada: cuenta de nuevo la escena ${told[like].first}"
                            }
                            else -> valid to "aceptada: se parece a la escena ${told[like].first}"
                        }
                    }
                    if (say != null) break
                }
                if (say == null) say = spare
                say?.let { told += currentScene to it }
                next("imágenes de la escena $currentScene")
                val spoken = say
                if (spoken == null) {
                    next("traducción omitida")
                    continue
                }
                var es = emptyList<String>()
                var en = emptyList<String>()
                var zh = emptyList<String>()
                var ru = emptyList<String>()
                for (attempt in 1..2) {
                    val complete = call("imágenes", currentScene, attempt,
                        fill(IMAGES, "say" to spoken, "topic" to topic), 64, 0.2f) { raw ->
                        if (!coffee && languages.flatMap { terms(raw, it) }.map(SearchTerms::normalize) ==
                            imageExample.map(SearchTerms::normalize)) return@call false to "rechazada: ejemplo repetido"
                        val spanish = terms(raw, "es")
                        val english = terms(raw, "en")
                        if (spanish.isNotEmpty()) es = spanish
                        if (english.isNotEmpty()) en = english
                        terms(raw, "zh").takeIf { it.isNotEmpty() }?.let { zh = it }
                        terms(raw, "ru").takeIf { it.isNotEmpty() }?.let { ru = it }
                        val valid = es.isNotEmpty() && en.isNotEmpty()
                        valid to if (valid) "aceptada" else "rechazada: faltan términos en un idioma"
                    }
                    if (complete) break
                    if (attempt == 2) es = fallback(idea)
                }
                if (es.isEmpty()) es = fallback(idea)
                next("traducción de la escena $currentScene")
                if (en.isNotEmpty() && (zh.isEmpty() || ru.isEmpty())) {
                    try {
                        call("traducción", currentScene, 1,
                            "Traduce estas palabras al chino simplificado y al ruso. " +
                                "Solo dos líneas: zh: y ru:, términos separados por coma.\n" + en.joinToString(", "),
                            48, 0.2f) { raw ->
                            if (zh.isEmpty()) zh = terms(raw, "zh")
                            if (ru.isEmpty()) ru = terms(raw, "ru")
                            Unit to if (zh.isNotEmpty() && ru.isNotEmpty()) "aceptada" else "incompleta"
                        }
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Exception) {
                        // The dictionary is a safe partial fallback.
                    }
                }
                val expanded = SearchTerms.expand(mapOf("es" to es, "en" to en, "zh" to zh, "ru" to ru))
                    .mapValues { (lang, values) -> SearchTerms.anchorTerms(values, diagnostic.anchor[lang], lang) }
                if (diagnostic.anchor.isNotEmpty()) {
                    // The scene keeps the terms the model wrote, not the dictionary's additions: a
                    // script takes four per language at most and a longer list would not validate.
                    es = SearchTerms.anchorTerms(es, diagnostic.anchor["es"], "es").ifEmpty { es }.take(4)
                    en = SearchTerms.anchorTerms(en, diagnostic.anchor["en"], "en").ifEmpty { en }.take(4)
                }
                val id = "ia-" + (scenes.size + 1)
                diagnostic.searchTerms[id] = expanded
                if (en.isEmpty()) en = expanded["en"].orEmpty().ifEmpty { es }
                scenes += Scene(id, "fact", idea, spoken,
                    query = Query(es, en), prompt = idea)
                previous = spoken
                diagnostic.achieved = scenes.size
            }
            require(scenes.isNotEmpty()) { "Gemini Nano no logró generar narraciones válidas" }
            if (scenes.size < target) {
                diagnostic.warning = "Gemini Nano completó " + scenes.size + " de $target escenas. " +
                    "Puedes agregar más a mano o crear de nuevo."
            }
            return result()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (scenes.size < 3) throw e
            diagnostic.warning = "Gemini Nano se detuvo en la escena $currentScene de $target: " +
                (e.message ?: e.javaClass.simpleName) + ". Quedaron " + scenes.size +
                " escenas; puedes agregar más a mano o crear de nuevo."
            return result()
        } finally {
            diagnostic.finish()
        }
    }
}
