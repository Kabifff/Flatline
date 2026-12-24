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
}
