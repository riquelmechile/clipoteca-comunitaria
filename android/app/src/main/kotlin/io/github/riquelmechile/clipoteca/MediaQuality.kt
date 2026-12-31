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
import java.util.concurrent.atomic.AtomicReference
import java.util.concurrent.atomic.AtomicLong
import kotlin.math.ceil
import kotlin.math.roundToInt

internal object MediaQuality {
    // No queue: a native decoder that ignores cancellation cannot accumulate more work.
    // Two threads, so one decoder that is slow to return does not leave the next clip unreviewed.
    private val worker = ThreadPoolExecutor(0, 2, 10, TimeUnit.SECONDS, SynchronousQueue<Runnable>()) { task ->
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
        visualFrames: MutableList<VisualFrame>? = null, visualLengthMs: Long = 0,
        visualDeadline: Long = Long.MAX_VALUE, onVisualFailure: ((Throwable) -> Unit)? = null,
        onPass: ((String?, Boolean) -> Unit)? = null,
    ): ClipInspection = withContext(Dispatchers.IO) {
        val started = SystemClock.elapsedRealtime()
        // No new frame is requested after the budget; the caller waits a little longer for the one in flight.
        var budget = started + 1500
        val deadline = if (visualFrames == null) started + 2500 else minOf(started + 3000, visualDeadline)
        val waitUntil = AtomicLong(deadline)
        val passOutcome = AtomicReference<String?>(null)
        val passUsed = java.util.concurrent.atomic.AtomicBoolean(false)
        val passDelivered = java.util.concurrent.atomic.AtomicInteger(0)
        val passFinished = java.util.concurrent.atomic.AtomicBoolean(false)
        val fallbackStarted = java.util.concurrent.atomic.AtomicBoolean(false)
        val captured = mutableListOf<VisualFrame>()
        val ordinary = AtomicReference<ClipInspection?>(null)
        val visualFailure = AtomicReference<Throwable?>(null)
        fun expired() = Thread.currentThread().isInterrupted || SystemClock.elapsedRealtime() >= budget
        val future = try {
            worker.submit<ClipInspection> {
                if (photo) {
                    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                    context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
                    var shrink = 1
                    while (bounds.outWidth / (shrink * 2) >= 256) shrink *= 2
                    val options = BitmapFactory.Options().apply { inSampleSize = shrink }
                    val bitmap = context.contentResolver.openInputStream(uri)?.use {
                        BitmapFactory.decodeStream(it, null, options)
                    } ?: error("Sin foto")
                    val frame = try { gray(bitmap) } finally { bitmap.recycle() }
                    ClipQuality.series(listOf(FrameSample(0.0, frame)), photo = true)
                } else {
                    val count = if (lengthMs < 500) 1 else (ceil(lengthMs / 500.0).toInt() + 1).coerceIn(2, 12)
                    val full = visualLengthMs.coerceIn(0, 120_000)
                    val visualCount = if (full < 500) 1 else (ceil(full / 500.0).toInt() + 1).coerceIn(2, 12)
                    val times = if (visualFrames == null || full == 0L) emptyList() else
                        (0 until visualCount).map { i ->
                            if (visualCount == 1) full / 2 else (full * i / (visualCount - 1))
                                .coerceAtMost(full - 1)
                        }.distinct()
                    val offsets = (0 until count).map { i ->
                        if (count == 1) lengthMs / 2.0 else lengthMs.toDouble() * i / (count - 1)
                    }
                    val qualityTimes = offsets.map { beginMs + it.toLong().coerceAtMost((lengthMs - 1).coerceAtLeast(0)) }
                    val requested = (qualityTimes + times).distinct().sorted()
                    if (requested.isNotEmpty() && requested.last() - requested.first() <= 30_000) {
                        val samples = sortedMapOf<Long, FrameSample>()
                        fun quality(): ClipInspection {
                            val list = samples.values.toList()
                            val center = samples[qualityTimes[count / 2]]?.frame ?: list.getOrNull(list.size / 2)?.frame
                            return ClipQuality.series(list, center = center, exact = true)
                        }
                        passUsed.set(true)
                        var lastQualityBitmap: Bitmap? = null
                        var lastVisualBitmap: Bitmap? = null
                        val pass = FramePass.read(context, uri, requested, minOf(started + 2500, deadline)) { time, bitmap ->
                            passDelivered.incrementAndGet()
                            if (time in qualityTimes && lastQualityBitmap !== bitmap) {
                                lastQualityBitmap = bitmap
                                samples[time] = FrameSample((time - beginMs) / 1000.0, gray(bitmap))
                                ordinary.set(quality())
                            }
                            if (time in times && captured.size < 12 && lastVisualBitmap !== bitmap) {
                                lastVisualBitmap = bitmap
                                try {
                                    val frame = VisualFrame.from(bitmap, time / 1000.0)
                                    synchronized(captured) { captured += frame }
                                } catch (e: Throwable) {
                                    visualFailure.compareAndSet(null, e)
                                }
                            }
                        }
                        if (pass.failure == null && pass.delivered > 0) {
                            passFinished.set(true)
                            return@submit quality()
                        }
                        passOutcome.set(pass.failure ?: "No se obtuvieron cuadros")
                        if (Thread.currentThread().isInterrupted) {
                            passFinished.set(true)
                            return@submit quality()
                        }
                        // Keep partial quality as backup, but do not mix two sampling methods.
                        synchronized(captured) { captured.clear() }
                        visualFailure.set(null)
                        val now = SystemClock.elapsedRealtime()
                        budget = maxOf(budget, now + 1000)
                        waitUntil.set(maxOf(deadline, now + 1000))
                        fallbackStarted.set(true)
                        passFinished.set(true)
                    }
                    val retriever = MediaMetadataRetriever()
                    try {
                        retriever.setDataSource(context, uri)
                        val mime = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_MIMETYPE)
                            .orEmpty().lowercase()
                        // For Matroska and WebM the platform returns key frames only, whatever time is asked.
                        val exact = "webm" !in mime && "matroska" !in mime
                        fun capture(bitmap: Bitmap, time: Long) {
                            if (visualFrames == null || captured.size >= 12) return
                            try {
                                val frame = VisualFrame.from(bitmap, time / 1000.0)
                                synchronized(captured) {
                                    if (exact || captured.none { it.gray.contentEquals(frame.gray) }) captured += frame
                                }
                            } catch (e: Throwable) {
                                visualFailure.compareAndSet(null, e)
                            }
                        }
                        fun sample(i: Int): FrameSample {
                            val offset = if (count == 1) lengthMs / 2.0 else lengthMs.toDouble() * i / (count - 1)
                            val time = beginMs + offset.toLong().coerceAtMost((lengthMs - 1).coerceAtLeast(0))
                            val bitmap = retriever.getFrameAtTime(time * 1000, MediaMetadataRetriever.OPTION_CLOSEST)
                                ?: error("Sin cuadro")
                            val frame = try {
                                if (time in times) capture(bitmap, time)
                                gray(bitmap)
                            } finally { bitmap.recycle() }
                            return FrameSample(offset / 1000, frame)
                        }
                        // The middle frame goes first: the fingerprint must not depend on how many frames fit.
                        val middle = sample(count / 2)
                        val samples = mutableListOf(middle)
                        for (i in 0 until count) {
                            if (i == count / 2) continue
                            if (expired()) break
                            samples += sample(i)
                        }
                        val quality = ClipQuality.series(samples.sortedBy { it.seconds },
                            center = middle.frame, exact = exact)
                        ordinary.set(quality)
                        // Same retriever, same pass. Retain ordinary quality even if optional frames time out.
                        val middleTime = times.getOrNull(times.size / 2)
                        val orderedTimes = listOfNotNull(middleTime) + times.filter { it != middleTime }
                        for (time in orderedTimes) {
                            if (SystemClock.elapsedRealtime() >= waitUntil.get() - 250 ||
                                Thread.currentThread().isInterrupted || visualFailure.get() != null) break
                            if (captured.any { it.time == time / 1000.0 }) continue
                            try {
                                val bitmap = retriever.getFrameAtTime(
                                    time * 1000, MediaMetadataRetriever.OPTION_CLOSEST,
                                ) ?: continue
                                try { capture(bitmap, time) } finally { bitmap.recycle() }
                            } catch (e: Throwable) {
                                visualFailure.compareAndSet(null, e)
                                break
                            }
                        }
                        quality
                    } finally {
                        retriever.release()
                    }
                }
            }
        } catch (_: Exception) {
            return@withContext ClipInspection()
        }
        val result = try {
            try {
                future.get((deadline - SystemClock.elapsedRealtime()).coerceAtLeast(1), TimeUnit.MILLISECONDS)
            } catch (e: java.util.concurrent.TimeoutException) {
                // A pass reaching its deadline needs a little room to release the codec and
                // start the fallback on this same worker. Never queue another native decoder.
                if (passUsed.get() && !passFinished.get() && passDelivered.get() == 0) {
                    try {
                        future.get(250, TimeUnit.MILLISECONDS)
                    } catch (again: java.util.concurrent.TimeoutException) {
                        if (waitUntil.get() <= deadline) throw again
                        future.get((waitUntil.get() - SystemClock.elapsedRealtime()).coerceAtLeast(1),
                            TimeUnit.MILLISECONDS)
                    }
                } else {
                    if (waitUntil.get() <= deadline) throw e
                    future.get((waitUntil.get() - SystemClock.elapsedRealtime()).coerceAtLeast(1),
                        TimeUnit.MILLISECONDS)
                }
            }
        } catch (_: Exception) {
            ordinary.get() ?: ClipInspection()
        } finally {
            if (!future.isDone) future.cancel(true)
        }
        if (passUsed.get()) {
            val reason = passOutcome.get() ?: if (passDelivered.get() == 0)
                "El decodificador agotó el plazo sin entregar cuadros" else null
            onPass?.invoke(reason, fallbackStarted.get())
        }
        visualFailure.get()?.let { onVisualFailure?.invoke(it) }
        if (visualFailure.get() == null && (result.reviewed ||
                (passUsed.get() && passOutcome.get() == null && passDelivered.get() > 0))) synchronized(captured) {
            visualFrames?.addAll(captured.sortedBy { frame -> frame.time })
        }
        result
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
                    // A vertical video is stored lying down with a rotation mark.
                    val turned = f.containsKey(MediaFormat.KEY_ROTATION) &&
                        f.getInteger(MediaFormat.KEY_ROTATION) % 180 != 0
                    val width = f.getInteger(MediaFormat.KEY_WIDTH)
                    val height = f.getInteger(MediaFormat.KEY_HEIGHT)
                    result = result.copy(videoTracks = result.videoTracks + 1,
                        duration = maxOf(result.duration, duration),
                        width = if (turned) height else width, height = if (turned) width else height)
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
