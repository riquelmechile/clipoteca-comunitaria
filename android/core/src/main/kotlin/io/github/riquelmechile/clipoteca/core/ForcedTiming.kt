package io.github.riquelmechile.clipoteca.core

data class AlignmentWord(val text: String, val start: Double, val end: Double)

object ForcedTiming {
    private const val FRAME_SLACK = .05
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
            if (!start.isFinite() || !interval.end.isFinite() || start < 0 || start < cursor - 1e-6 ||
                interval.end < start || interval.end > duration + FRAME_SLACK) {
                return null
            }
            // The aligner counts in 10 ms frames, so its last boundary may fall just past the audio.
            val end = interval.end.coerceAtMost(duration)
            val limit = minOf(duration, actual.getOrNull(index + 1)?.start ?: duration)
            // A very short word is stretched to 40 ms only as far as the next word allows.
            val adjusted = maxOf(end, minOf(start + .04, limit))
            if (!limit.isFinite() || adjusted < start) return null
            result += Word(sent[index], start, adjusted)
            cursor = adjusted
        }
        return result
    }
}
