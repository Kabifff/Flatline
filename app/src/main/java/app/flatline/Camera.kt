package app.flatline

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.hardware.camera2.CameraCaptureSession
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraDevice
import android.hardware.camera2.CameraManager
import android.hardware.camera2.CaptureRequest
import android.hardware.camera2.params.OutputConfiguration
import android.hardware.camera2.params.SessionConfiguration
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.util.Range
import android.view.Surface
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

/** Records Full HD video from the main camera, without sound, and throws it away: nothing is ever written to storage. */
object Camera {
    fun allowed(ctx: Context) = ctx.checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED
    @Volatile private var busy: CountDownLatch? = null
    fun awaitRelease() { busy?.await(1500, TimeUnit.MILLISECONDS) }

    /** Frames recorded per second, out of 30. */
    @SuppressLint("MissingPermission")
    fun record(ctx: Context, preview: Surface, ms: Int, stop: () -> Boolean): Double? {
        check(allowed(ctx)) { "Camera permission was not given" }
        val mgr = ctx.getSystemService(CameraManager::class.java)
        val id = mgr.cameraIdList.firstOrNull { mgr.getCameraCharacteristics(it).get(CameraCharacteristics.LENS_FACING) == CameraCharacteristics.LENS_FACING_BACK } ?: mgr.cameraIdList.firstOrNull() ?: error("No camera")
        val ranges = mgr.getCameraCharacteristics(id).get(CameraCharacteristics.CONTROL_AE_AVAILABLE_TARGET_FPS_RANGES).orEmpty()
        val range = ranges.firstOrNull { it == Range(30, 30) } ?: ranges.maxByOrNull { it.lower + it.upper }
        val pool = Executors.newSingleThreadExecutor(); val opened = ArrayBlockingQueue<Any>(2); val lost = AtomicInteger(); val gone = CountDownLatch(1); busy = gone
        val (enc, mime) = Video.encoder(); var cam: CameraDevice? = null; var input: Surface? = null
        try {
            enc.configure(Video.encoderFormat(mime, MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface, 17_000_000), null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            input = enc.createInputSurface(); enc.start()
            mgr.openCamera(id, pool, object : CameraDevice.StateCallback() {
                override fun onOpened(c: CameraDevice) { opened.offer(c) }
                override fun onDisconnected(c: CameraDevice) { lost.set(1); c.close(); opened.offer("Another app took the camera") }
                override fun onError(c: CameraDevice, e: Int) { lost.set(1); c.close(); opened.offer("Camera error $e") }
            })
            val c = opened.poll(5, TimeUnit.SECONDS) ?: error("Camera did not open"); if (c !is CameraDevice) error(c.toString()); cam = c
            val sessions = ArrayBlockingQueue<Any>(1)
            c.createCaptureSession(SessionConfiguration(SessionConfiguration.SESSION_REGULAR, listOf(OutputConfiguration(preview), OutputConfiguration(input)), pool, object : CameraCaptureSession.StateCallback() {
                override fun onConfigured(s: CameraCaptureSession) { sessions.offer(s) }
                override fun onConfigureFailed(s: CameraCaptureSession) { sessions.offer("Camera refused these settings") }
            }))
            val s = sessions.poll(5, TimeUnit.SECONDS) ?: error("Camera did not start"); if (s !is CameraCaptureSession) error(s.toString())
            s.setSingleRepeatingRequest(c.createCaptureRequest(CameraDevice.TEMPLATE_RECORD).apply { addTarget(preview); addTarget(input); range?.let { set(CaptureRequest.CONTROL_AE_TARGET_FPS_RANGE, it) } }.build(), pool, object : CameraCaptureSession.CaptureCallback() {})
            val info = MediaCodec.BufferInfo(); var t0 = 0L; var n = 0; val start = System.nanoTime(); var now = start
            while (!stop() && lost.get() == 0 && now - start < ms * 1_000_000L) {
                val o = enc.dequeueOutputBuffer(info, 20_000); now = System.nanoTime()
                if (o >= 0) { enc.releaseOutputBuffer(o, false); if (info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG == 0) { if (now - start < 1_000_000_000L) Unit else if (t0 == 0L) t0 = now else n++ } } // the first second is start-up
            }
            if (lost.get() != 0) error(opened.poll()?.toString() ?: "Camera was lost")
            return if (stop() || t0 == 0L) null else n * 1e9 / (now - t0)
        } finally {
            runCatching { cam?.close() }; runCatching { enc.stop() }; enc.release(); input?.release(); pool.shutdown(); gone.countDown()
        }
    }
}
