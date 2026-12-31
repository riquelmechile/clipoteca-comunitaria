package io.github.riquelmechile.clipoteca.core

import java.text.Normalizer
import java.util.Locale
import kotlinx.serialization.json.*

/** Byte-level CLIP BPE; no padding or attention mask. */
class ClipTokenizer(json: String) {
    private val model = Json.parseToJsonElement(json).jsonObject.getValue("model").jsonObject
    private val vocab = model.getValue("vocab").jsonObject.mapValues { it.value.jsonPrimitive.long }
    private val ranks = model.getValue("merges").jsonArray.mapIndexed { i, value ->
        value.jsonPrimitive.content to i
    }.toMap()
    private val start = vocab.getValue("<|startoftext|>")
    private val end = vocab.getValue("<|endoftext|>")

    fun encode(text: String): LongArray {
        val normalized = Normalizer.normalize(text, Normalizer.Form.NFC)
            .replace(Regex("[\\s\\p{Z}]+"), " ").trim().lowercase(Locale.ROOT)
        val result = mutableListOf(start)
        for (match in pieces.findAll(normalized)) {
            val piece = match.value
            if (piece == "<|startoftext|>" || piece == "<|endoftext|>") {
                result += vocab.getValue(piece)
            } else {
                var symbols = piece.toByteArray(Charsets.UTF_8).map { bytes[it.toInt() and 255].toString() }
                symbols = symbols.dropLast(1) + (symbols.last() + "</w>")
                while (symbols.size > 1) {
                    var best = Int.MAX_VALUE
                    var left = ""
                    var right = ""
                    for (i in 0 until symbols.lastIndex) {
                        val rank = ranks[symbols[i] + " " + symbols[i + 1]] ?: continue
                        if (rank < best) {
                            best = rank
                            left = symbols[i]
                            right = symbols[i + 1]
                        }
                    }
                    if (best == Int.MAX_VALUE) break
                    val merged = mutableListOf<String>()
                    var i = 0
                    while (i < symbols.size) {
                        if (i < symbols.lastIndex && symbols[i] == left && symbols[i + 1] == right) {
                            merged += left + right
                            i += 2
                        } else merged += symbols[i++]
                    }
                    symbols = merged
                }
                result += symbols.map { vocab[it] ?: end }
            }
            if (result.size >= 77) break
        }
        result += end
        return result.take(77).toLongArray()
    }

    private companion object {
        val pieces = Regex("<\\|startoftext\\|>|<\\|endoftext\\|>|'s|'t|'re|'ve|'m|'ll|'d|" +
            "[\\p{L}]+|[\\p{N}]|[^\\s\\p{L}\\p{N}]+")
        val bytes = CharArray(256).also { table ->
            var next = 256
            for (i in table.indices) {
                table[i] = if (i in 33..126 || i in 161..172 || i in 174..255) i.toChar() else (next++).toChar()
            }
        }
    }
}
