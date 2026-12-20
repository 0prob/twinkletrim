package com.twinkletrim.app.ui

import android.graphics.Bitmap
import android.graphics.Paint
import android.graphics.Rect
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.media.MediaMuxer
import android.view.Surface
import java.io.File

/**
 * Streams frames into an H.264 MP4 with the platform encoder (no extra library). Frames are drawn
 * straight onto the encoder's input surface, so only one bitmap is held at a time.
 */
class ShareClip(private val out: File, srcW: Int, srcH: Int, private val fps: Int = 12) {
    // Encoders want even sizes; 720 px wide keeps the clip small enough for chat apps.
    private val w = ((minOf(720, srcW.coerceAtLeast(2)) / 2) * 2).coerceAtLeast(2)
    private val h = (((srcH.coerceAtLeast(2).toLong() * w / srcW.coerceAtLeast(2)).toInt() / 2) * 2).coerceAtLeast(2)
    private val codec = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_VIDEO_AVC)
    private val surface: Surface
    private val muxer = MediaMuxer(out.path, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
    private var track = -1
    private var frames = 0
    private var written = 0
    private var released = false
    private val info = MediaCodec.BufferInfo()
    private val paint = Paint(Paint.FILTER_BITMAP_FLAG)

    init {
        try {
            val f = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, w, h).apply {
                setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface)
                setInteger(MediaFormat.KEY_BIT_RATE, 2_500_000)
                setInteger(MediaFormat.KEY_FRAME_RATE, fps)
                setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1)
            }
            codec.configure(f, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            surface = codec.createInputSurface()
            codec.start()
        } catch (t: Throwable) {
            runCatching { codec.release() }
            runCatching { muxer.release() }
            throw t
        }
    }

    fun add(frame: Bitmap) {
        val c = surface.lockHardwareCanvas()
        try { c.drawBitmap(frame, null, Rect(0, 0, w, h), paint) } finally { surface.unlockCanvasAndPost(c) }
        frames++
        drain(false)
    }

    /** Finishes the file; returns it, or null when nothing was encoded. */
    fun finish(): File? = try {
        codec.signalEndOfInputStream()
        drain(true)
        if (track >= 0 && written > 0) out else null
    } finally {
        release()
    }

    /** Releases native encoder resources if cancelled or failed before [finish]. */
    fun release() {
        if (released) return
        released = true
        runCatching { codec.stop() }; runCatching { codec.release() }; runCatching { surface.release() }
        runCatching { if (track >= 0) muxer.stop() }; runCatching { muxer.release() }
    }

    private fun drain(end: Boolean) {
        var retries = 0
        while (true) {
            val i = codec.dequeueOutputBuffer(info, if (end) 10_000 else 0)
            when {
                i == MediaCodec.INFO_TRY_AGAIN_LATER -> {
                    if (!end || ++retries > 200) return
                }
                i == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> { track = muxer.addTrack(codec.outputFormat); muxer.start() }
                i >= 0 -> {
                    retries = 0
                    val buf = codec.getOutputBuffer(i)!!
                    if (info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG != 0) info.size = 0
                    if (info.size > 0 && track >= 0) {
                        // Surface input timestamps follow wall-clock; re-time so playback runs at [fps].
                        info.presentationTimeUs = written++ * 1_000_000L / fps
                        muxer.writeSampleData(track, buf, info)
                    }
                    codec.releaseOutputBuffer(i, false)
                    if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) return
                }
            }
        }
    }
}
