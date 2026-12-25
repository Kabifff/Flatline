package app.flatline

import android.content.Context
import android.os.SystemClock
import com.qualcomm.qti.QnnDelegate
import com.qualcomm.qti.QnnDelegate.Options.BackendType
import com.qualcomm.qti.QnnDelegate.Options.HtpPerformanceMode
import org.tensorflow.lite.Interpreter
import java.nio.ByteBuffer
import java.nio.ByteOrder

/** Runs an int8 image network on the Hexagon NPU. Never falls back to the CPU: a CPU number labelled "NPU" would be wrong. */
object Npu {
    const val BUILT_IN = true
    var info = "Not started"; private set
    private var delegate: QnnDelegate? = null; private var net: Interpreter? = null; private var failed = false

    private fun open(ctx: Context) {
        val model = ctx.assets.open("npu_int8.tflite").use { it.readBytes() }
        val buf = ByteBuffer.allocateDirect(model.size).order(ByteOrder.nativeOrder()).put(model); buf.rewind()
        val o = QnnDelegate.Options().apply {
            setBackendType(BackendType.HTP_BACKEND); setSkelLibraryDir(ctx.applicationInfo.nativeLibraryDir)
            setHtpPerformanceMode(HtpPerformanceMode.HTP_PERFORMANCE_BURST); setCacheDir(ctx.cacheDir.path)
        }
        check(QnnDelegate.checkCapability(QnnDelegate.Capability.HTP_RUNTIME_QUANTIZED)) { "This chip's NPU is not supported" }
        val d = QnnDelegate(o); delegate = d
        // Every operation in this network is one the NPU supports. XNNPACK is off, so nothing is quietly moved to a fast CPU path.
        val i = Interpreter(buf, Interpreter.Options().addDelegate(d).setUseXNNPACK(false).setNumThreads(1)); net = i
        info = "Qualcomm Hexagon"
    }

    /** Inferences per second, or null when the NPU can't be used. */
    @Synchronized fun rate(ctx: Context, ms: Int, stop: () -> Boolean): Double? {
        if (failed) return null
        try {
            if (net == null) open(ctx)
            val i = net!!; val x = ByteBuffer.allocateDirect(224 * 224 * 3); val y = ByteBuffer.allocateDirect(1000)
            while (x.hasRemaining()) x.put((x.position() * 31).toByte())
            repeat(3) { x.rewind(); y.rewind(); i.run(x, y) }
            val t0 = SystemClock.elapsedRealtimeNanos(); var n = 0; var el: Double
            do { x.rewind(); y.rewind(); i.run(x, y); n++; el = (SystemClock.elapsedRealtimeNanos() - t0) / 1e9 } while (el * 1000 < ms && !stop())
            return if (stop()) null else n / el
        } catch (t: Throwable) { failed = true; close(); info = "Unavailable: ${t.message}"; return null }
    }
    @Synchronized fun close() { runCatching { net?.close() }; runCatching { delegate?.close() }; net = null; delegate = null }
}
