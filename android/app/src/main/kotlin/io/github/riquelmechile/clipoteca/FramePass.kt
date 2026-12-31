package io.github.riquelmechile.clipoteca

import android.content.Context
import android.graphics.Bitmap
import android.graphics.ImageFormat
import android.graphics.Matrix
import android.media.Image
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import android.os.SystemClock
import java.io.File
import java.io.RandomAccessFile
import io.github.riquelmechile.clipoteca.core.Mp4Index
import kotlin.coroutines.cancellation.CancellationException

internal fun File.fragmentedWithoutIndex(): Boolean = runCatching {
    RandomAccessFile(this, "r").use { file ->
        Mp4Index.fragmentedWithoutIndex(file.length()) { position, target ->
            file.seek(position)
            var count = 0
            while (count < target.size) {
                val n = file.read(target, count, target.size - count)
                if (n <= 0) break
                count += n
            }
            count
        }
    }
}.getOrDefault(false)

internal object FramePass {
    class Result(val delivered: Int, val failure: String?)

    fun read(context: Context, uri: Uri, timesMs: List<Long>, deadline: Long,
             onFrame: (timeMs: Long, frame: Bitmap) -> Unit): Result {
        if (timesMs.isEmpty()) return Result(0, null)
        var extractor: MediaExtractor? = null
        var codec: MediaCodec? = null
        var started = false
        var delivered = 0
        try {
            val source = MediaExtractor().also { extractor = it }
            source.setDataSource(context, uri, null)
            val track = (0 until source.trackCount).firstOrNull {
                source.getTrackFormat(it).getString(MediaFormat.KEY_MIME).orEmpty().startsWith("video/")
            } ?: return Result(0, "Sin pista de video")
            val format = source.getTrackFormat(track)
            val mime = requireNotNull(format.getString(MediaFormat.KEY_MIME))
            require(format.getInteger(MediaFormat.KEY_WIDTH) > 0 && format.getInteger(MediaFormat.KEY_HEIGHT) > 0)
            val rotation = if (format.containsKey(MediaFormat.KEY_ROTATION))
                format.getInteger(MediaFormat.KEY_ROTATION) else 0
            // Rotation is applied to the CPU bitmap, not requested from the decoder.
            format.setInteger(MediaFormat.KEY_ROTATION, 0)
            source.selectTrack(track)
            source.seekTo(timesMs.first() * 1000, MediaExtractor.SEEK_TO_PREVIOUS_SYNC)
            val decoder = MediaCodec.createDecoderByType(mime).also { codec = it }
            format.setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420Flexible)
            decoder.configure(format, null, null, 0)
            decoder.start()
            started = true
            var inputEnded = false
            val info = MediaCodec.BufferInfo()
            while (delivered < timesMs.size && SystemClock.elapsedRealtime() < deadline &&
                !Thread.currentThread().isInterrupted) {
                if (!inputEnded) {
                    val input = decoder.dequeueInputBuffer(5_000)
                    if (input >= 0) {
                        val buffer = requireNotNull(decoder.getInputBuffer(input))
                        buffer.clear()
                        val bytes = source.readSampleData(buffer, 0)
                        if (bytes < 0) {
                            decoder.queueInputBuffer(input, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                            inputEnded = true
                        } else {
                            decoder.queueInputBuffer(input, 0, bytes, source.sampleTime, 0)
                            source.advance()
                        }
                    }
                }
                val output = decoder.dequeueOutputBuffer(info, 5_000)
                if (output >= 0) {
                    try {
                        val time = info.presentationTimeUs / 1000
                        if (info.size > 0 && info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG == 0 &&
                            timesMs[delivered] <= time) {
                            val image = decoder.getOutputImage(output)
                                ?: return Result(delivered, "El decodificador no entregó imagen YUV")
                            val bitmap = image.use {
                                if (it.format != ImageFormat.YUV_420_888)
                                    return Result(delivered, "Formato de imagen no compatible: ${it.format}")
                                bitmap(it, rotation)
                            }
                            try {
                                while (delivered < timesMs.size && timesMs[delivered] <= time &&
                                    !Thread.currentThread().isInterrupted && SystemClock.elapsedRealtime() < deadline) {
                                    onFrame(timesMs[delivered], bitmap)
                                    delivered++
                                }
                            } finally {
                                bitmap.recycle()
                            }
                        }
                    } finally {
                        decoder.releaseOutputBuffer(output, false)
                    }
                    if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) break
                }
            }
            return Result(delivered, null)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            return Result(delivered, (e.javaClass.simpleName + ": " + e.message.orEmpty())
                .lineSequence().first().take(160))
        } finally {
            if (started) runCatching { codec?.stop() }
            runCatching { codec?.release() }
            runCatching { extractor?.release() }
        }
    }

    private fun bitmap(image: Image, rotation: Int): Bitmap {
        val crop = image.cropRect
        val step = maxOf(1, minOf(crop.width(), crop.height()) / 256)
        val width = (crop.width() + step - 1) / step
        val height = (crop.height() + step - 1) / step
        require(width > 0 && height > 0)
        val planes = image.planes
        require(planes.size == 3)
        // Copy only the required span of each row; the last row need not contain padding.
        class Rows(private val plane: Image.Plane, private val left: Int, private val right: Int) {
            private val buffer = plane.buffer.duplicate()
            private val origin = buffer.position()
            private val row = ByteArray((right - left) * plane.pixelStride + 1)
            private var last = -1
            fun load(y: Int) {
                if (last == y) return
                buffer.position(origin + y * plane.rowStride + left * plane.pixelStride)
                buffer.get(row)
                last = y
            }
            fun at(x: Int): Int = row[(x - left) * plane.pixelStride].toInt() and 255
        }
        val right = crop.left + (width - 1) * step
        val yRows = Rows(planes[0], crop.left, right)
        val uRows = Rows(planes[1], crop.left / 2, right / 2)
        val vRows = Rows(planes[2], crop.left / 2, right / 2)
        val pixels = IntArray(width * height)
        for (y in 0 until height) {
            val sy = crop.top + y * step
            yRows.load(sy)
            uRows.load(sy / 2)
            vRows.load(sy / 2)
            for (x in 0 until width) {
                val sx = crop.left + x * step
                val c = (yRows.at(sx) - 16).coerceAtLeast(0)
                val d = uRows.at(sx / 2) - 128
                val e = vRows.at(sx / 2) - 128
                val r = ((298 * c + 409 * e + 128) shr 8).coerceIn(0, 255)
                val g = ((298 * c - 100 * d - 208 * e + 128) shr 8).coerceIn(0, 255)
                val b = ((298 * c + 516 * d + 128) shr 8).coerceIn(0, 255)
                pixels[y * width + x] = (255 shl 24) or (r shl 16) or (g shl 8) or b
            }
        }
        val original = Bitmap.createBitmap(pixels, width, height, Bitmap.Config.ARGB_8888)
        val angle = ((rotation % 360) + 360) % 360
        if (angle !in listOf(90, 180, 270)) return original
        var rotated: Bitmap? = null
        try {
            val result = Bitmap.createBitmap(original, 0, 0, width, height,
                Matrix().apply { postRotate(angle.toFloat()) }, true)
            rotated = result
            return result
        } finally {
            if (rotated !== original) original.recycle()
        }
    }
}
