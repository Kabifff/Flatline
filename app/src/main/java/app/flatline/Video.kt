package app.flatline

import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaCodecList
import android.media.MediaFormat
import android.view.Surface
import java.nio.ByteBuffer
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/** Full HD video through the phone's hardware codecs. */
object Video {
    const val W = 1920; const val H = 1080; const val FPS = 30
    private const val CLIP = 150
    class Clip(val format: MediaFormat, val frames: List<ByteArray>, val key: List<Boolean>)
    @Volatile private var clip: Clip? = null
    /** Which codec ran, for the log. */
    @Volatile var info = ""

    private val releasing = java.util.concurrent.atomic.AtomicReference<CountDownLatch?>(null)
    /** The surface must outlive the codec drawing on it. */
    fun awaitRelease() { releasing.get()?.await(1500, TimeUnit.MILLISECONDS) }

    fun encoderFormat(mime: String, color: Int, bitrate: Int) = MediaFormat.createVideoFormat(mime, W, H).apply {
        setInteger(MediaFormat.KEY_COLOR_FORMAT, color); setInteger(MediaFormat.KEY_BIT_RATE, bitrate)
        setInteger(MediaFormat.KEY_FRAME_RATE, FPS); setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1)
    }
    /** HEVC where there is a hardware encoder for it, otherwise H.264. */
    fun encoder(): Pair<MediaCodec, String> {
        val infos = MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos.filter { it.isEncoder }
        for (hw in listOf(true, false)) for (mime in listOf(MediaFormat.MIMETYPE_VIDEO_HEVC, MediaFormat.MIMETYPE_VIDEO_AVC))
            infos.firstOrNull { i -> i.isHardwareAccelerated == hw && i.supportedTypes.any { it.equals(mime, true) } && i.getCapabilitiesForType(mime).videoCapabilities.isSizeSupported(W, H) }?.let { return MediaCodec.createByCodecName(it.name) to mime }
        error("No Full HD video encoder")
    }
    private fun fast(f: MediaFormat) = MediaFormat(f).apply { setInteger(MediaFormat.KEY_PRIORITY, 1); setInteger(MediaFormat.KEY_OPERATING_RATE, Short.MAX_VALUE.toInt()) }
    private inline fun configure(c: MediaCodec, f: MediaFormat, set: (MediaFormat) -> Unit) { try { set(fast(f)) } catch (_: Exception) { c.reset(); set(f) } } // some codecs reject the speed hints

    private class Picture(val y: ByteArray, val uv: ByteArray)
    /** Moving gradients with some noise: unlike flat color, this gives the encoder real work. */
    private fun pictures(): List<Picture> { val r = java.util.Random(5); val noise = ByteArray(W + 64).also { r.nextBytes(it) }
        return List(8) { k -> Picture(ByteArray(W * H) { i -> val x = i % W; val y = i / W; (((x + k * 12) xor (y + k * 5)) / 4 + (noise[(x + y * 7) % noise.size].toInt() and 7) + 40).toByte() },
            ByteArray(W * H / 2) { i -> (96 + (i % W + k * 16) / 32 + if (i and 1 == 0) 0 else 24).toByte() }) } }

    private fun fill(c: MediaCodec, i: Int, p: Picture) {
        val img = c.getInputImage(i) ?: error("Encoder has no writable image")
        val (yp, up, vp) = img.planes
        for (r in 0 until H) { yp.buffer.position(r * yp.rowStride); yp.buffer.put(p.y, r * W, W) }
        for (r in 0 until H / 2) {
            if (up.pixelStride == 2) { // interleaved chroma: one copy fills both planes, except the very last byte
                up.buffer.position(r * up.rowStride); up.buffer.put(p.uv, r * W, minOf(W, up.buffer.remaining()))
            } else for ((n, pl) in listOf(up, vp).withIndex()) { pl.buffer.position(r * pl.rowStride); for (x in 0 until W / 2) pl.buffer.put(p.uv[r * W + 2 * x + n]) }
        }
    }

    /** Frames encoded per second. Keeps the start of the result as the clip for the decoding and playback tests. */
    fun encodeRate(ms: Int, stop: () -> Boolean): Double {
        val pics = pictures(); val (c, mime) = encoder(); val info = MediaCodec.BufferInfo()
        val frames = ArrayList<ByteArray>(); val keys = ArrayList<Boolean>(); var fmt: MediaFormat? = null
        try {
            configure(c, encoderFormat(mime, MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420Flexible, 20_000_000)) { c.configure(it, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE) }
            c.start(); this.info = c.name
            val t0 = System.nanoTime(); var fed = 0; var got = 0; val quiet = 10_000_000_000L; var last = t0
            while (!stop()) {
                val over = System.nanoTime() - t0 >= ms * 1_000_000L && got >= CLIP
                if (over) break
                val i = c.dequeueInputBuffer(2000); if (i >= 0) { fill(c, i, pics[fed % 8]); c.queueInputBuffer(i, 0, W * H * 3 / 2, fed * 1_000_000L / FPS, 0); fed++ }
                while (true) {
                    val o = c.dequeueOutputBuffer(info, 0)
                    if (o == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) { fmt = c.outputFormat; continue }
                    if (o < 0) break
                    if (info.size > 0 && info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG == 0) {
                        if (frames.size < CLIP) { frames += ByteArray(info.size).also { b -> c.getOutputBuffer(o)!!.run { position(info.offset); get(b) } }; keys += info.flags and MediaCodec.BUFFER_FLAG_KEY_FRAME != 0 }
                        got++; last = System.nanoTime()
                    }
                    c.releaseOutputBuffer(o, false)
                }
                check(System.nanoTime() - last < quiet) { "Encoder stopped responding" }
            }
            if (stop()) return -1.0
            clip = Clip(playable(fmt!!, mime), frames, keys)
            return got * 1e9 / (System.nanoTime() - t0)
        } finally { runCatching { c.stop() }; c.release() }
    }
    private fun playable(out: MediaFormat, mime: String) = MediaFormat.createVideoFormat(mime, W, H).apply { for (k in listOf("csd-0", "csd-1")) out.getByteBuffer(k)?.let { b -> setByteBuffer(k, ByteBuffer.wrap(ByteArray(b.remaining()).also { b.duplicate().get(it) })) } }

    private fun clip(stop: () -> Boolean): Clip? { if (clip == null) encodeRate(0, stop); return clip }

    /** Decodes the clip over and over. [onFrame] releases each output buffer and returns false to end. */
    private fun decode(surface: Surface?, asFastAsPossible: Boolean, stop: () -> Boolean, onFrame: (MediaCodec, Int, Long) -> Boolean) {
        val k = clip(stop) ?: return; val c = MediaCodec.createDecoderByType(k.format.getString(MediaFormat.KEY_MIME)!!); val info = MediaCodec.BufferInfo()
        val done = CountDownLatch(1); if (surface != null) releasing.set(done)
        try {
            val base = MediaFormat(k.format).apply { if (surface == null) setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420Flexible) }
            if (asFastAsPossible) configure(c, base) { c.configure(it, surface, null, 0) } else c.configure(base, surface, null, 0)
            c.start(); var fed = 0L; var last = System.nanoTime()
            while (!stop()) {
                val i = c.dequeueInputBuffer(1000)
                if (i >= 0) { val f = k.frames[(fed % k.frames.size).toInt()]; c.getInputBuffer(i)!!.run { clear(); put(f) }; c.queueInputBuffer(i, 0, f.size, fed * 1_000_000L / FPS, if (k.key[(fed % k.frames.size).toInt()]) MediaCodec.BUFFER_FLAG_KEY_FRAME else 0); fed++ }
                val o = c.dequeueOutputBuffer(info, 1000)
                if (o >= 0) { last = System.nanoTime(); if (!onFrame(c, o, info.presentationTimeUs)) return }
                check(System.nanoTime() - last < 10_000_000_000L) { "Decoder stopped responding" }
            }
        } finally { runCatching { c.stop() }; c.release(); done.countDown(); releasing.compareAndSet(done, null) }
    }

    fun decodeRate(ms: Int, stop: () -> Boolean): Double {
        var n = 0; var t0 = 0L; var rate = -1.0
        decode(null, true, stop) { c, o, _ ->
            c.releaseOutputBuffer(o, false); val now = System.nanoTime(); if (t0 == 0L) t0 = now else n++
            if (now - t0 >= ms * 1_000_000L) { rate = n * 1e9 / (now - t0); false } else true
        }
        return if (stop()) -1.0 else rate
    }

    /** Plays the clip at normal speed. Returns the share of frames ready in time, in percent. */
    fun play(surface: Surface, ms: Int, stop: () -> Boolean): Double {
        var t0 = 0L; var n = 0; var good = 0
        decode(surface, false, stop) { c, o, pts ->
            val now = System.nanoTime(); if (t0 == 0L) t0 = now + 50_000_000L - pts * 1000
            val due = t0 + pts * 1000; n++
            if (now <= due) { good++; if (due - now > 20_000_000L) Thread.sleep((due - now) / 1_000_000L - 15) }
            // A late frame is shown at once, and the clock moves so one stall isn't counted for every frame after it.
            if (now > due) { t0 += now - due; c.releaseOutputBuffer(o, true) } else c.releaseOutputBuffer(o, due)
            due - (t0) < ms * 1_000_000L
        }
        return if (stop() || n < 10) -1.0 else 100.0 * good / n
    }
    fun close() { clip = null }
}
