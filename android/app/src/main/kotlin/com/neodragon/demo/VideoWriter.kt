package com.neodragon.demo

import android.graphics.Bitmap
import android.graphics.Rect
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.media.MediaMuxer
import java.io.Closeable
import java.io.File

/**
 * Write generated frames out as an H.264 MP4 file.
 *
 * Modified for Clipoteca. Upstream took the whole frame list at once and published the result
 * to MediaStore; this version takes frames one at a time and writes to a file the caller names,
 * so several two-second generations can be chained into one clip without holding every frame.
 * The encoding approach and the timestamp handling are upstream's.
 *
 * Encoding goes through MediaCodec with an **input Surface** rather than by packing YUV
 * buffers by hand: the frames are already Bitmaps, drawing them onto the encoder's
 * Surface lets the driver do the RGB->YUV conversion, and it avoids reimplementing a
 * colour conversion whose bugs look like model artefacts.
 */
class VideoWriter(
    private val target: File,
    private val width: Int,
    private val height: Int,
    private val fps: Int = 24,
) : Closeable {

    private companion object {
        const val MIME = "video/avc"
        const val I_FRAME_INTERVAL = 1          // seconds
        const val TIMEOUT_US = 10_000L
    }

    private val codec: MediaCodec
    private val surface: android.view.Surface
    private val muxer: MediaMuxer
    private val info = MediaCodec.BufferInfo()
    private val dst = Rect(0, 0, width, height)
    private var track = -1
    private var muxing = false
    private var outFrame = 0L
    private var closed = false

    /** Frames accepted so far. */
    var frames = 0
        private set

    init {
        // H.264 wants even dimensions; 320x512 and 640x1024 both qualify, but a future
        // resolution might not and the failure would be an opaque codec error.
        require(width % 2 == 0 && height % 2 == 0) { "odd frame size ${width}x$height" }
        if (target.exists()) target.delete()
        val fmt = MediaFormat.createVideoFormat(MIME, width, height).apply {
            setInteger(MediaFormat.KEY_COLOR_FORMAT,
                       MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface)
            // Upstream used ~0.15 bits per pixel per frame for a clip meant to be shared as it
            // is. These clips are re-encoded by the render, so they get twice that.
            setInteger(MediaFormat.KEY_BIT_RATE, (width * height * fps * 0.30).toInt())
            setInteger(MediaFormat.KEY_FRAME_RATE, fps)
            setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, I_FRAME_INTERVAL)
        }
        codec = MediaCodec.createEncoderByType(MIME)
        try {
            codec.configure(fmt, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            surface = codec.createInputSurface()
            codec.start()
            muxer = MediaMuxer(target.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
        } catch (e: Throwable) {
            runCatching { codec.release() }
            throw e
        }
    }

    private fun drain(endOfStream: Boolean) {
        while (true) {
            val idx = codec.dequeueOutputBuffer(info, TIMEOUT_US)
            when {
                idx == MediaCodec.INFO_TRY_AGAIN_LATER -> if (!endOfStream) return
                idx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                    check(!muxing) { "format changed twice" }
                    track = muxer.addTrack(codec.outputFormat)
                    muxer.start(); muxing = true
                }
                idx >= 0 -> {
                    val buf = codec.getOutputBuffer(idx)!!
                    // CODEC_CONFIG carries SPS/PPS, which addTrack already took.
                    if (info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG != 0) {
                        info.size = 0
                    }
                    if (info.size > 0 && muxing) {
                        buf.position(info.offset)
                        buf.limit(info.offset + info.size)
                        // OVERRIDE the timestamp. With a Surface input MediaCodec
                        // stamps each frame with when it was SUBMITTED, and the
                        // frames are drawn as fast as the loop runs -- the first
                        // version produced a 62 fps file from a 24 fps request,
                        // because KEY_FRAME_RATE only hints at bitrate allocation
                        // and does not set presentation time.
                        //
                        // The container's timestamps are what a player obeys, so
                        // writing an exact 1/fps cadence here fixes playback
                        // regardless of how fast the encoder was fed. Output order
                        // equals input order because H.264 baseline here has no
                        // B-frames, so a simple counter is correct.
                        info.presentationTimeUs = outFrame * 1_000_000L / fps
                        outFrame++
                        muxer.writeSampleData(track, buf, info)
                    }
                    codec.releaseOutputBuffer(idx, false)
                    if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) return
                }
            }
        }
    }

    /** Append one frame. Any size is accepted; it is scaled to the size of the file. */
    fun add(frame: Bitmap) {
        check(!closed) { "writer is closed" }
        val canvas = surface.lockCanvas(dst)
        try {
            canvas.drawBitmap(frame, null, dst, null)
        } finally {
            surface.unlockCanvasAndPost(canvas)
        }
        frames++
        drain(false)
    }

    /** Finish the file. Without frames the file is removed, because an empty MP4 is not playable. */
    override fun close() {
        if (closed) return
        closed = true
        var failure: Throwable? = null
        try {
            if (frames > 0) {
                codec.signalEndOfInputStream()
                drain(true)
            }
        } catch (e: Throwable) {
            failure = e
        } finally {
            runCatching { codec.stop() }
            runCatching { codec.release() }
            runCatching { surface.release() }
            if (muxing) runCatching { muxer.stop() }.onFailure { if (failure == null) failure = it }
            runCatching { muxer.release() }
        }
        if (frames == 0 || failure != null) target.delete()
        failure?.let { throw it }
    }
}
