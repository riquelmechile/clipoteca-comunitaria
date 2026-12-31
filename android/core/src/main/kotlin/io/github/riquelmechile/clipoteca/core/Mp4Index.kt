package io.github.riquelmechile.clipoteca.core

/** Bounded ISO BMFF top-level scan; malformed or unknown media is left to the platform. */
object Mp4Index {
    fun fragmentedWithoutIndex(length: Long, read: (position: Long, target: ByteArray) -> Int): Boolean {
        data class Box(val type: String, val data: Long, val end: Long)
        fun box(position: Long, limit: Long): Box? {
            if (position < 0 || limit - position < 8) return null
            val header = ByteArray(8)
            if (read(position, header) != 8) return null
            if (header.drop(4).any { (it.toInt() and 255) !in 32..126 }) return null
            fun unsigned(bytes: ByteArray, count: Int): Long {
                var value = 0L
                for (i in 0 until count) value = (value shl 8) or (bytes[i].toLong() and 255L)
                return value
            }
            var size = unsigned(header, 4)
            var width = 8L
            if (size == 1L) {
                if (limit - position < 16) return null
                val extended = ByteArray(8)
                if (read(position + 8, extended) != 8 || extended[0] < 0) return null
                size = unsigned(extended, 8)
                width = 16
            } else if (size == 0L) size = limit - position
            if (size < width || size > limit - position) return null
            return Box(header.copyOfRange(4, 8).decodeToString(), position + width, position + size)
        }
        var position = 0L
        var indexed = false
        var extendedMovie = false
        repeat(64) {
            if (position >= length) return false
            val item = box(position, length) ?: return false
            when (item.type) {
                "sidx" -> indexed = true
                "moov" -> if (item.end - position <= 1_048_576) {
                    var child = item.data
                    while (child < item.end) {
                        val nested = box(child, item.end) ?: return false
                        if (nested.type == "mvex") extendedMovie = true
                        child = nested.end
                    }
                }
                "moof" -> return !indexed
                "mdat" -> return extendedMovie && !indexed
            }
            position = item.end
        }
        return false
    }
}
