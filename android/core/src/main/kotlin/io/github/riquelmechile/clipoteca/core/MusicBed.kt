package io.github.riquelmechile.clipoteca.core

import kotlin.math.*
import kotlin.random.Random

/** Original score rendered in bounded, periodic mono layers; no audio assets or platform APIs. */
class MusicBed(
    mood: String,
    bpm: Int,
    total: Double,
    sceneStarts: List<Double>,
    private val check: () -> Unit = {},
) {
    companion object {
        const val RATE = 48000
        private const val MASTER = 0.8
        private fun frames(seconds: Double) = (seconds * RATE).roundToInt()
        private fun hz(midi: Int) = 440.0 * 2.0.pow((midi - 69) / 12.0)
        private fun triangle(phase: Double) = 2.0 / PI * asin(sin(phase))
        private fun square(phase: Double) = if (sin(phase) >= 0) 1.0 else -1.0
    }

    private data class Score(
        val kick: Double, val clap: Double, val hat: Double, val bass: Double,
        val lead: Double, val keys: Double, val chords: List<List<Int>>,
        val roots: List<Int>, val melody: List<Int>,
    )

    private val score = when (mood) {
        "upbeat" -> Score(1.0, 1.0, 0.06, 0.35, 0.07, 0.18,
            listOf(listOf(48, 52, 55, 60), listOf(43, 47, 50, 55),
                listOf(45, 48, 52, 57), listOf(41, 45, 48, 53)),
            listOf(36, 31, 33, 29), listOf(76, 79, 81, 79, 76, 74, 72, 74))
        "chill" -> Score(0.6, 0.0, 0.035, 0.28, 0.0, 0.24,
            listOf(listOf(45, 48, 52, 55), listOf(41, 45, 48, 52),
                listOf(48, 52, 55, 59), listOf(43, 47, 50, 54)),
            listOf(33, 29, 36, 31), listOf(76, 72, 74, 71, 72, 69, 71, 67))
        "epic" -> Score(1.0, 1.0, 0.05, 0.4, 0.05, 0.22,
            listOf(listOf(50, 53, 57, 62), listOf(46, 50, 53, 58),
                listOf(41, 45, 48, 53), listOf(48, 52, 55, 60)),
            listOf(38, 34, 29, 36), listOf(69, 74, 77, 76, 74, 72, 69, 72))
        else -> error("Estilo musical inválido")
    }

    init {
        require(bpm in 60..180 && total.isFinite() && total in 0.0..AppVideo.MAX_SECONDS + 0.001)
        require(sceneStarts.isNotEmpty() && sceneStarts.first() == 0.0)
        require(sceneStarts.all { it.isFinite() && it in 0.0..total })
        require(sceneStarts.zipWithNext().all { (a, b) -> a <= b })
    }

    val sampleCount = frames(total)
    private val beat = 60.0 / bpm
    private val period = frames(beat * 16)
    private val keysAndHat = FloatArray(period)
    private val rhythm = FloatArray(period)
    private val melody = FloatArray(period)
    private val intro = frames(sceneStarts.getOrNull(1) ?: 4 * beat)
    private val outro = frames(sceneStarts.last())
    private val cuts = sceneStarts.drop(1).map { frames(it) }.distinct()
    private val random = Random(0x434c4950)
    private val hitLead = frames(0.4)
    private val hitTail = frames(0.6)
    private val hit = FloatArray(hitLead + hitTail)
    private val closing = FloatArray(frames(2.1))
    private val closingStart = frames(max(0.0, total - 2.1))

    init {
        for (b in 0 until 16) {
            check()
            val at = b * beat
            val ch = b / 4
            if (mood != "chill" || b % 2 == 0) kick(at)
            if (b % 2 == 1 && score.clap > 0) clap(at)
            hat(at + beat / 2)
            bass(at + beat / 2, score.roots[ch], mood == "chill")
            if (b % 4 == 0) {
                chord(keysAndHat, at, score.chords[ch], beat * 3.5, 0.7, mood == "chill", true)
            }
            if (mood == "chill" && b % 2 == 1) {
                chord(melody, at, listOf(score.melody[b / 2]), beat * 0.9, 0.35, true, true)
            }
            if (score.lead > 0 && b % 2 == 0) {
                val offset = if (b % 4 == 0) 0.0 else beat / 2
                note(melody, at + offset, score.melody[b / 2], beat * 0.4, score.lead,
                    0.005, 0.12, 0.1, 0.1, true, false, true)
            }
        }
        chord(closing, 0.0, score.chords.first().map { it + 12 }, 1.9, 0.8, mood == "chill", false)
        accents()
    }

    private fun white() = random.nextDouble() * 2.0 - 1.0
    private fun alpha(hz: Double) = 1.0 - exp(-2 * PI * hz / RATE)
    private fun edge(t: Double, duration: Double, attack: Double, release: Double) =
        min(1.0, t / attack).coerceAtLeast(0.0) *
            min(1.0, (duration - t) / release).coerceAtLeast(0.0)

    private inline fun add(
        target: FloatArray, at: Double, duration: Double, gain: Double, wrap: Boolean = true,
        signal: (Double) -> Double,
    ) {
        val start = frames(at)
        for (i in 0 until frames(duration)) {
            val p = start + i
            if (!wrap && p >= target.size) break
            val index = if (wrap) p % target.size else p
            target[index] += (MASTER * gain * signal(i.toDouble() / RATE)).toFloat()
        }
    }

    private fun kick(at: Double) {
        var phase = 0.0
        add(rhythm, at, 0.3, score.kick) { t ->
            phase += 2 * PI * (hz(24) + 400 * exp(-t / 0.025)) / RATE
            sin(phase) * exp(-t / 0.075) * edge(t, 0.3, 0.001, 0.02)
        }
    }

    private fun clap(at: Double) {
        var low = 0.0
        var band = 0.0
        val highpass = alpha(1100.0)
        val lowpass = alpha(2500.0)
        add(rhythm, at, 0.12, 0.35 * score.clap) { t ->
            val noise = white()
            low += highpass * (noise - low)
            band += lowpass * (noise - low - band)
            band * 2.0 * exp(-t / 0.04) * edge(t, 0.12, 0.001, 0.012)
        }
    }

    private fun hat(at: Double) {
        var previous = 0.0
        add(keysAndHat, at, 0.05, 0.8 * score.hat) { t ->
            val noise = white()
            val high = (noise - previous) * 0.5
            previous = noise
            high * exp(-t / 0.018) * edge(t, 0.05, 0.001, 0.006)
        }
    }

    private fun bass(at: Double, midi: Int, soft: Boolean) =
        note(rhythm, at, midi, beat * 0.45, score.bass,
            0.005, 0.2, 0.4, 0.1, !soft, true, true)

    private fun chord(
        target: FloatArray, at: Double, notes: List<Int>, hold: Double,
        velocity: Double, soft: Boolean, wrap: Boolean,
    ) {
        for (midi in notes) {
            note(target, at, midi, hold, score.keys * velocity / sqrt(notes.size.toDouble()),
                if (soft) 0.05 else 0.005, 0.25, 0.15, 0.3, false, false, wrap)
        }
    }

    private fun note(
        target: FloatArray, at: Double, midi: Int, hold: Double, gain: Double,
        attack: Double, decay: Double, sustain: Double, release: Double,
        squared: Boolean, filtered: Boolean, wrap: Boolean,
    ) {
        val frequency = hz(midi)
        fun held(t: Double) = if (t < attack) t / attack else
            sustain + (1 - sustain) * exp(-(t - attack) / decay)
        var low = 0.0
        add(target, at, hold + release, gain, wrap) { t ->
            val phase = 2 * PI * frequency * t
            val raw = if (squared) square(phase) else triangle(phase)
            val wave = if (filtered) {
                val coefficient = alpha(120 + 500 * exp(-t / 0.15))
                low += coefficient * (raw - low)
                low
            } else raw
            val env = if (t < hold) held(t) else held(hold) * (1 - (t - hold) / release)
            wave * env.coerceAtLeast(0.0)
        }
    }

    private fun accents() {
        var pink = 0.0
        add(hit, 0.0, 0.4, 0.12, false) { t ->
            val noise = white()
            pink = 0.94 * pink + 0.06 * noise
            (pink * 2.5 + noise * 0.15) * edge(t, 0.4, 0.35, 0.05)
        }
        var previous = 0.0
        add(hit, 0.4, 0.6, 0.05 * 0.6, false) { t ->
            val noise = white()
            val high = (noise - previous) * 0.5
            previous = noise
            val metal = sin(2 * PI * 3971 * t) * sin(2 * PI * 5639 * t)
            (high + metal) * 0.5 * exp(-t / 0.18) * edge(t, 0.6, 0.001, 0.05)
        }
    }

    /**
     * Fill a caller-owned block at an absolute sample offset. Layers are circular (including tails),
     * so the 16-beat phrase repeats without resetting oscillator tails at its boundary.
     */
    fun fill(start: Int, destination: FloatArray, count: Int = destination.size) {
        require(start >= 0 && count in 0..destination.size && start <= sampleCount - count)
        check()
        val fade = frames(0.005)
        val endFade = frames(0.02)
        val activeCuts = cuts.filter { it - hitLead < start + count && it + hitTail > start }
        for (i in 0 until count) {
            val p = start + i
            val index = p % period
            val up = ((p - intro).toDouble() / fade).coerceIn(0.0, 1.0)
            val down = ((outro - p).toDouble() / fade).coerceIn(0.0, 1.0)
            var sample = keysAndHat[index] + rhythm[index] * up + melody[index] * up * down
            val close = p - closingStart
            if (close in closing.indices) sample += closing[close]
            for (cut in activeCuts) {
                val h = p - cut + hitLead
                if (h in hit.indices) sample += hit[h]
            }
            val envelope = min(p.toDouble() / fade, (sampleCount - 1 - p).toDouble() / endFade)
                .coerceIn(0.0, 1.0)
            destination[i] = (sample * envelope).coerceIn(-1.0, 1.0).toFloat()
        }
    }
}

/** Soft-knee RMS sidechain, persistent across blocks. Only the bed is compressed. */
class MusicMixer(private val volume: Double) {
    companion object {
        const val TARGET_LUFS = -14.0
        const val CEILING_DBTP = -1.5
        private const val THRESHOLD = 0.05
        private const val RATIO = 3.5
        private const val KNEE = 8.0
    }

    init { require(volume.isFinite() && volume in 0.0..1.0) }
    private var power = 0.0
    private val attack = exp(-1.0 / (MusicBed.RATE * 0.022))
    private val release = exp(-1.0 / (MusicBed.RATE * 0.420))
    private val thresholdDb = 20 * log10(THRESHOLD)

    fun gain(voice: Float): Double {
        val instant = voice.toDouble() * voice
        val coefficient = if (instant > power) attack else release
        power = coefficient * power + (1 - coefficient) * instant
        if (power <= 0.0) return 1.0
        val over = 10 * log10(power) - thresholdDb
        val reduction = when {
            over <= -KNEE / 2 -> 0.0
            over >= KNEE / 2 -> (1 - 1 / RATIO) * over
            else -> (1 - 1 / RATIO) * (over + KNEE / 2).pow(2) / (2 * KNEE)
        }
        return 10.0.pow(-reduction / 20)
    }

    fun mix(voice: Float, music: Float): Float = (voice + music * volume * gain(voice)).toFloat()
}
