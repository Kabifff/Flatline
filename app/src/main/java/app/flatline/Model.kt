package app.flatline

import org.json.JSONObject

enum class Mode(val label: String, val blurb: String) {
    DRAIN("Drain to zero", "Loops every test until the battery dies. Scored on the next boot."),
    STRESS("Stability loop", "20 loops, then a stability percentage."),
    QUICK("Quick benchmark", "One loop, a few minutes, performance score only."),
}

enum class Phase(val label: String) {
    CPU_SINGLE("CPU single-core"), CPU_MULTI("CPU multi-core"), GPU_SCENE("3D scene"), GPU_COMPUTE("GPU compute"),
    MEMORY("Memory"), STORAGE("Storage and database"), AI("AI on CPU"), WORK("Everyday work"), BURN("Everything at once"),
}

/** Settings that affect the score. Only [ranked] settings give results that can be compared. */
data class Config(
    val phaseSec: Int = 20,
    val renderHeight: Int = 1440,
    val brightnessPct: Int = 50,
    val threads: Int = 0, // 0 = one per core
    val phases: Set<Phase> = Phase.entries.toSet(),
) {
    val isStandard get() = this == Config()

    fun toJson() = JSONObject().put("phaseSec", phaseSec).put("renderHeight", renderHeight).put("brightnessPct", brightnessPct)
        .put("threads", threads).put("phases", phases.sorted().joinToString(",") { it.name })

    companion object {
        fun fromJson(o: JSONObject) = Config(
            o.optInt("phaseSec", 20).coerceIn(2, 120), o.optInt("renderHeight", 1440).coerceIn(180, 2160),
            o.optInt("brightnessPct", 50).coerceIn(1, 100), o.optInt("threads", 0).coerceIn(0, 64),
            o.optString("phases").split(",").mapNotNull { n -> Phase.entries.find { it.name == n } }.toSet()
                .ifEmpty { Phase.entries.toSet() },
        )
    }
}

enum class Metric(
    val key: String, val label: String, val unit: String, val group: String, val weight: Double,
    /** Provisional value for a Galaxy S26 Ultra. An estimate, not a measurement: see README, "Calibration". */
    val reference: Double, val lowerIsBetter: Boolean = false,
) {
    CPU_SINGLE("cpu_single", "Single-core", "pts", "CPU", .14, 9000.0),
    CPU_MULTI("cpu_multi", "Multi-core", "pts", "CPU", .18, 42000.0),
    GPU_SCENE("gpu_scene", "3D scene", "fps", "GPU", .16, 60.0),
    GPU_LOW("gpu_low", "3D scene, slowest 1%", "fps", "GPU", .05, 45.0),
    GPU_COMPUTE("gpu_compute", "Compute", "GFLOPS", "GPU", .07, 1200.0),
    MEM_COPY("mem_copy", "Copy bandwidth", "GB/s", "Memory", .05, 30.0),
    MEM_LAT("mem_lat", "Latency", "ns", "Memory", .04, 130.0, true),
    STO_SEQ_W("sto_seq_w", "Sequential write", "MB/s", "Storage", .02, 2000.0),
    STO_SEQ_R("sto_seq_r", "Sequential read", "MB/s", "Storage", .02, 3000.0),
    STO_RAND_R("sto_rand_r", "Random 4K read", "IOPS", "Storage", .03, 10000.0),
    STO_RAND_W("sto_rand_w", "Random 4K write", "IOPS", "Storage", .02, 9000.0),
    STO_DB("sto_db", "SQLite", "rows/s", "Storage", .02, 150000.0),
    AI_F32("ai_f32", "Float inference", "inf/s", "AI", .05, 2500.0),
    AI_I8("ai_i8", "Int8 inference", "inf/s", "AI", .05, 2500.0),
    WORK("work", "Everyday work", "tasks/s", "Work", .06, 30.0),
    BURN_GPU("burn_gpu", "3D scene under full load", "fps", "GPU", .04, 45.0),
    ;
    companion object { val byKey = entries.associateBy { it.key } }
}

data class Sample(
    val el: Long, val level: Int, val mv: Int, val ma: Double, val batC: Double, val thermal: Int, val headroom: Double,
    val mhz: Int, val visible: Boolean, val plugged: Boolean, val saver: Boolean, val cooling: Boolean,
)
data class Measure(val el: Long, val loop: Int, val metric: Metric, val value: Double)
data class Event(val el: Long, val kind: String, val detail: String)

class RunData(val header: JSONObject, val samples: List<Sample>, val measures: List<Measure>, val events: List<Event>) {
    val id: String get() = header.getString("id")
    val mode: Mode get() = Mode.entries.find { it.name == header.optString("mode") } ?: Mode.QUICK
    val config: Config get() = Config.fromJson(header.optJSONObject("config") ?: JSONObject())
    val bootCount: Int get() = header.optInt("boot", -1)
    val wall: Long get() = header.optLong("wall")
    val ended: String? get() = events.lastOrNull { it.kind == "end" }?.detail

    companion object {
        fun parse(lines: List<JSONObject>): RunData? {
            val header = lines.firstOrNull { it.optString("t") == "start" } ?: return null
            val s = ArrayList<Sample>(); val m = ArrayList<Measure>(); val e = ArrayList<Event>()
            for (o in lines) when (o.optString("t")) {
                "s" -> s += Sample(o.getLong("el"), o.getInt("lvl"), o.optInt("mv"), o.optDouble("ma", 0.0), o.optDouble("tc", 0.0),
                    o.optInt("th"), o.optDouble("hr", 0.0), o.optInt("mhz"), o.optBoolean("vis"), o.optBoolean("plug"), o.optBoolean("ps"), o.optBoolean("cool"))
                "m" -> Metric.byKey[o.optString("k")]?.let { k -> m += Measure(o.getLong("el"), o.getInt("loop"), k, o.getDouble("v")) }
                "e" -> e += Event(o.getLong("el"), o.optString("k"), o.optString("d"))
            }
            return RunData(header, s, m, e)
        }
    }
}
