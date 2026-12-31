package io.github.riquelmechile.clipoteca

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.SystemClock
import io.github.riquelmechile.clipoteca.core.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.concurrent.SynchronousQueue
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit
import kotlin.math.ceil
import kotlin.math.roundToInt

internal object MediaQuality {
    // No queue: a native decoder that ignores cancellation cannot accumulate more work.
    private val worker = ThreadPoolExecutor(0, 1, 10, TimeUnit.SECONDS, SynchronousQueue<Runnable>()) { task ->
        Thread(task, "clip-inspection").apply { isDaemon = true }
    }

    private fun gray(bitmap: Bitmap): GrayFrame {
        val height = (bitmap.height * 64.0 / bitmap.width).roundToInt().coerceAtLeast(1)
        val scaled = Bitmap.createScaledBitmap(bitmap, 64, height, true)
        try {
            val pixels = IntArray(64 * height)
            scaled.getPixels(pixels, 0, 64, 0, 0, 64, height)
            for (i in pixels.indices) {
                val p = pixels[i]
                pixels[i] = (299 * (p shr 16 and 255) + 587 * (p shr 8 and 255) +
                    114 * (p and 255) + 500) / 1000
            }
            return GrayFrame(64, height, pixels)
        } finally {
            if (scaled !== bitmap) scaled.recycle()
        }
    }

    suspend fun inspect(
        context: Context, uri: Uri, beginMs: Long, lengthMs: Long, photo: Boolean = false,
    ): ClipInspection = withContext(Dispatchers.IO) {
        val deadline = SystemClock.elapsedRealtime() + 2000
        fun checkTime() {
            check(!Thread.currentThread().isInterrupted && SystemClock.elapsedRealtime() < deadline)
        }
        val future = try {
            worker.submit<ClipInspection> {
                checkTime()
                if (photo) {
                    val bitmap = context.contentResolver.openInputStream(uri)?.use {
                        BitmapFactory.decodeStream(it)
                    } ?: error("Sin foto")
                    val frame = try { gray(bitmap) } finally { bitmap.recycle() }
                    checkTime()
                    ClipQuality.series(listOf(FrameSample(0.0, frame)), photo = true)
                } else {
                    val retriever = MediaMetadataRetriever()
                    try {
                        retriever.setDataSource(context, uri)
                        val count = (ceil(lengthMs / 500.0).toInt() + 1).coerceIn(2, 12)
                        val samples = (0 until count).map { i ->
                            checkTime()
                            val offset = lengthMs.toDouble() * i / (count - 1)
                            val time = beginMs + offset.toLong().coerceAtMost((lengthMs - 1).coerceAtLeast(0))
                            val bitmap = retriever.getFrameAtTime(time * 1000, MediaMetadataRetriever.OPTION_CLOSEST)
                                ?: error("Sin cuadro")
                            val frame = try { gray(bitmap) } finally { bitmap.recycle() }
                            FrameSample(offset / 1000, frame)
                        }
                        checkTime()
                        ClipQuality.series(samples)
                    } finally {
                        retriever.release()
                    }
                }
            }
        } catch (_: Exception) {
            return@withContext ClipInspection()
        }
        try {
            val result = future.get((deadline - SystemClock.elapsedRealtime()).coerceAtLeast(1), TimeUnit.MILLISECONDS)
            if (SystemClock.elapsedRealtime() <= deadline) result else ClipInspection()
        } catch (_: Exception) {
            ClipInspection()
        } finally {
            if (!future.isDone) future.cancel(true)
        }
    }

    fun probe(path: String): VideoProbe {
        val extractor = MediaExtractor()
        return try {
            extractor.setDataSource(path)
            var result = VideoProbe()
            for (i in 0 until extractor.trackCount) {
                val f = extractor.getTrackFormat(i)
                val mime = f.getString(MediaFormat.KEY_MIME).orEmpty()
                val duration = if (f.containsKey(MediaFormat.KEY_DURATION)) {
                    f.getLong(MediaFormat.KEY_DURATION) / 1e6
                } else 0.0
                if (mime.startsWith("video/")) {
                    result = result.copy(videoTracks = result.videoTracks + 1,
                        duration = maxOf(result.duration, duration),
                        width = f.getInteger(MediaFormat.KEY_WIDTH), height = f.getInteger(MediaFormat.KEY_HEIGHT))
                } else if (mime.startsWith("audio/")) {
                    result = result.copy(audioTracks = result.audioTracks + 1,
                        duration = maxOf(result.duration, duration))
                }
            }
            result
        } catch (_: Exception) {
            VideoProbe()
        } finally {
            extractor.release()
        }
    }
}
