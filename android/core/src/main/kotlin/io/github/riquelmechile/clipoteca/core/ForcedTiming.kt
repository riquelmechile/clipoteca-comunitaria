package io.github.riquelmechile.clipoteca.core

data class AlignmentWord(val text: String, val start: Double, val end: Double)

object ForcedTiming {
    private val other = Regex("[^\\p{L}\\p{N}]")
    fun clean(word: String): String = other.replace(word.lowercase(), "")
    fun words(text: String): List<String> = TextNorm.words(text).map(::clean).filter { it.isNotEmpty() }

    fun mapping(spoken: SpokenText): SpokenText? {
        val tokens = TextNorm.words(spoken.text)
        if (spoken.counts.any { it < 0 } || spoken.counts.sum() != tokens.size) return null
        var offset = 0
        val counts = spoken.counts.map { count ->
            val kept = tokens.subList(offset, offset + count).count { clean(it).isNotEmpty() }
            offset += count
            kept
        }
        return SpokenText(words(spoken.text).joinToString(" "), counts, spoken.weights)
    }

    fun align(sent: List<String>, intervals: List<AlignmentWord>, duration: Double): List<Word>? {
        val actual = intervals.filter { it.text.isNotBlank() }
        if (!duration.isFinite() || duration < 0 || sent.size != actual.size || sent.isEmpty()) return null
        val result = mutableListOf<Word>()
        var cursor = 0.0
        for ((index, interval) in actual.withIndex()) {
            val start = interval.start
            val end = interval.end
            if (!start.isFinite() || !end.isFinite() || start < cursor || end < start || end > duration + 1e-6) {
                return null
            }
            val limit = minOf(duration, actual.getOrNull(index + 1)?.start ?: duration)
            val adjusted = maxOf(end.coerceAtMost(duration), start + .04)
            if (!limit.isFinite() || adjusted > limit || start < 0) return null
            result += Word(sent[index], start, adjusted)
            cursor = adjusted
        }
        return result
    }
}
