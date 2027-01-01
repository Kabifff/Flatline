package app.flatline

import org.json.JSONObject

enum class Mode(val label: String, val blurb: String) {
    DRAIN("Drain to zero", "Runs until the battery dies. Scored on the next boot."),
    STRESS("Stability loop", "Repeat selected tests to measure stability."),
    QUICK("Quick benchmark", "One loop, about 6 minutes, performance score only."),
    RECHARGE("Recharge log", "Records charging speed and heat until the battery is full."),
}

enum class Phase(val label: String, val everyday: Boolean = false) {
    CPU_SINGLE("CPU single-core"), CPU_MULTI("CPU multi-core"), GPU_SCENE("3D scene (OpenGL)"), GPU_COMPUTE("GPU compute"),
    VULKAN("3D scene (Vulkan)"), RAYS("Ray tracing"), MEMORY("Memory"), STORAGE("Storage and database"), AI("AI on CPU"),
    VIDEO("Video encode and decode"), WEB("Web pages"), WORK("Everyday work"), BURN("Everything at once"), VERIFY("Error check"),
    GAME("Game at 60 fps", true), PLAYBACK("Video playback", true), CAMERA("Camera recording", true), BROWSE("Reading web pages", true),
    TOMOGRAPHY("CT reconstruction", true), GRAVITY("Stellar gravity", true),
    LIGHT("Light app use", true), IDLE("Screen on, idle", true),
}

/** What a drain simulates. Each profile has its own score, and scores from different profiles are not comparable. */
enum class Profile(val label: String, val blurb: String, val phases: Set<Phase>, val runtimeRef: Double, val stabilityRef: Double) {
    TORTURE("Torture", "Every test, flat out", Phase.entries.filter { !it.everyday }.toSet(), 200.0, .70),
    GAMING("Gaming", "3D at 60 fps with game-like CPU load", setOf(Phase.GAME), 330.0, .95),
    VIDEO("Video", "Full HD video, played nonstop", setOf(Phase.PLAYBACK), 1100.0, .95),
    CAMERA("Camera", "Full HD recording. Nothing is saved", setOf(Phase.CAMERA), 270.0, .95),
    MIXED("Mixed use", "Browsing, video, a game, apps and idle time", setOf(Phase.GAME, Phase.PLAYBACK, Phase.BROWSE, Phase.LIGHT, Phase.IDLE), 540.0, .95),
}

/** Settings that affect the score. Only standard settings give results that can be compared. */
data class Config(
    val phaseSec: Int = 20,
    val renderHeight: Int = 1440,
    val brightnessPct: Int = 50,
    val threads: Int = 0, // 0 = one per core
    val profile: Profile = Profile.TORTURE,
    val phases: Set<Phase> = profile.phases,
    val stopAt: Int = 0,
    val pauseAt: Int = 50,
    val repeats: Int = 20,
    val width: Int = 0,
    val neon: Boolean = false,
    val startC: Int = 0,
    val restSec: Int = 60,
    val shuffle: Boolean = false,
    val scene: Int = 0,
    val cap: Int = 60,
    val sweep: Boolean = false,
    val requirePower: Boolean = false,
) {
    val renderWidth get() = if (width > 0) width else renderHeight * 16 / 9
    val loopSeconds get() = phaseSec * (phases.size + if (Phase.BURN in phases) 1 else 0)
    val isStandard get() = this == standard(profile)
    /** Scored measurements these settings should produce. */
    val expected: Set<Metric> get() = Metric.entries.filter { it.phase in phases && it.weight > 0 }.toSet()

    fun toJson() = JSONObject().put("phaseSec", phaseSec).put("renderHeight", renderHeight).put("brightnessPct", brightnessPct)
        .put("stopAt", stopAt).put("pauseAt", pauseAt).put("repeats", repeats).put("width", width).put("neon", neon)
        .apply { if (requirePower) put("requirePower",true) }
        .apply { if (sweep) put("sweep",true) }
        .apply { if (scene != 0 || cap != 60) put("scene",scene).put("cap",cap) }
        .apply { if (startC > 0) put("startC", startC).put("restSec", restSec).put("shuffle", shuffle) }
        .put("threads", threads).put("profile", profile.name).put("phases", phases.sorted().joinToString(",") { it.name })

    companion object {
        fun standard(p: Profile) = if (p == Profile.TORTURE) Config() else Config(phaseSec = 60, renderHeight = 1080, profile = p)

        fun fromJson(o: JSONObject): Config {
            val p = Profile.entries.find { it.name == o.optString("profile") } ?: Profile.TORTURE
            val d = standard(p)
            return Config(
                o.optInt("phaseSec", d.phaseSec).coerceIn(2, 120), o.optInt("renderHeight", d.renderHeight).coerceIn(180, 2160),
                o.optInt("brightnessPct", 50).coerceIn(1, 100), o.optInt("threads", 0).coerceIn(0, 64), p,
                o.optString("phases").split(",").mapNotNull { n -> Phase.entries.find { it.name == n } }.toSet().ifEmpty { p.phases },
                o.optInt("stopAt", 0).coerceIn(0, 99), o.optInt("pauseAt", 50).coerceIn(38, 50),
                o.optInt("repeats", 20).coerceIn(2, 100), o.optInt("width", 0).let { if (it in 180..4320) it else 0 }, o.optBoolean("neon"),
                o.optInt("startC").takeIf { it in 25..37 } ?: 0,
                o.optInt("restSec",60).coerceIn(0,1800), o.optBoolean("shuffle"),
                o.optInt("scene").takeIf { it in scenes.indices } ?: 0,
                o.optInt("cap",60).takeIf { it in listOf(0,30,60,90,120) } ?: 60, o.optBoolean("sweep"), o.optBoolean("requirePower"),
            )
        }
    }
}

/** Bump when weights, references or tests change: scores from different versions are not comparable. */
const val SCORE_VERSION = 2

enum class Metric(
    val key: String, val label: String, val unit: String, val group: String, val phase: Phase,
    /** 0 = shown but not scored, because not every phone has it. */
    val weight: Double,
    /** Provisional value for a Galaxy S26 Ultra. An estimate, not a measurement: see README, "Calibration". */
    val reference: Double, val lowerIsBetter: Boolean = false,
) {
    CPU_SINGLE("cpu_single", "Single-core", "pts", "CPU", Phase.CPU_SINGLE, .12, 9000.0),
    CPU_MULTI("cpu_multi", "Multi-core", "pts", "CPU", Phase.CPU_MULTI, .15, 42000.0),
    GPU_SCENE("gpu_scene", "3D scene, OpenGL", "fps", "GPU", Phase.GPU_SCENE, .07, 60.0),
    GPU_LOW("gpu_low", "OpenGL, slowest 1%", "fps", "GPU", Phase.GPU_SCENE, .02, 45.0),
    GPU_COMPUTE("gpu_compute", "Compute", "GFLOPS", "GPU", Phase.GPU_COMPUTE, .06, 1200.0),
    VK_SCENE("vk_scene", "3D scene, Vulkan", "fps", "GPU", Phase.VULKAN, .13, 60.0),
    VK_RAYS("vk_rays", "Ray tracing", "fps", "GPU", Phase.RAYS, .0, 60.0),
    MEM_COPY("mem_copy", "Copy bandwidth", "GB/s", "Memory", Phase.MEMORY, .04, 30.0),
    MEM_LAT("mem_lat", "Latency", "ns", "Memory", Phase.MEMORY, .03, 130.0, true),
    STO_SEQ_W("sto_seq_w", "Sequential write", "MB/s", "Storage", Phase.STORAGE, .015, 2000.0),
    STO_SEQ_R("sto_seq_r", "Sequential read", "MB/s", "Storage", Phase.STORAGE, .015, 3000.0),
    STO_RAND_R("sto_rand_r", "Random 4K read", "IOPS", "Storage", Phase.STORAGE, .025, 10000.0),
    STO_RAND_W("sto_rand_w", "Random 4K write", "IOPS", "Storage", Phase.STORAGE, .015, 9000.0),
    STO_DB("sto_db", "SQLite", "rows/s", "Storage", Phase.STORAGE, .02, 150000.0),
    AI_F32("ai_f32", "CPU float inference", "inf/s", "AI", Phase.AI, .03, 2500.0),
    AI_I8("ai_i8", "CPU int8 inference", "inf/s", "AI", Phase.AI, .03, 2500.0),
    VIDEO_ENC("video_enc", "Video encoding", "fps", "Video", Phase.VIDEO, .04, 240.0),
    VIDEO_DEC("video_dec", "Video decoding", "fps", "Video", Phase.VIDEO, .03, 480.0),
    WEB("web", "Web pages", "pages/s", "Work", Phase.WEB, .06, 150.0),
    WORK("work", "Everyday work", "tasks/s", "Work", Phase.WORK, .06, 30.0),
    BURN_GPU("burn_gpu", "3D scene under full load", "fps", "GPU", Phase.BURN, .04, 45.0),
    GAME_FPS("game_fps", "Game frame rate", "fps", "Smoothness", Phase.GAME, 1.0, 60.0),
    PLAY("play", "Video frames on time", "%", "Smoothness", Phase.PLAYBACK, 1.0, 100.0),
    CAMERA("camera", "Camera frame rate", "fps", "Smoothness", Phase.CAMERA, 1.0, 30.0),
    BROWSE("browse", "Smooth scrolling", "%", "Smoothness", Phase.BROWSE, 1.0, 100.0),
    ;
    companion object { val byKey = entries.associateBy { it.key } }
}

data class Sample(
    val el: Long, val level: Int, val mv: Int, val ma: Double, val batC: Double, val thermal: Int, val headroom: Double,
    val mhz: Int, val visible: Boolean, val plugged: Boolean, val saver: Boolean, val cooling: Boolean,
    /** Charge left according to the phone's fuel gauge, in mAh; 0 when it does not report one. */
    val chargeMah: Double = 0.0,
)
data class Measure(val el: Long, val loop: Int, val metric: Metric, val value: Double)
/** One round of error checks: how many answers were compared, and how many were wrong. */
data class Check(val el: Long, val loop: Int, val checks: Long, val errors: Long, val core: Int, val gpuChecks: Long, val gpuErrors: Long)
data class Event(val el: Long, val kind: String, val detail: String)

class RunData(val header: JSONObject, val samples: List<Sample>, val measures: List<Measure>, val events: List<Event>, val checks: List<Check> = emptyList()) {
    val id: String get() = header.getString("id")
    val mode: Mode get() = Mode.entries.find { it.name == header.optString("mode") } ?: Mode.QUICK
    val config: Config get() = Config.fromJson(header.optJSONObject("config") ?: JSONObject())
    val bootCount: Int get() = header.optInt("boot", -1)
    val profile: Profile get() = config.profile
    val title: String get() = if (config.scienceOnly) "Catalyst" else if (config.sweep) "Resolution sweep" else if (config.startC>0) "Precision" else if (mode == Mode.DRAIN && config.stopAt > 0) "Drain to ${config.stopAt}% · ${profile.label}" else if (mode == Mode.DRAIN) "${mode.label} · ${profile.label}" else mode.label
    val wall: Long get() = header.optLong("wall")
    val ended: String? get() = events.lastOrNull { it.kind == "end" }?.detail

    companion object {
        fun parse(lines: List<JSONObject>): RunData? {
            val header = lines.firstOrNull { it.optString("t") == "start" } ?: return null
            val s = ArrayList<Sample>(); val m = ArrayList<Measure>(); val e = ArrayList<Event>(); val c = ArrayList<Check>()
            for (o in lines) when (o.optString("t")) {
                "s" -> s += Sample(o.getLong("el"), o.getInt("lvl"), o.optInt("mv"), o.optDouble("ma", 0.0), o.optDouble("tc", 0.0),
                    o.optInt("th"), o.optDouble("hr", 0.0), o.optInt("mhz"), o.optBoolean("vis"), o.optBoolean("plug"), o.optBoolean("ps"), o.optBoolean("cool"), o.optDouble("cc", 0.0))
                "m" -> Metric.byKey[o.optString("k")]?.let { k -> m += Measure(o.getLong("el"), o.getInt("loop"), k, o.getDouble("v")) }
                "c" -> c += Check(o.getLong("el"), o.getInt("loop"), o.getLong("n"), o.getLong("bad"), o.optInt("core", -1), o.optLong("gn"), o.optLong("gbad"))
                "e" -> e += Event(o.getLong("el"), o.optString("k"), o.optString("d"))
            }
            return RunData(header, s, m, e, c)
        }
    }
}
