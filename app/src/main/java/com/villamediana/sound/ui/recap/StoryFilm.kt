package com.villamediana.sound.ui.recap

import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.media.MediaMuxer
import android.view.Surface
import java.io.File
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * A chapter of the story filmed as it plays: every frame the screen draws is drawn again, scaled,
 * into the phone's H.264 encoder, and the result lands in an MP4 (no sound: Stories add their own).
 * The frames carry the moment they were drawn, so the film runs at the story's own pace.
 *
 * [frame] is called on the main thread; a thread of its own takes the encoded frames to the file.
 */
internal class StoryFilm private constructor(
    private val file: File,
    private val codec: MediaCodec,
    private val surface: Surface,
    private val muxer: MediaMuxer,
    val width: Int,
    val height: Int,
    private val sourceWidth: Int,
    private val sourceHeight: Int,
    private val paced: Boolean,
) {
    @Volatile private var failure: Throwable? = null
    @Volatile private var cancelled = false
    @Volatile private var muxing = false
    private var track = -1
    private var firstUs = -1L
    private var samples = 0
    var frames = 0
        private set

    private val drain = Thread({ drainLoop() }, "recap-film").apply { start() }

    val failed: Boolean get() = failure != null

    /** Draws one frame: [draw] paints the story at its own size, scaled here to cover the film. */
    fun frame(draw: (android.graphics.Canvas) -> Unit) {
        if (failure != null || cancelled) return
        try {
            val canvas = surface.lockHardwareCanvas()
            try {
                canvas.drawColor(INK)
                val scale = max(width / sourceWidth.toFloat(), height / sourceHeight.toFloat())
                canvas.translate((width - sourceWidth * scale) / 2f, (height - sourceHeight * scale) / 2f)
                canvas.scale(scale, scale)
                draw(canvas)
            } finally {
                surface.unlockCanvasAndPost(canvas)
            }
            frames++
        } catch (e: Throwable) {
            failure = e
            android.util.Log.w(TAG, "frame failed", e)
        }
    }

    /** Ends the film and returns the file, or null when it didn't come out (nothing kept then). */
    fun finish(): File? {
        if (failure == null && frames > 0) {
            runCatching { codec.signalEndOfInputStream() }.onFailure { failure = it }
        } else {
            cancelled = true
        }
        drain.join(8_000)
        if (drain.isAlive) {
            cancelled = true
            failure = failure ?: IllegalStateException("the encoder never finished")
            drain.join(1_000)
        }
        val ok = release(stopMuxer = true) && failure == null && !cancelled && samples > 0
        if (!ok) file.delete()
        return file.takeIf { ok && it.length() > 0 }
    }

    /** Drops the film (the story was left, or the person cancelled). */
    fun cancel() {
        cancelled = true
        drain.join(1_000)
        release(stopMuxer = false)
        file.delete()
    }

    private fun release(stopMuxer: Boolean): Boolean {
        var ok = true
        runCatching { codec.stop() }
        runCatching { codec.release() }
        runCatching { surface.release() }
        if (muxing && stopMuxer) runCatching { muxer.stop() }.onFailure { ok = false; android.util.Log.w(TAG, "muxer stop failed", it) }
        runCatching { muxer.release() }
        return ok
    }

    private fun drainLoop() {
        val info = MediaCodec.BufferInfo()
        try {
            while (!cancelled) {
                val i = codec.dequeueOutputBuffer(info, 10_000)
                when {
                    i == MediaCodec.INFO_TRY_AGAIN_LATER -> Unit
                    i == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                        track = muxer.addTrack(codec.outputFormat)
                        muxer.start()
                        muxing = true
                    }
                    i >= 0 -> {
                        val buffer = codec.getOutputBuffer(i)
                        val config = info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG != 0
                        if (!config && info.size > 0 && muxing && buffer != null) {
                            if (paced) {
                                // Drawn faster than it plays: each frame takes its place in the film.
                                info.presentationTimeUs = samples * 1_000_000L / FPS
                            } else {
                                // The film starts at zero, whatever the clock said.
                                if (firstUs < 0) firstUs = info.presentationTimeUs
                                info.presentationTimeUs = (info.presentationTimeUs - firstUs).coerceAtLeast(0)
                            }
                            buffer.position(info.offset)
                            buffer.limit(info.offset + info.size)
                            muxer.writeSampleData(track, buffer, info)
                            samples++
                        }
                        codec.releaseOutputBuffer(i, false)
                        if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) return
                    }
                }
            }
        } catch (e: Throwable) {
            if (!cancelled) {
                failure = e
                android.util.Log.w(TAG, "encoding failed", e)
            }
        }
    }

    companion object {
        private const val TAG = "RecapFilm"
        private const val MIME = MediaFormat.MIMETYPE_VIDEO_AVC
        const val FPS = 30
        private const val INK = 0xFF07080C.toInt()

        /**
         * Starts a film of a story drawn at [sourceWidth]×[sourceHeight] pixels, into [file]. Null
         * when this phone can't (no encoder for the size, no hardware canvas): the picture goes instead.
         * [long] (the whole story, a minute and a half) films lighter, so the file stays easy to send.
         * [paced]: every frame drawn is one frame of the film ([FPS] a second), however fast they come.
         */
        fun start(file: File, sourceWidth: Int, sourceHeight: Int, long: Boolean = false, paced: Boolean = false): StoryFilm? {
            if (sourceWidth <= 0 || sourceHeight <= 0) return null
            var codec: MediaCodec? = null
            var surface: Surface? = null
            return try {
                codec = MediaCodec.createEncoderByType(MIME)
                val video = codec.codecInfo.getCapabilitiesForType(MIME).videoCapabilities
                val (w, h) = size(sourceWidth, sourceHeight) { w, h -> video?.isSizeSupported(w, h) == true } ?: run {
                    codec.release()
                    return null
                }
                val format = MediaFormat.createVideoFormat(MIME, w, h).apply {
                    setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface)
                    setInteger(MediaFormat.KEY_BIT_RATE, if (long) (bitRate(w, h) / 2).coerceAtLeast(2_500_000) else bitRate(w, h))
                    setInteger(MediaFormat.KEY_FRAME_RATE, FPS)
                    setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1)
                    // Frames come out in the order they went in (a paced film times them by that order).
                    setInteger("max-bframes", 0)
                }
                codec.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
                surface = codec.createInputSurface()
                codec.start()
                file.parentFile?.mkdirs()
                val muxer = MediaMuxer(file.path, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
                StoryFilm(file, codec, surface, muxer, w, h, sourceWidth, sourceHeight, paced)
            } catch (e: Throwable) {
                android.util.Log.w(TAG, "no film on this phone", e)
                runCatching { codec?.release() }
                runCatching { surface?.release() }
                file.delete()
                null
            }
        }

        /** About 7 Mbit/s for 720×1600: crisp text, the grain without blocks, ~9 MB for 10 s. */
        internal fun bitRate(w: Int, h: Int): Int = (w * h * 6).coerceIn(2_000_000, 10_000_000)

        /**
         * The film's size: 720 wide with the story's shape (both sides multiples of 16, as encoders
         * like), smaller or squarer when the encoder can't take it. Null when nothing fits.
         */
        internal fun size(sourceWidth: Int, sourceHeight: Int, supported: (Int, Int) -> Boolean): Pair<Int, Int>? {
            val ratio = sourceHeight / sourceWidth.toFloat()
            val candidates = buildList {
                for (w in listOf(720, 576, 480)) {
                    add(w to sixteen(w * ratio))
                    add(w to sixteen(w * 16f / 9f)) // a 9:16 film, cropped at the edges
                }
            }
            return candidates.firstOrNull { (w, h) -> w > 0 && h > 0 && supported(w, h) }
        }

        private fun sixteen(x: Float): Int = ((x / 16f).roundToInt() * 16)
    }
}
