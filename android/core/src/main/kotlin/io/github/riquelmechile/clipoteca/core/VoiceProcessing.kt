package io.github.riquelmechile.clipoteca.core

import java.io.DataInputStream
import java.io.DataOutputStream
import java.security.MessageDigest
import kotlin.math.roundToInt
import kotlin.math.sqrt

data class TrimmedVoice(val pcm: Pcm, val removedSeconds: Double)
data class CaptionTiming(val words: List<Word>, val warning: Boolean)

object VoiceProcessing {
    fun trim(pcm: Pcm): TrimmedVoice {
        val samples = pcm.samples
        val rate = pcm.rate
        val window = (rate * 0.01).roundToInt().coerceAtLeast(1)
        var first = -1
        var last = -1
        for (i in samples.indices step window) {
            val end = minOf(i + window, samples.size)
            var sum = 0.0
            for (j in i until end) sum += samples[j].toDouble() * samples[j]
            if (sqrt(sum / (end - i)) >= 0.008) {
                if (first < 0) first = i
                last = end
            }
        }
        if (first < 0) return TrimmedVoice(Pcm(FloatArray(0), rate), pcm.seconds)
        val start = (first - (rate * 0.1).roundToInt()).coerceAtLeast(0)
        val end = (last + (rate * 0.08).roundToInt()).coerceAtMost(samples.size)
        val result = samples.copyOfRange(start, end)
        val fade = minOf(result.size, (rate * 0.004).roundToInt())
        for (i in 0 until fade) result[i] *= if (fade == 1) 0f else i.toFloat() / (fade - 1)
        val duration = result.size.toDouble() / rate
        val offset = start.toDouble() / rate
        val words = pcm.words.map {
            it.copy(start = (it.start - offset).coerceIn(0.0, duration),
                end = (it.end - offset).coerceIn(0.0, duration))
        }
        return TrimmedVoice(Pcm(result, rate, words), (samples.size - result.size).toDouble() / rate)
    }

    fun captions(original: String, spoken: SpokenText, pcm: Pcm, expectsWords: Boolean): CaptionTiming {
        val tokens = TextNorm.words(original)
        val countValid = spoken.counts.size == tokens.size &&
            spoken.counts.sum() == TextNorm.words(spoken.text).size
        val realValid = countValid && pcm.words.isNotEmpty() && pcm.words.size == spoken.counts.sum()
        if (realValid) {
            var index = 0
            var cursor = 0.0
            return CaptionTiming(tokens.mapIndexed { i, text ->
                val count = spoken.counts[i]
                if (count == 0) Word(text, cursor, cursor) else {
                    val first = pcm.words[index]
                    index += count
                    cursor = pcm.words[index - 1].end
                    Word(text, first.start, cursor)
                }
            }, false)
        }
        val warning = expectsWords || !countValid
        val weights = if (!warning && spoken.weights.size == tokens.size) {
            spoken.weights.map { it.coerceAtLeast(1) }
        } else List(tokens.size) { 1 }
        val total = weights.sum().coerceAtLeast(1)
        var offset = 0
        return CaptionTiming(tokens.mapIndexed { i, text ->
            val start = pcm.seconds * offset / total
            offset += weights[i]
            Word(text, start, pcm.seconds * offset / total)
        }, warning)
    }
}

object VoiceLineFormat {
    const val VERSION = "2"
    private const val MAX_BYTES = 200L * 1024 * 1024

    fun key(
        text: String, lang: String, voice: String, speed: Double, steps: Int,
        engine: String, model: String, version: String = VERSION
    ): String {
        val fields = listOf(text, lang, voice, speed.toString(), steps.toString(), engine, model, version)
        val digest = MessageDigest.getInstance("SHA-256")
        for (field in fields) {
            val bytes = field.toByteArray(Charsets.UTF_8)
            digest.update(bytes.size.toString().toByteArray(Charsets.US_ASCII))
            digest.update(0.toByte())
            digest.update(bytes)
        }
        return digest.digest().joinToString("") { "%02x".format(it.toInt() and 255) }
    }

    fun write(out: DataOutputStream, value: TrimmedVoice) {
        val pcm = value.pcm
        out.writeUTF(VERSION)
        out.writeInt(pcm.rate)
        out.writeDouble(value.removedSeconds)
        out.writeInt(pcm.samples.size)
        out.writeInt(pcm.words.size)
        pcm.samples.forEach { out.writeFloat(it) }
        pcm.words.forEach {
            out.writeUTF(it.text)
            out.writeDouble(it.start)
            out.writeDouble(it.end)
        }
    }

    fun read(input: DataInputStream, size: Long): TrimmedVoice {
        require(size in 1..MAX_BYTES && input.readUTF() in listOf("1", VERSION))
        val rate = input.readInt()
        val removed = input.readDouble()
        val count = input.readInt()
        val n = input.readInt()
        require(rate in 1..192000 && removed.isFinite() && removed >= 0 &&
            count > 0 && count.toLong() * 4 + n.toLong() * 18 + 23 <= size && n in 0..10000)
        val samples = FloatArray(count) { input.readFloat().also { require(it.isFinite()) } }
        val duration = count.toDouble() / rate
        val words = List(n) {
            val text = input.readUTF()
            val start = input.readDouble()
            val end = input.readDouble()
            require(text.isNotBlank() && start.isFinite() && end.isFinite() &&
                start >= 0 && end >= start && end <= duration + 0.1)
            Word(text, start, end)
        }
        require(input.read() == -1)
        return TrimmedVoice(Pcm(samples, rate, words), removed)
    }
}
