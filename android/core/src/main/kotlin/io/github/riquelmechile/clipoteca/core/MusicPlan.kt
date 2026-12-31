package io.github.riquelmechile.clipoteca.core

import kotlin.math.*
import kotlin.random.Random

interface MusicSource {
    val sampleCount: Int
    fun fill(start: Int, destination: FloatArray, count: Int = destination.size)
}

data class VoiceWindow(val start: Double, val end: Double)
data class ScoreScene(val beats: Int, val type: String, val voice: List<VoiceWindow> = emptyList())
enum class Layer { PAD, CHORD, BASS, MELODY, FILL, KICK, SNARE, HAT, ACCENT, RISE }
data class NoteEvent(
    val layer: Layer, val start: Int, val duration: Int, val midi: Int,
    val intensity: Double, val brightness: Double,
)
data class ScoreBar(val scene: Int, val start: Int, val beats: Int, val degree: Int, val notes: List<Int>)
data class ScoreSection(val scene: Int, val form: String, val energy: Double)
data class MusicPlan(
    val genre: String, val bpm: Int, val seed: Int, val tonic: Int, val mode: String,
    val tempo: String, val sampleCount: Int, val sections: List<ScoreSection>,
    val bars: List<ScoreBar>, val events: List<NoteEvent>,
) {
    val keyName get() = listOf("Do", "Do♯", "Re", "Mi♭", "Mi", "Fa", "Fa♯", "Sol",
        "La♭", "La", "Si♭", "Si")[tonic % 12]
}

object MusicComposer {
    private const val RATE = 48000
    private fun frame(s: Double) = (s * RATE).roundToInt()
    fun voiceWindows(start: Double, duration: Double, end: Double, words: List<Word>): List<VoiceWindow> {
        val stop = min(end, start + duration)
        if (stop <= start) return emptyList()
        val result = mutableListOf<VoiceWindow>()
        var from = start
        var last = start
        for (word in words.sortedBy { it.start }) {
            val at = (start + word.start).coerceIn(start, stop)
            if (at - last >= 0.6) {
                if (last > from) result += VoiceWindow(from, last)
                from = at
            }
            last = max(last, (start + word.end).coerceIn(start, stop))
        }
        if (stop - last >= 0.6 && words.isNotEmpty()) {
            if (last > from) result += VoiceWindow(from, last)
        } else if (stop > from) result += VoiceWindow(from, stop)
        return result
    }

    fun compose(genre: String, bpm: Int, seed: Int, scenes: List<ScoreScene>): MusicPlan {
        require(genre in listOf("lofi", "epic", "ambient", "upbeat") && bpm > 0)
        require(scenes.isNotEmpty() && scenes.all { it.beats > 0 })
        val random = Random(seed)
        val tonic = listOf(48, 50, 52, 53, 55, 57, 58)[random.nextInt(7)]
        val minor = genre == "lofi" || genre == "epic"
        val variant = random.nextBoolean()
        val mode = when (genre) {
            "lofi" -> if (variant) "dórico" else "menor natural"
            "epic" -> if (variant) "menor armónico" else "menor natural"
            "ambient" -> if (variant) "lidio" else "mayor"
            else -> if (variant) "mixolidio" else "mayor"
        }
        val scale = when (mode) {
            "dórico" -> listOf(0, 2, 3, 5, 7, 9, 10)
            "menor armónico" -> listOf(0, 2, 3, 5, 7, 8, 11)
            "menor natural" -> listOf(0, 2, 3, 5, 7, 8, 10)
            "lidio" -> listOf(0, 2, 4, 6, 7, 9, 11)
            "mixolidio" -> listOf(0, 2, 4, 5, 7, 9, 10)
            else -> listOf(0, 2, 4, 5, 7, 9, 11)
        }
        val bank = if (minor) listOf(listOf(1, 6, 3, 7), listOf(1, 4, 6, 5),
            listOf(1, 7, 6, 7), listOf(6, 7, 1, 1)) else
            listOf(listOf(1, 5, 6, 4), listOf(1, 4, 6, 5), listOf(6, 4, 1, 5), listOf(1, 6, 4, 5))
        val progressions = bank.shuffled(random).take(2)
        val motif = List(random.nextInt(4, 7)) { random.nextInt(7) }
        val rhythm = motif.map { if (random.nextBoolean()) 0.5 else 1.0 }
        val range = when (genre) {
            "lofi" -> 60..95
            "ambient" -> 60..90
            "epic" -> 80..130
            else -> 100..130
        }
        val tempo = if (bpm > range.last) "medio" else if (bpm < range.first) "doble" else "normal"
        val beat = 60.0 / bpm
        val totalBeats = scenes.sumOf { it.beats }
        val total = totalBeats * beat
        val limit = frame(total)
        val starts = scenes.runningFold(0) { sum, scene -> sum + scene.beats }
        val climax = scenes.indices.first { starts[it + 1] >= totalBeats * 0.65 }
        val sections = mutableListOf<ScoreSection>()
        val bars = mutableListOf<ScoreBar>()
        val events = mutableListOf<NoteEvent>()
        var previous = listOf(55, 60, 64)
        var appearance = 0
        fun pitch(degree: Int): Int = tonic + scale[Math.floorMod(degree, 7)] + 12 * Math.floorDiv(degree, 7)
        fun voicing(degree: Int): List<Int> {
            val root = degree - 1
            val base = mutableListOf(pitch(root), pitch(root + 2), pitch(root + 4))
            if (degree == 5) base[1] = base[0] + 4
            if (genre == "lofi") base += pitch(root + 6)
            if (genre == "ambient") base += pitch(root + 8)
            val candidates = base.indices.flatMap { inversion ->
                val rotated = base.drop(inversion) + base.take(inversion).map { it + 12 }
                (-2..1).map { octave -> rotated.map { it + octave * 12 } }
            }.filter { it.all { n -> n in 48..72 } }
            return candidates.minByOrNull { notes ->
                notes.sumOf { n -> previous.minOf { abs(n - it) } }
            } ?: base.map { 48 + Math.floorMod(it, 12) }.sorted()
        }
        for ((index, scene) in scenes.withIndex()) {
            val begin = starts[index] * beat
            val end = starts[index + 1] * beat
            val final = index == scenes.lastIndex
            val energy = when {
                scenes.size <= 2 -> 0.55
                index <= climax -> 0.22 + 0.72 * index / max(1, climax)
                else -> 0.94 - 0.62 * (index - climax) / max(1, scenes.lastIndex - climax)
            }
            val section = if (index == 0) "intro" else if (final) "outro"
                else if (((index - 1) / 2) % 2 == 0) "A" else "B"
            sections += ScoreSection(index, section, energy)
            val windows = scene.voice.map { frame(it.start) to frame(it.end) }
            val soundEnd = if (final) max(begin, total - 0.10) else end
            fun emit(layer: Layer, at: Double, duration: Double, midi: Int, gain: Double, bright: Double) {
                val s = frame(max(begin, at))
                val e = min(frame(min(soundEnd, at + duration)), limit)
                if (e <= s) return
                val spoken = windows.any { s < it.second && e > it.first }
                if (spoken && (layer == Layer.MELODY || layer == Layer.FILL)) return
                val soft = spoken && (layer == Layer.SNARE || layer == Layer.HAT)
                events += NoteEvent(layer, s, e - s, midi, gain * if (soft) 0.5 else 1.0, bright)
            }
            fun phrase(at: Double, stop: Double, chord: List<Int>, layer: Layer) {
                val transform = appearance++ % 4
                var cursor = at
                val count = if (layer == Layer.FILL) min(4, motif.size) else motif.size
                for (j in 0 until count) {
                    val span = if (layer == Layer.FILL) (stop - at) / count
                        else rhythm[j] * beat * if (transform == 3) 2 else 1
                    if (cursor + span > stop + 1e-8) break
                    val d = if (transform == 2) 6 - motif[j] else motif[j]
                    val n = if (rhythm[j] == 1.0 || j == count - 1)
                        chord[j % chord.size] + 12 else pitch(d) + 12
                    val shifted = if (transform == 1 && rhythm[j] != 1.0 && j != count - 1)
                        n + chord.first() - tonic else n
                    emit(layer, cursor, span * if (layer == Layer.FILL) 1.0 else 0.88,
                        shifted.coerceIn(60, 88), 0.42, 0.55)
                    cursor += span
                }
            }
            if (index > 0) emit(Layer.ACCENT, begin, 0.4, tonic + 24, energy * 0.6, 0.65)
            val finalBeat = if (final) max(0, scene.beats - ceil(1.6 / beat).toInt()) else scene.beats
            var local = 0
            var bar = 0
            while (local < scene.beats) {
                var span = min(4, scene.beats - local)
                if (final && local < finalBeat && local + span > finalBeat) span = finalBeat - local
                val ending = final && local >= finalBeat
                if (ending) span = scene.beats - local
                val a = begin + local * beat
                val d = span * beat
                val progression = progressions[((max(0, index - 1) / 2) + bar / 8) % 2]
                val degree = when {
                    ending -> 1
                    final && local + span == finalBeat -> 5
                    !final && local + span == scene.beats && span < 4 -> 5
                    local == 0 && index > 0 && bars.last().degree == 5 -> 1
                    local == 0 && index > 0 && progression[bar % 4] == bars.last().degree ->
                        progression.firstOrNull { it != bars.last().degree } ?: 4
                    else -> progression[bar % 4]
                }
                val chord = voicing(degree)
                previous = chord
                bars += ScoreBar(index, frame(a), span, degree, chord)
                for (n in chord) {
                    emit(Layer.PAD, a, d, n, 0.36 + 0.16 * energy, 0.30)
                    if (energy >= 0.35 && genre != "ambient") {
                        val step = when (genre) {
                            "epic" -> 0.5
                            "upbeat" -> 1.0
                            else -> span.toDouble()
                        }
                        var b = if (genre == "upbeat") 0.5 else 0.0
                        while (b < span) {
                            emit(Layer.CHORD, a + b * beat, min(step * beat * 0.85, d - b * beat),
                                n, 0.30, 0.32)
                            b += step
                        }
                    }
                }
                val root = pitch(degree - 1) - 12
                if (energy > 0.7 && genre != "ambient" && !ending) {
                    repeat(span * 2) { b ->
                        emit(Layer.BASS, a + b * beat / 2, beat * 0.40,
                            root + if (b % 4 == 3) 7 else 0, 0.48, 0.28)
                    }
                } else emit(Layer.BASS, a, d * 0.94, root, 0.40, 0.25)
                if (!ending && genre != "ambient") {
                    for (b in 0 until span) {
                        val at = a + b * beat
                        if (energy >= 0.35 && (b == 0 || (tempo != "medio" &&
                                genre == "upbeat") || (energy > 0.7 && b == 2))) {
                            emit(Layer.KICK, at, 0.23, 32, energy * 0.7, 0.4)
                        }
                        if (energy >= 0.35 && genre != "epic" &&
                            (if (tempo == "medio") b == 2 else b % 2 == 1)) {
                            emit(Layer.SNARE, at, 0.12, 45, energy * 0.4, 0.5)
                        }
                        if (genre != "epic") {
                            val divisions = if (tempo == "doble") 4 else 2
                            repeat(divisions) { h ->
                                val off = if (genre == "lofi" && divisions == 2 && h == 1) 0.58
                                    else h.toDouble() / divisions
                                emit(Layer.HAT, at + off * beat, 0.055, 80, energy * 0.25, 0.6)
                            }
                        }
                    }
                }
                if (!ending && energy >= 0.35 && windows.none { frame(a) < it.second && frame(a + d) > it.first }) {
                    phrase(a, a + d, chord, Layer.MELODY)
                }
                local += span
                bar++
            }
            if (index + 1 == climax && genre != "ambient") {
                emit(Layer.RISE, max(begin, end - 4 * beat), min(4 * beat, end - begin),
                    42, 0.48, 0.7)
            }
            val lastVoice = scene.voice.maxOfOrNull { it.end } ?: begin
            val tail = max(begin, lastVoice + 0.05)
            if (!final && end - lastVoice >= 0.5) phrase(tail, end, previous, Layer.FILL)
            if (final && soundEnd > tail + 0.05) {
                emit(Layer.MELODY, tail, soundEnd - tail, tonic + 12, 0.48, 0.4)
            }
        }
        return MusicPlan(genre, bpm, seed, tonic, mode, tempo, limit, sections, bars, events.sortedBy { it.start })
    }
}

class VoiceGain {
    private var squares = 0.0
    private var count = 0L
    private var peak = 0.0
    fun add(sample: Float) {
        val value = abs(sample.toDouble())
        peak = max(peak, value)
        if (value > 0.003) {
            squares += value * value
            count++
        }
    }
    fun gain(): Double {
        if (count == 0L) return 1.0
        return min((0.1 / sqrt(squares / count)).coerceIn(10.0.pow(-0.6), 10.0.pow(0.6)), 0.95 / peak)
    }
}

