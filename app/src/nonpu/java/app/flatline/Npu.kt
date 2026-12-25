package app.flatline

import android.content.Context

/** The standard build has no NPU test, because it needs Qualcomm's proprietary runtime. See README, "NPU test". */
object Npu {
    const val BUILT_IN = false
    var info = "Not in this build"; private set
    fun rate(ctx: Context, ms: Int, stop: () -> Boolean): Double? = null
    fun close() {}
}
