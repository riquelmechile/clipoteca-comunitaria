package io.github.riquelmechile.clipoteca.core

object TextRelevance {
    private val wordPattern = Regex("[\\p{L}\\p{N}_]+")
    private val han = Regex("[\u3400-\u9fff]")
    private val stop = (
        "a an the of in on at and or with from for to is by as footage video view " +
            "el la los las de del en y o con por para un una al a que es vista imagen"
        ).split(' ').toSet()

    data class Evidence(
        val score: Double, val matched: List<String>, val avoided: List<String>, val sufficient: Boolean,
    )

    fun fold(value: String): String = SearchTerms.normalize(value)
    fun words(value: String): List<String> = wordPattern.findAll(fold(value)).map { it.value }.toList()

    private fun phrase(value: String, text: String): Boolean {
        val key = words(value).joinToString(" ")
        if (key.isBlank()) return false
        return if (han.containsMatchIn(key)) fold(text).contains(fold(value))
        else (" " + key + " ") in (" " + words(text).joinToString(" ") + " ")
    }

    private fun variants(word: String): Set<String> = buildSet {
        add(word)
        if (word.length > 3 && word.endsWith("s")) add(word.dropLast(1))
        if (word.length > 4 && word.endsWith("es")) add(word.dropLast(2))
    }

    /** Sources that publish neither a title nor an origin are judged by the text they do provide. */
    fun head(title: String, origin: String, text: String): String =
        if (title.isBlank() && origin.isBlank()) text else title

    fun relatedMatch(related: List<String>, vararg fragments: String): String? =
        related.firstOrNull { term -> fragments.any { phrase(term, it) } }

    fun sufficientQueryMatch(queries: List<String>, title: String, origin: String = ""): Boolean {
        val text = "$title $origin"
        val tokens = words(text).flatMap(::variants).toSet()
        return queries.any { query ->
            if (han.containsMatchIn(query)) phrase(query, text)
            else {
                val terms = words(query).filterNot { it in stop }.distinct()
                val required = if (terms.size <= 2) 1 else 2
                terms.count { variants(it).any(tokens::contains) } >= required
            }
        }
    }

    fun evaluate(
        queries: List<String>, avoid: List<String>, title: String, origin: String, text: String,
        related: List<String> = emptyList(), description: String = "",
    ): Evidence {
        val fragments = listOf(title, origin, text, description)
        val terms = queries.flatMap(::words).filter { it.length >= 4 || han.containsMatchIn(it) }.toSet()
        val matched = terms.filter { term -> fragments.any { phrase(term, it) } }.sorted()
        val avoided = avoid.filter { it.isNotBlank() && fragments.any { fragment -> phrase(it, fragment) } }
        return Evidence(
            matched.size * 0.5 - avoided.size * 6.0, matched, avoided,
            sufficientQueryMatch(queries, title, origin) ||
                relatedMatch(related, title, origin, description) != null,
        )
    }

    val order: Comparator<Evidence> = compareBy<Evidence> { it.avoided.isNotEmpty() }
        .thenByDescending { it.sufficient }.thenByDescending { it.score }

    private val unfilmable = (
        "experiment|experiments|scientific instrument|telescope array|radio telescope|cosmology project|" +
            "observational program|experimento|instrumento cientifico|programa|program|programme|" +
            "derrumbe|collapse|accident|disaster|accidente|hike|trekking|walking tour|excursion|" +
            "animita|animitas|memorial to|memorial de|archive|archives|archivo|archivos|" +
            "administrative office|government agency|government institution|institucion administrativa|" +
            "array|collaboration|survey project"
        ).split('|')

    private val badDescriptions = (
        "taxon|genus|species|insect|song|album|band|company|corporation|electoral district|" +
            "constituency|surname|given name|disambiguation|genero|especie|cancion|empresa|circunscripcion"
        ).split('|')

    fun badDescription(value: String): Boolean = badDescriptions.any { phrase(it, value) }

    fun filterRelated(values: List<String>, primary: List<String>): List<String> {
        val seen = primary.map { words(it).joinToString(" ") }.toMutableSet()
        return values.map(String::trim).filter { value ->
            val key = words(value).joinToString(" ")
            value.length <= 80 && value.count(Char::isLetter) >= 4 && value.none(Char::isDigit) &&
                !unfilmable.any { phrase(it, value) } &&
                !(value.length >= 7 && value.all(Char::isLetter) && value.all(Char::isUpperCase)) &&
                seen.add(key)
        }.take(4)
    }
}
