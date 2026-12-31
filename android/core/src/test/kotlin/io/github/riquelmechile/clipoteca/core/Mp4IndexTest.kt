package io.github.riquelmechile.clipoteca.core

import java.nio.ByteBuffer
import kotlin.test.Test
import kotlin.test.assertEquals

class Mp4IndexTest {
    private fun box(type: String, size: Int = 8, payload: ByteArray = ByteArray(size - 8)): ByteArray =
        ByteBuffer.allocate(8 + payload.size).putInt(8 + payload.size).put(type.encodeToByteArray()).put(payload).array()
    private fun movie(size: Int, extended: Boolean): ByteArray {
        val payload = if (extended) box("mvhd", size - 16) + box("mvex") else box("mvhd", size - 8)
        return box("moov", size, payload)
    }
    private fun check(expected: Boolean, bytes: ByteArray) {
        assertEquals(expected, Mp4Index.fragmentedWithoutIndex(bytes.size.toLong()) { pos, target ->
            val count = minOf(target.size, bytes.size - pos.toInt()).coerceAtLeast(0)
            bytes.copyInto(target, 0, pos.toInt(), pos.toInt() + count)
            count
        })
    }
    @Test fun layouts() {
        check(true, box("ftyp", 28) + movie(797, true) + box("moof", 2104) + box("mdat"))
        check(true, box("ftyp") + box("uuid") + box("pdin") + movie(80, true) + box("moof") + box("mdat"))
        check(false, box("ftyp", 28) + movie(734, true) + box("sidx", 52) + box("moof", 792) + box("mdat"))
        check(false, box("ftyp", 32) + movie(3799, false) + box("free") + box("mdat"))
        check(false, box("ftyp") + box("free") + box("mdat") + movie(80, false))
        check(true, movie(80, true) + box("mdat"))
        val wide = ByteBuffer.allocate(16).putInt(1).put("free".encodeToByteArray()).putLong(16).array()
        check(true, wide + box("moof"))
    }
    @Test fun malformed() {
        check(false, byteArrayOf(0x1a, 0x45, 0xdf.toByte(), 0xa3.toByte(), 0, 0, 0, 0))
        check(false, ByteArray(0))
        check(false, ByteArray(5))
        check(false, ByteBuffer.allocate(8).putInt(3).put("moof".encodeToByteArray()).array())
        check(false, ByteBuffer.allocate(8).putInt(50).put("moof".encodeToByteArray()).array())
        check(false, box("ftyp") + movie(80, true))
        check(true, ByteBuffer.allocate(8).putInt(0).put("moof".encodeToByteArray()).array())
        check(false, List(64) { box("free") }.reduce { a, b -> a + b } + box("moof"))
    }
}
