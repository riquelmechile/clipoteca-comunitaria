package io.github.riquelmechile.clipoteca.core

import kotlin.coroutines.Continuation
import kotlin.coroutines.EmptyCoroutineContext
import kotlin.coroutines.startCoroutine
import kotlin.coroutines.cancellation.CancellationException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ChainedScriptTest {
    private val ideas = listOf(
        "Origen de las montañas", "Ríos de la cordillera", "Fauna del valle", "Bosques de altura",
        "Pueblos de la región", "Clima de invierno", "Caminos de montaña", "Futuro del paisaje",
    )
    private val narrations = listOf(
        "Hace millones de años dos placas chocaron y levantaron la roca hasta formar estas cumbres.",
        "El deshielo baja cada primavera por quebradas angostas y alimenta los ríos del valle central.",
        "Cóndores, zorros y guanacos comparten las laderas donde casi nunca sube una persona.",
        "Sobre los dos mil metros crecen lengas torcidas por el viento que resisten la nieve.",
        "Los arrieros todavía cruzan los pasos con mulas cargadas de queso, charqui y lana.",
        "En julio la temperatura cae bajo cero y los caminos quedan cerrados durante semanas.",
        "Un sendero antiguo une los refugios de piedra que levantaron los primeros andinistas.",
        "Los glaciares retroceden cada década y cambian el caudal que llega a las ciudades.",
    )
    private fun say(i: Int) = narrations[i]
    private val images = "es: montaña, río\nen: mountain, river\nzh: 山, 河流\nru: гора, река"
    private fun <T> run(block: suspend () -> T): T {
        var result: Result<T>? = null
        block.startCoroutine(object : Continuation<T> {
            override val context = EmptyCoroutineContext
            override fun resumeWith(value: Result<T>) { result = value }
        })
        return checkNotNull(result).getOrThrow()
    }

    private class Fake(val responses: MutableList<Any>, override val tareasCortas: Boolean = true) :
        MotorGuionGenerativo {
        override val capabilities = Capabilities(false, false, false)
        val options = mutableListOf<GenerationOptions>()
        var anchor = ""
        var anchorAgain: String? = null
        val prompts = mutableListOf<String>()
        override suspend fun generate(
            system: String, prompt: String, options: GenerationOptions,
        ): GenerationResponse {
            this.options += options
            prompts += prompt
            if ("una de estas palabras del tema" in prompt) return GenerationResponse(anchorAgain ?: anchor, "STOP")
            if ("UNA cosa de una o dos palabras" in prompt) return GenerationResponse(anchor, "STOP")
            val item = responses.removeAt(0)
            if (item is Exception) throw item
            return GenerationResponse(item as String, "STOP")
        }
        override suspend fun waitAfterBusy() = Unit
    }

    private fun responses(n: Int): MutableList<Any> = mutableListOf<Any>(
        ideas.take(n).joinToString("\n"),
    ).apply { repeat(n) { add(say(it)); add(images) } }

    private fun create(fake: Fake, seconds: Int = 56, diagnostic: ChainDiagnostic = ChainDiagnostic(),
                       topic: String = "Montañas"): Script = run {
        GenerativeScript.create(fake, topic, seconds, "9:16", diagnostic) { _, _, _ -> }.validateApp()
    }

    @Test fun cleanChainAndOptions() {
        val motor = Fake(responses(8))
        val log = ChainDiagnostic()
        val script = create(motor, diagnostic = log)
        assertEquals(8, script.scenes.size)
        assertEquals(18, log.calls)
        assertEquals(listOf(160, 48) + List(8) { listOf(96, 64) }.flatten(), motor.options.map { it.maxOutputTokens })
        assertEquals(60000L, motor.options.first().timeoutMs)
        assertTrue(motor.options.drop(1).all { it.timeoutMs == 30000L && it.maxOutputTokens <= 256 })
        assertEquals("STOP", log.entries.first().finishReason)
        assertEquals("ia-8", script.scenes.last().id)
    }

    @Test fun missingLanguagesTranslateOrUseDictionary() {
        for (translation in listOf("zh: 山, 河流\nru: гора, река", "sin traducción")) {
            val data = responses(8)
            data[2] = "es: montaña, río\nen: mountain, river"
            data.add(3, translation)
            val diagnostic = ChainDiagnostic()
            val motor = Fake(data)
            create(motor, diagnostic = diagnostic)
            assertEquals(19, diagnostic.calls)
            assertEquals(48, motor.options[4].maxOutputTokens)
            assertEquals(listOf("山", "河流"), diagnostic.searchTerms["ia-1"]?.get("zh"))
            assertEquals(listOf("гора", "река"), diagnostic.searchTerms["ia-1"]?.get("ru"))
        }
    }

    @Test fun outlineCleaningAndRetry() {
        val data = responses(8)
        data[0] = "1. «" + ideas[0] + "»\n• **" + ideas[1] + "**\nRespuesta: sí\n"
        data.add(1, ideas.drop(2).joinToString("\n"))
        val motor = Fake(data)
        assertEquals(ideas, create(motor).scenes.map { it.title })
        assertEquals(19, motor.options.size)
    }

    @Test fun longNarrationAndBrokenImages() {
        val data = responses(8)
        data[1] = (say(0) + " ").repeat(3)
        data[2] = "formato incorrecto"
        data.add(3, "en: mountains, river\nzh: 山, 河流\nru: гора, река")
        val script = create(Fake(data))
        assertEquals(say(0), script.scenes.first().say)
        assertEquals(listOf("montañas", "Origen"), script.scenes.first().query?.es)
        assertEquals(listOf("mountains", "river"), script.scenes.first().query?.en)
    }

    @Test fun invalidNarrationOmitsOnlyOneScene() {
        val data = responses(8)
        data[1] = "no"
        data[2] = "no"
        val log = ChainDiagnostic()
        assertEquals(7, create(Fake(data), diagnostic = log).scenes.size)
        assertTrue(log.warning != null)
    }

    @Test fun partialAndEarlyFailure() {
        val data = responses(8)
        data[9] = IllegalArgumentException("cuota")
        val log = ChainDiagnostic()
        assertEquals(4, create(Fake(data), diagnostic = log).scenes.size)
        assertTrue(log.warning.orEmpty().contains("escena 5 de 8"))
        val early = responses(8)
        early[3] = IllegalArgumentException("cuota")
        assertFailsWith<IllegalArgumentException> { create(Fake(early)) }
    }

    @Test fun cancellationAndBusy() {
        val data = responses(8)
        data[9] = CancellationException("cancelado")
        assertFailsWith<CancellationException> { create(Fake(data)) }
        val retry = responses(8)
        retry.add(1, GenerationBusy("ocupado"))
        assertEquals(8, create(Fake(retry)).scenes.size)
    }

    @Test fun condensationAndLogBounds() {
        val log = ChainDiagnostic()
        val data = responses(8)
        data.add(0, "Montañas y sus paisajes")
        val motor = Fake(data)
        create(motor, diagnostic = log, topic = "Montañas ".repeat(30))
        assertEquals(64, motor.options.first().maxOutputTokens)
        repeat(130) {
            log.add(ChainEntry("prueba", 1, 1, 0, 0, 0, null, "aceptada", "x"))
        }
        assertEquals(120, log.entries.size)
        val long = responses(8)
        long[1] = ("texto largo\n").repeat(80)
        long.add(2, say(0))
        val diagnostic = ChainDiagnostic()
        create(Fake(long), diagnostic = diagnostic)
        assertTrue(diagnostic.entries.all { it.raw.length <= 160 && '\n' !in it.raw })
    }

    @Test fun anchorsQualifyTermsAndPreserveOriginals() {
        val motor = Fake(responses(8)).apply { anchor = "es: montaña\nen: soccer\nzh: 山\nru: гора" }
        val log = ChainDiagnostic()
        val script = create(motor, diagnostic = log)
        assertEquals("soccer", log.anchor["en"])
        assertEquals(listOf("mountain soccer", "river soccer", "mountain", "river"), script.scenes.first().query?.en)
        assertEquals(listOf("montaña", "río montaña", "río"), script.scenes.first().query?.es)
        assertEquals(script.scenes.first().query?.en, log.searchTerms["ia-1"]?.get("en"))
        assertTrue(motor.prompts.any { "<tema>\nMontañas\n</tema>" in it && "Elige qué se ve" in it })
        assertEquals(listOf("kids playing soccer", "old stadium soccer", "kids playing", "old stadium"),
            SearchTerms.anchorTerms(listOf("kids playing", "old stadium"), "soccer", "en"))
        assertEquals(listOf("soccer stadium", "players soccer", "players"),
            SearchTerms.anchorTerms(listOf("soccer stadium", "players"), "soccer", "en"))
        assertEquals(listOf("CAFÉ", "río cafe", "río"),
            SearchTerms.anchorTerms(listOf("CAFÉ", "río"), "cafe", "es"))
        assertEquals(listOf("one two three four"),
            SearchTerms.anchorTerms(listOf("one two three four"), "soccer", "en"))
        // With more terms than fit, the plain ones still come third and fourth.
        assertEquals(listOf("kids soccer", "stadium soccer", "kids", "stadium"),
            SearchTerms.anchorTerms(listOf("kids", "stadium", "crowd", "ball"), "soccer", "en"))
    }

    @Test fun anchorThatDoesNotNameTheTopicIsAskedAgain() {
        // What a small model answered for «el cigarro tabaco» on the test phone.
        val smoke = "es: humo\nen: smoke\nzh: 烟\nru: курение"
        assertFalse(ChainedScript.namesTopic(listOf("humo", "smoke", "烟", "курение"), "el cigarro tabaco"))
        assertTrue(ChainedScript.namesTopic(listOf("cigarro", "cigarette", "香烟", "сигарета"), "el cigarro tabaco"))
        assertTrue(ChainedScript.namesTopic(listOf("fútbol", "soccer", "足球", "футбол"), "the soccer latinoamerica"))
        assertTrue(ChainedScript.namesTopic(listOf("fútbol", "football"), "el futbol y la historia"))
        assertTrue(ChainedScript.namesTopic(listOf("inversión", "investment"), "inversiones"))
        assertTrue(ChainedScript.namesTopic(listOf("coffee", "咖啡"), "咖啡的历史"))
        assertFalse(ChainedScript.namesTopic(listOf("the game"), "the soccer latinoamerica"))
        assertTrue(ChainedScript.namesTopic(listOf("robot"), "IA"))

        val better = Fake(responses(8)).apply {
            anchor = smoke
            anchorAgain = "es: cigarro\nen: cigarette\nzh: 香烟\nru: сигарета"
        }
        val log = ChainDiagnostic()
        create(better, diagnostic = log, topic = "el cigarro tabaco")
        assertEquals("cigarette", log.anchor["en"])
        assertTrue(better.prompts.any { "una de estas palabras del tema, traducida a cada idioma: cigarro, tabaco." in it })
        assertEquals(19, log.calls)

        // Without a better second answer the first one stays.
        val same = Fake(responses(8)).apply { anchor = smoke }
        val kept = ChainDiagnostic()
        create(same, diagnostic = kept, topic = "el cigarro tabaco")
        assertEquals("smoke", kept.anchor["en"])
        assertEquals(19, kept.calls)
    }

    @Test fun sceneThatTellsAnEarlierOneAgainIsAskedOnceMore() {
        // The first and the fourth scene a small model wrote for «cigarro tabaco» on the test phone.
        val first = "El humo denso se eleva lentamente, llevando consigo el aroma fuerte y persistente del tabaco antiguo."
        val second = "El tabaco se convirtió en un símbolo de estatus y sofisticación durante el siglo XIX, " +
            "marcando una nueva forma de socializar en las grandes ciudades."
        val third = "El acto de envolverse y encender un cigarro era una ceremonia sutil que marcaba un momento " +
            "de pausa en la rutina diaria."
        val fourth = "El humo se elevaba lentamente, llevando consigo el aroma intenso del tabaco que envolvía " +
            "el silencio de la habitación."
        assertEquals(0, ChainedScript.retold(fourth, listOf(first, second, third)))
        assertEquals(-1, ChainedScript.retold(second, listOf(first)))
        assertEquals(-1, ChainedScript.retold(third, listOf(first, second)))
        for (i in narrations.indices) assertEquals(-1, ChainedScript.retold(narrations[i], narrations.take(i)), "narración $i")

        val other = "Muchos fumadores dicen que la pausa del cigarro ordena la jornada más que el propio tabaco."
        val data = mutableListOf<Any>(ideas.take(4).joinToString("\n"),
            first, images, second, images, third, images, fourth, other, images)
        val log = ChainDiagnostic()
        val motor = Fake(data)
        val script = create(motor, seconds = 30, diagnostic = log, topic = "cigarro tabaco")
        assertEquals(listOf(first, second, third, other), script.scenes.map { it.say })
        assertTrue(log.entries.any { it.result == "rechazada: cuenta de nuevo la escena 1" })
        // The second question shows the scene that was told again, not the one just before.
        assertTrue(motor.prompts.any { "<anterior>\n$first\n</anterior>" in it && "<idea>\n${ideas[3]}\n</idea>" in it })

        // A second answer that still resembles it is used: the scene is not lost.
        val again = mutableListOf<Any>(ideas.take(4).joinToString("\n"),
            first, images, second, images, third, images, fourth, fourth.replace("intenso", "amargo"), images)
        val kept = ChainDiagnostic()
        assertEquals(4, create(Fake(again), seconds = 30, diagnostic = kept, topic = "cigarro tabaco").scenes.size)
        assertTrue(kept.entries.any { it.result == "aceptada: se parece a la escena 1" })
    }

    @Test fun outlineLeavesOutIdeasThatSayTheSameAgain() {
        // What a small model answered for «the soccer latinoamerica» on the test phone.
        val given = listOf(
            "Pasión del fútbol latinoamericano", "Pasión de los aficionados", "Grandes partidos emocionantes",
            "Estrellas del deporte", "Pasión cultural intensa", "Momentos inolvidables juntos",
            "Ritmos vibrantes del juego", "Fútbol una pasión", "Entrenos intensos en estadio",
        )
        val kept = given.fold(emptyList<String>()) { list, idea ->
            if (ChainedScript.repeats(idea, list, "the soccer latinoamerica")) list else list + idea
        }
        assertEquals(listOf(
            "Pasión del fútbol latinoamericano", "Grandes partidos emocionantes", "Estrellas del deporte",
            "Momentos inolvidables juntos", "Ritmos vibrantes del juego", "Entrenos intensos en estadio",
        ), kept)
        // Ideas that open with the topic itself are different ideas.
        assertFalse(ChainedScript.repeats("El café como bebida social", listOf("El café en la vida diaria"), "el café"))
        assertFalse(ChainedScript.repeats("Reglas del fútbol", listOf("Historia del fútbol"), "deportes"))
        assertTrue(ChainedScript.repeats("Pasiones del estadio", listOf("Pasión de los aficionados"), "fútbol"))
    }

    @Test fun invalidOrMissingAnchorLeavesTermsAlone() {
        for (anchor in listOf("", "en: one two three", "es: café\nen: coffee\nzh: 咖啡\nru: кофе")) {
            val log = ChainDiagnostic()
            val script = create(Fake(responses(8)).apply { this.anchor = anchor }, diagnostic = log)
            assertTrue(log.anchor.isEmpty())
            assertEquals(listOf("mountain", "river"), script.scenes.first().query?.en)
        }
    }

    @Test fun cloudStillUsesJson() {
        val json = """[{"title":"Puerto antiguo","say":"El puerto reúne barcos y personas que recorren sus calles """ +
            """junto al mar cada día","es":["puerto"],"en":["harbor"]}]"""
        val unique = List(4) { json.replace("Puerto antiguo", "Puerto antiguo $it") }
        val motor = Fake(unique.map { it as Any }.toMutableList(), false)
        assertEquals(4, create(motor, 30).scenes.size)
    }
}
