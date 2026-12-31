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
    private const val PAD_OVERLAP = 0.25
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
        // A steady bed: the same layers from start to end, whatever the cuts are. The cuts still
        // fall on a beat because every scene lasts a whole number of beats.
        val energy = 0.55
        val sections = scenes.indices.map { ScoreSection(it, "fondo", energy) }
        val windows = scenes.flatMap { it.voice }.map { frame(it.start) to frame(it.end) }
        val soundEnd = max(0.0, total - 0.10)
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
        fun emit(layer: Layer, at: Double, duration: Double, midi: Int, gain: Double, bright: Double) {
            val s = frame(max(0.0, at))
            val e = min(frame(min(soundEnd, at + duration)), limit)
            if (e <= s) return
            if (layer == Layer.MELODY && windows.any { s < it.second && e > it.first }) return
            events += NoteEvent(layer, s, e - s, midi, gain, bright)
        }
        fun phrase(at: Double, stop: Double, chord: List<Int>) {
            val transform = appearance++ % 4
            var cursor = at
            for (j in motif.indices) {
                val span = rhythm[j] * beat * if (transform == 3) 2 else 1
                if (cursor + span > stop + 1e-8) break
                val d = if (transform == 2) 6 - motif[j] else motif[j]
                val n = if (rhythm[j] == 1.0 || j == motif.lastIndex)
                    chord[j % chord.size] + 12 else pitch(d) + 12
                val shifted = if (transform == 1 && rhythm[j] != 1.0 && j != motif.lastIndex)
                    n + chord.first() - tonic else n
                emit(Layer.MELODY, cursor, span * 0.88, shifted.coerceIn(60, 88), 0.42, 0.55)
                cursor += span
            }
        }
        // The last chord rings for at least 1.6 s and the bar before it is the dominant.
        val finalBeat = max(0, totalBeats - ceil(1.6 / beat).toInt())
        var local = 0
        var bar = 0
        while (local < totalBeats) {
            var span = min(4, totalBeats - local)
            if (local < finalBeat && local + span > finalBeat) span = finalBeat - local
            val ending = local >= finalBeat
            if (ending) span = totalBeats - local
            val a = local * beat
            val d = span * beat
            val degree = when {
                ending -> 1
                local + span == finalBeat -> 5
                else -> progressions[(bar / 8) % 2][bar % 4]
            }
            val chord = voicing(degree)
            previous = chord
            val scene = starts.indexOfLast { it <= local }.coerceAtMost(scenes.lastIndex)
            bars += ScoreBar(scene, frame(a), span, degree, chord)
            for (n in chord) {
                // A pad overlaps the next bar by its release, so the bed never dips at a bar line.
                emit(Layer.PAD, a, d + PAD_OVERLAP, n, 0.36 + 0.16 * energy, 0.30)
                if (genre == "ambient") continue
                if (ending) {
                    emit(Layer.CHORD, a, d, n, 0.30, 0.32)
                    continue
                }
                val step = when (genre) {
                    "epic" -> 0.5
                    "upbeat" -> 1.0
                    else -> span.toDouble()
                }
                var b = if (genre == "upbeat") 0.5 else 0.0
                while (b < span) {
                    emit(Layer.CHORD, a + b * beat, min(step * beat * 0.85, d - b * beat), n, 0.30, 0.32)
                    b += step
                }
            }
            // Legato bass: each note overlaps the next one by its release.
            emit(Layer.BASS, a, if (ending) d else d + 0.1, pitch(degree - 1) - 12, 0.40, 0.25)
            if (!ending && genre != "ambient") {
                for (b in 0 until span) {
                    val at = a + b * beat
                    if (b == 0 || (tempo != "medio" && genre == "upbeat")) {
                        emit(Layer.KICK, at, 0.23, 32, energy * 0.7, 0.4)
                    }
                    if (genre != "epic" && (if (tempo == "medio") b == 2 else b % 2 == 1)) {
                        emit(Layer.SNARE, at, 0.12, 45, energy * 0.28, 0.5)
                    }
                    if (genre != "epic") {
                        val divisions = if (tempo == "doble") 4 else 2
                        repeat(divisions) { h ->
                            val off = if (genre == "lofi" && divisions == 2 && h == 1) 0.58
                                else h.toDouble() / divisions
                            emit(Layer.HAT, at + off * beat, 0.055, 80, energy * 0.18, 0.6)
                        }
                    }
                }
            }
            // The motif only plays in a bar where nobody speaks.
            if (!ending && windows.none { frame(a) < it.second && frame(a + d) > it.first }) phrase(a, a + d, chord)
            local += span
            bar++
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
        // -16 dBFS RMS: with the mixer's 0.05 threshold the bed sits about 17 dB under the voice.
        return min((0.16 / sqrt(squares / count)).coerceIn(10.0.pow(-0.6), 10.0.pow(0.6)), 0.95 / peak)
    }
}

