package io.github.riquelmechile.clipoteca.core

import kotlin.math.*

/** Stateful block synthesizer. Only the event list grows with the duration. */
class MusicSynth(
    private val plan: MusicPlan, private val check: () -> Unit = {},
    override val sampleCount: Int = plan.sampleCount,
) : MusicSource {
    private companion object {
        const val RATE = 48000
        const val SIZE = 2048
        val sine = table { sin(it) }
        val triangle = table { 2 / PI * asin(sin(it)) }
        val saw = table { x -> (1..24).sumOf { sin(it * x) / it } * -0.57 }
        val square = table { x -> (1..23 step 2).sumOf { sin(it * x) / it } * 0.9 }
        val pad = table { sin(it) * 0.75 + sin(it * 2) * 0.18 + sin(it * 3) * 0.07 }
        fun table(f: (Double) -> Double) = DoubleArray(SIZE + 1) { f(it * 2 * PI / SIZE) }
        fun wave(table: DoubleArray, phase: Double): Double {
            val i = phase.toInt()
            return table[i] + (table[i + 1] - table[i]) * (phase - i)
        }
        fun advance(phase: Double, step: Double): Double {
            val p = phase + step
            return if (p >= SIZE) p - SIZE else p
        }
    }
    private inner class Voice(val event: NoteEvent) {
        private val layer = event.layer
        private val step = 440.0 * 2.0.pow((event.midi - 69) / 12.0) * SIZE / RATE
        private val cutoff = 1 - exp(-2 * PI * (180 + event.brightness * 3100) / RATE)
        // Whatever sounds until the end of the piece fades for a second: that is the ending.
        private val closing = event.start + event.duration >= plan.sampleCount - 4802
        private val release = min(event.duration / 2 + 1,
            if (closing) 48000 else if (layer == Layer.PAD) 12000 else 4800)
        // A rise swells for its whole length; every other voice has a short attack.
        private val attack = if (layer == Layer.RISE) max(1, event.duration - release) else
            min(event.duration / 3 + 1, when (layer) {
                Layer.PAD -> 12000
                Layer.CHORD -> if (plan.genre == "epic") 1400 else 260
                else -> 120
            })
        private val decay = exp(-1.0 / (RATE * when (layer) {
            Layer.KICK -> 0.08
            Layer.SNARE -> 0.045
            Layer.HAT -> 0.018
            Layer.MELODY, Layer.FILL -> 0.4
            Layer.ACCENT -> if (plan.genre == "ambient") 0.22 else 0.11
            else -> 1.2
        }))
        private var envelope = 1.0
        private var sweep = 1.0
        private var phase = 0.0
        private var second = 0.0
        private var third = 0.0
        private var low = 0.0
        private var age = 0
        private var rng = (plan.seed xor event.start xor (event.midi shl 16) xor layer.ordinal) or 1
        private fun noise(): Double {
            rng = rng xor (rng shl 13)
            rng = rng xor (rng ushr 17)
            rng = rng xor (rng shl 5)
            return rng / 2147483648.0
        }
        fun next(): Double {
            val edge = min(1.0, min(age.toDouble() / attack, (event.duration - age).toDouble() / release))
            val raw = when (layer) {
                Layer.PAD -> (wave(pad, phase) + wave(pad, second) + wave(pad, third)) / 3
                Layer.CHORD -> if (plan.genre == "epic") wave(saw, phase)
                    else wave(sine, phase) * 0.8 + wave(sine, second) * envelope * 0.2
                Layer.BASS -> wave(if (plan.genre == "ambient") sine else triangle, phase)
                Layer.MELODY, Layer.FILL -> when (plan.genre) {
                    "epic" -> wave(saw, phase) * 0.65 + wave(saw, second) * 0.35
                    "upbeat" -> wave(square, phase)
                    else -> wave(sine, phase) * 0.75 + wave(sine, second) * 0.25 * envelope
                }
                Layer.KICK -> wave(sine, phase)
                Layer.SNARE -> noise() * 0.8 + wave(sine, phase) * 0.2
                Layer.HAT, Layer.RISE -> noise()
                Layer.ACCENT -> if (plan.genre == "ambient") wave(sine, phase)
                    else noise() * 0.4 + wave(sine, phase) * 0.6
            }
            phase = advance(phase, if (layer == Layer.KICK) step * (1 + 4 * sweep) else step)
            second = advance(second, step * when (layer) {
                Layer.PAD -> 1.002313
                Layer.CHORD -> 2.0
                Layer.MELODY, Layer.FILL -> if (plan.genre == "epic") 2.0 else 2.71
                else -> 1.0
            })
            third = advance(third, step * 0.997692)
            sweep *= 0.9991
            low += cutoff * (raw - low)
            val signal = if (layer == Layer.HAT || layer == Layer.RISE) raw - low else low
            val dynamic = when (layer) {
                Layer.KICK, Layer.SNARE, Layer.HAT, Layer.MELODY, Layer.FILL, Layer.ACCENT -> envelope
                Layer.CHORD -> 0.6 + 0.4 * envelope
                else -> 1.0
            }
            envelope *= decay
            age++
            return signal * edge * dynamic * event.intensity * when (layer) {
                Layer.PAD -> 0.19
                Layer.BASS -> 0.32
                Layer.CHORD -> 0.18
                Layer.KICK -> 0.45
                Layer.HAT -> 0.22
                Layer.SNARE -> 0.75
                Layer.ACCENT -> 0.42
                else -> 0.28
            }
        }
    }

    private class Delay(size: Int) {
        val data = DoubleArray(size)
        var pos = 0
        fun comb(input: Double, feedback: Double): Double {
            val out = data[pos]
            data[pos] = input + out * feedback
            if (++pos == data.size) pos = 0
            return out
        }
        fun allpass(input: Double): Double {
            val out = data[pos]
            val result = out - input * 0.5
            data[pos] = input + result * 0.5
            if (++pos == data.size) pos = 0
            return result
        }
    }
    private val combs = arrayOf(Delay(1423), Delay(1559), Delay(1747), Delay(1999))
    private val passes = arrayOf(Delay(337), Delay(113))
    private val wet = when (plan.genre) {
        "ambient", "epic" -> 0.25
        "lofi" -> 0.16
        else -> 0.09
    }
    private val voices = ArrayList<Voice>(48)
    private var position = 0
    private var nextEvent = 0
    override fun fill(start: Int, destination: FloatArray, count: Int) {
        require(start == position && count in 0..destination.size && start <= sampleCount - count)
        check()
        for (i in 0 until count) {
            while (nextEvent < plan.events.size && plan.events[nextEvent].start <= position) {
                voices.add(Voice(plan.events[nextEvent++]))
            }
            var dry = 0.0
            var j = 0
            while (j < voices.size) {
                val voice = voices[j]
                if (position >= voice.event.start + voice.event.duration) {
                    voices[j] = voices.last()
                    voices.removeAt(voices.lastIndex)
                } else {
                    dry += voice.next()
                    j++
                }
            }
            var echo = 0.0
            val remaining = sampleCount - position
            // Shorten only the reverb tail near the ending, not the dry mix.
            val tail = ((remaining - 960) / 4800.0).coerceIn(0.0, 1.0)
            for (comb in combs) echo += comb.comb(dry * 0.25, 0.65 * tail)
            for (pass in passes) echo = pass.allpass(echo)
            val sum = dry + wet * echo * tail
            destination[i] = (sum / (1 + abs(sum) / 0.89)).toFloat()
            position++
        }
    }
}

