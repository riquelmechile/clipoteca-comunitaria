package io.github.riquelmechile.clipoteca.core

import java.time.YearMonth

data class SpokenText(val text: String, val counts: List<Int>, val weights: List<Int>)

object TextNorm {
    val DEFAULT_LEXICON = mapOf("4x4" to "cuatro por cuatro", "km/h" to "kilometros por hora")
    private val units = listOf(
        "cero",
        "uno",
        "dos",
        "tres",
        "cuatro",
        "cinco",
        "seis",
        "siete",
        "ocho",
        "nueve",
        "diez",
        "once",
        "doce",
        "trece",
        "catorce",
        "quince",
        "dieciséis",
        "diecisiete",
        "dieciocho",
        "diecinueve",
        "veinte",
        "veintiuno",
        "veintidós",
        "veintitrés",
        "veinticuatro",
        "veinticinco",
        "veintiséis",
        "veintisiete",
        "veintiocho",
        "veintinueve",
    )
    private val tens = listOf(
        "",
        "",
        "",
        "treinta",
        "cuarenta",
        "cincuenta",
        "sesenta",
        "setenta",
        "ochenta",
        "noventa",
    )
    private val hundreds = listOf(
        "",
        "ciento",
        "doscientos",
        "trescientos",
        "cuatrocientos",
        "quinientos",
        "seiscientos",
        "setecientos",
        "ochocientos",
        "novecientos",
    )
    private val feminine = setOf(
        "persona",
        "hora",
        "vez",
        "semana",
        "tonelada",
        "milla",
        "hectárea",
        "especie",
        "libra",
        "caloría",
        "página",
        "ciudad",
        "mujer",
        "niña",
        "casa",
        "cosa",
        "parte",
        "vida",
        "isla",
        "lengua",
        "estrella",
        "galaxia",
        "noche",
        "personas",
        "horas",
        "veces",
        "semanas",
        "toneladas",
        "millas",
        "hectáreas",
        "especies",
        "libras",
        "calorías",
        "páginas",
        "ciudades",
        "mujeres",
        "niñas",
        "casas",
        "cosas",
        "partes",
        "vidas",
        "islas",
        "lenguas",
        "estrellas",
        "galaxias",
        "noches",
    )
    private val nonNouns = setOf(
        "de",
        "del",
        "a",
        "al",
        "en",
        "por",
        "para",
        "con",
        "sin",
        "sobre",
        "entre",
        "y",
        "o",
        "u",
        "que",
        "como",
        "cuando",
        "donde",
        "si",
        "es",
        "son",
        "fue",
        "ser",
        "era",
        "fueron",
        "está",
        "están",
        "hay",
        "más",
        "menos",
        "también",
        "tampoco",
        "ya",
        "no",
        "solo",
        "pero",
        "ni",
        "aquí",
        "ahí",
        "allí",
        "hoy",
        "ayer",
        "mañana",
        "antes",
        "después",
        "cada",
    )
    private val ordinalM = listOf(
        "",
        "primero",
        "segundo",
        "tercero",
        "cuarto",
        "quinto",
        "sexto",
        "séptimo",
        "octavo",
        "noveno",
        "décimo",
    )
    private val ordinalF = listOf(
        "",
        "primera",
        "segunda",
        "tercera",
        "cuarta",
        "quinta",
        "sexta",
        "séptima",
        "octava",
        "novena",
        "décima",
    )
    private val months = listOf(
        "",
        "enero",
        "febrero",
        "marzo",
        "abril",
        "mayo",
        "junio",
        "julio",
        "agosto",
        "septiembre",
        "octubre",
        "noviembre",
        "diciembre",
    )

    private const val word = "[\\p{L}\\p{N}_]"
    private const val digits = "[0-9]+(?:[.,][0-9]+)*"
    private val token = Regex(
        "(?<!$word)(?:" +
            "(US\\$\\s*$digits|USD\\s+$digits)" +
            "|(\\$\\s*$digits)|(€\\s*$digits)" +
            "|([0-9]{1,2}/[0-9]{1,2}/[0-9]{4})" +
            "|([0-9]{1,2}:[0-9]{2})|((?:10|[1-9])(?:er|º|ª))" +
            "|([0-9]+/[0-9]+)|($digits\\s+€)" +
            "|((?<!-)$digits-$digits(?!-)(?:\\s?%)?)" +
            "|(-$digits(?:\\s?%)?)|($digits(?:\\s?%)?))(?!$word)"
    )
    private val whitespace = Regex("\\S+")
    private val letter = Regex("\\s+([\\p{L}]+)(?!$word)")
    private val numeral = Regex(digits)

    fun words(text: String): List<String> = whitespace.findAll(text).map { it.value }.toList()

    // Carry original word ownership through both passes, including cross-word matches.
    private data class Tracked(val text: String, val owners: List<Int>) {
        fun replace(regex: Regex, transform: (MatchResult) -> String): Tracked {
            val out = StringBuilder()
            val ids = mutableListOf<Int>()
            var cursor = 0
            for (match in regex.findAll(text)) {
                val start = match.range.first
                val end = match.range.last + 1
                out.append(text.substring(cursor, start))
                ids.addAll(owners.subList(cursor, start))
                val replacement = transform(match)
                out.append(replacement)
                if (replacement == match.value) {
                    ids.addAll(owners.subList(start, end))
                } else {
                    val source = owners.subList(start, end).filter { it >= 0 }.distinct()
                    val target = whitespace.findAll(replacement).toList()
                    val assigned = MutableList(replacement.length) { -1 }
                    for ((index, piece) in target.withIndex()) {
                        val owner = if (source.isEmpty()) -1 else source[index * source.size / target.size]
                        for (j in piece.range) assigned[j] = owner
                    }
                    ids.addAll(assigned)
                }
                cursor = end
            }
            out.append(text.substring(cursor))
            ids.addAll(owners.subList(cursor, text.length))
            return Tracked(out.toString(), ids)
        }
    }

    private fun tracked(text: String): Tracked {
        val ids = MutableList(text.length) { -1 }
        whitespace.findAll(text).forEachIndexed { i, m -> for (j in m.range) ids[j] = i }
        return Tracked(text, ids)
    }

    private fun lex(input: Tracked, values: Map<String, String>): Tracked {
        var result = input
        for (key in values.keys.sortedByDescending { it.length }) {
            if (key.isEmpty()) continue
            result = result.replace(Regex("(?<!$word)"+Regex.escape(key)+"(?!$word)")) {
                values.getValue(key)
            }
        }
        return result
    }

    fun applyLexicon(text: String, values: Map<String, String> = DEFAULT_LEXICON): String =
        lex(tracked(text), values).text

    fun spellNumbers(text: String, lang: String = "es"): String =
        if (lang == "es") token.replace(text) { tokenWords(it, text) } else text

    fun normalize(text: String, custom: Map<String, String> = emptyMap(), lang: String = "es"): SpokenText {
        val lexed = lex(tracked(text), DEFAULT_LEXICON + custom)
        val spoken = if (lang == "es") lexed.replace(token) { tokenWords(it, lexed.text) } else lexed
        val counts = MutableList(words(text).size) { 0 }
        val weights = MutableList(counts.size) { 0 }
        for (piece in whitespace.findAll(spoken.text)) {
            val owner = spoken.owners.subList(piece.range.first, piece.range.last + 1)
                .firstOrNull { it >= 0 } ?: continue
            counts[owner]++
            weights[owner] += piece.value.count { it.isLetter() }.coerceAtLeast(1)
        }
        return SpokenText(spoken.text, counts, weights)
    }

    private fun underThousand(n: Int): String = when {
        n < 30 -> units[n]
        n < 100 -> tens[n / 10] + if (n % 10 == 0) "" else " y " + units[n % 10]
        n == 100 -> "cien"
        else -> hundreds[n / 100] + if (n % 100 == 0) "" else " " + underThousand(n % 100)
    }

    private fun apocope(s: String): String = when {
        s.endsWith("veintiuno") -> s.dropLast(9) + "veintiún"
        s.endsWith(" y uno") -> s.dropLast(6) + " y un"
        s.endsWith("uno") -> s.dropLast(3) + "un"
        else -> s
    }

    private fun underMillion(n: Int): String {
        if (n < 1000) return underThousand(n)
        val before = if (n / 1000 == 1) "mil" else apocope(underThousand(n / 1000)) + " mil"
        return before + if (n % 1000 == 0) "" else " " + underThousand(n % 1000)
    }

    private fun cardinal(n: Long): String {
        if (n < 1000000) return underMillion(n.toInt())
        val millions = (n / 1000000).toInt()
        val before = if (millions == 1) "un millón" else apocope(underMillion(millions)) + " millones"
        return before + if (n % 1000000 == 0L) "" else " " + underMillion((n % 1000000).toInt())
    }

    private fun feminineOne(s: String): String = when {
        s.endsWith("veintiuno") -> s.dropLast(9) + "veintiuna"
        s.endsWith(" y uno") -> s.dropLast(6) + " y una"
        s.endsWith("uno") -> s.dropLast(3) + "una"
        else -> s
    }

    private fun following(text: String, end: Int): String? =
        letter.find(text.substring(end))?.takeIf { it.range.first == 0 }
            ?.groupValues?.get(1)?.lowercase()?.takeUnless { it in nonNouns }

    private fun spell(value: String, next: String? = null): String {
        val percent = value.endsWith("%")
        val raw = if (percent) value.dropLast(1).trimEnd() else value
        if (raw.count { it == ',' } > 1 || (',' in raw && '.' in raw)) return value
        var integer = raw
        var fraction = ""
        if (',' in raw) {
            val parts = raw.split(',')
            integer = parts[0]
            fraction = parts[1]
        } else if ('.' in raw) {
            val parts = raw.split('.')
            if (parts.size > 2 || parts.last().length == 3) {
                if (parts.first().length > 3 || parts.drop(1).any { it.length != 3 }) return value
                integer = parts.joinToString("")
            } else {
                integer = parts[0]
                fraction = parts[1]
            }
        }
        if (integer.isEmpty() || integer.any { it !in '0'..'9' } ||
            fraction.any { it !in '0'..'9' }) return value
        val n = integer.toLongOrNull() ?: return value
        if (n > 999999999999L) return value
        var result = cardinal(n)
        if (fraction.isNotEmpty()) {
            val spoken = if (fraction.length >= 3 || fraction.startsWith("0")) {
                fraction.map { units[it - '0'] }.joinToString(" ")
            } else cardinal(fraction.toLong())
            result += " coma $spoken"
        } else if (!percent && n % 10 == 1L && n % 100 != 11L && next != null) {
            result = if (next in feminine) feminineOne(result) else apocope(result)
        }
        return result + if (percent) " por ciento" else ""
    }

    private fun protected(text: String, start: Int, end: Int): Boolean {
        if (start >= 2 && text[start - 1] == '-' && text[start - 2].isLetterOrDigit()) {
            val raw = text.substring(start, end)
            if (text[start - 2].isDigit() || (raw.length > 1 && raw.startsWith("0"))) return true
        }
        if (end + 1 < text.length && text[end] == '-' && text[end + 1] in '0'..'9') return true
        val prefix = text.substring(0, start)
        if (prefix.endsWith("/") && Regex("[A-Za-z][A-Za-z0-9_]*/$").containsMatchIn(prefix)) return true
        return prefix.endsWith(".") &&
            Regex("[A-Za-z_][\\p{L}\\p{N}_]*(?:\\.[0-9]+)*\\.$").containsMatchIn(prefix)
    }

    private fun tokenWords(m: MatchResult, text: String): String {
        val raw = m.value
        val start = m.range.first
        val end = m.range.last + 1
        if (protected(text, start, end)) return raw
        val kind = (1..11).first { m.groups[it] != null }
        val next = following(text, end)
        return when (kind) {
            4 -> {
                val (d, month, year) = raw.split('/').map { it.toInt() }
                if (month !in 1..12 || d !in 1..YearMonth.of(year, month).lengthOfMonth()) raw
                else cardinal(d.toLong()) + " de " + months[month] + " de " + cardinal(year.toLong())
            }
            5 -> {
                val (h, min) = raw.split(':').map { it.toLong() }
                when {
                    h > 23 || min > 59 -> raw
                    min == 0L -> cardinal(h) + " en punto"
                    min < 10 -> cardinal(h) + " cero " + cardinal(min)
                    else -> cardinal(h) + " " + cardinal(min)
                }
            }
            6 -> {
                val n = raw.dropLast(if (raw.endsWith("er")) 2 else 1).toInt()
                when {
                    raw.endsWith("er") -> if (n == 1) "primer" else apocope(ordinalM[n])
                    raw.endsWith("ª") -> ordinalF[n]
                    else -> ordinalM[n]
                }
            }
            7 -> {
                val parts = raw.split('/')
                val a = parts[0].toLongOrNull() ?: return raw
                val b = parts[1].toLongOrNull() ?: return raw
                when {
                    b == 0L || maxOf(a, b) > 999999999999L -> raw
                    a == 1L && b == 2L -> {
                        if (next == null) "un medio" else if (next in feminine) "media" else "medio"
                    }
                    a == 1L && b == 3L -> "un tercio"
                    b == 4L -> if (a == 1L) "un cuarto" else cardinal(a) + " cuartos"
                    else -> cardinal(a) + " sobre " + cardinal(b)
                }
            }
            1, 2, 3, 8 -> {
                val unit = when (kind) { 1 -> "dólares"; 2 -> "pesos"; else -> "euros" }
                val spoken = spell(numeral.find(raw)!!.value, unit)
                val said = Regex("\\s+([\\p{L}]+)").find(text.substring(end))
                    ?.takeIf { it.range.first == 0 }?.groupValues?.get(1)?.lowercase()
                if (said in setOf("peso", "pesos", "dólar", "dólares", "euro", "euros")) spoken
                else spoken + " " + if (spoken == "un") {
                    when (unit) { "dólares" -> "dólar"; "pesos" -> "peso"; else -> "euro" }
                } else unit
            }
            9 -> {
                val (low, high) = raw.trimEnd('%').trimEnd().split('-')
                if (listOf(low, high).any { it.length > 1 && it.startsWith("0") }) raw
                else if (raw.endsWith("%")) spell(low) + " a " + spell(high) + " por ciento"
                else spell(low) + " a " + spell(high, next)
            }
            10 -> if (start == 0 || text[start - 1].isWhitespace()) "menos " + spell(raw.drop(1), next) else raw
            else -> spell(raw, next)
        }
    }
}
