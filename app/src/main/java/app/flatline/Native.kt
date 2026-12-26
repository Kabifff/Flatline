package app.flatline

object Native {
    init { System.loadLibrary("flatline") }
    external fun cancel(on: Boolean)
    external fun cpu(kernel: Int, threads: Int, ms: Int): Double
    external fun memCopy(threads: Int, ms: Int): Double
    external fun memLatency(ms: Int): Double
    external fun aiFloat(threads: Int, ms: Int): Double
    external fun aiInt8(threads: Int, ms: Int): Double
    /** seq write MB/s, seq read MB/s, random read IOPS, random write IOPS; null when it failed or was cancelled. */
    external fun storage(path: String, fileMb: Int, msPerPart: Int): DoubleArray?
    /** Works out the known answers for [verify]. Call it while the phone is cool. */
    external fun learn()
    /** checks, wrong answers, last CPU core that got one wrong (-1 = unknown). */
    external fun verify(threads: Int, ms: Int): LongArray
    /** GPU name, or "!" and the reason Vulkan can't be used. */
    external fun vkInfo(): String
    /** Seconds per frame; empty when unavailable or cancelled. */
    external fun vkFrames(rays: Boolean, width: Int, height: Int, ms: Int): DoubleArray
    external fun vkCheck(seed: Int): LongArray?
    external fun vkClose()
}
