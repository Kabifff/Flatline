package app.flatline

import android.content.Context
import android.os.Build
import android.provider.Settings
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/** Runs are kept as raw journals; scores are recomputed from them, so a new baseline re-scores old runs too. */
class Store(private val ctx: Context) {
    private val dir = File(ctx.filesDir, "runs").apply { mkdirs() }
    private val baselineFile = File(ctx.filesDir, "baseline.json")
    val prefs = ctx.getSharedPreferences("settings", Context.MODE_PRIVATE)!!
    val bootCount: Int get() = Settings.Global.getInt(ctx.contentResolver, Settings.Global.BOOT_COUNT, 0)

    fun file(id: String) = File(dir, "$id.log")
    fun load(id: String): RunData? = file(id).takeIf { it.exists() }?.let { RunData.parse(Journal.read(it)) }
    fun all(): List<RunData> = dir.listFiles().orEmpty().filter { it.extension == "log" }.sortedByDescending { it.name }
        .mapNotNull { f -> runCatching { RunData.parse(Journal.read(f)) }.getOrNull() }
    fun delete(id: String) { file(id).delete(); export(id)?.delete() }
    fun summary(run: RunData) = Scoring.summarize(run, bootCount, baseline())

    /** A run that was going when the app died, on this same boot: it can be continued. */
    fun interrupted(): RunData? = all().firstOrNull { it.ended == null && it.bootCount == bootCount }

    /** Scores every run that a power loss or restart cut off. Safe to call any number of times. */
    fun finishAfterBoot(): List<Pair<RunData, Summary>> = synchronized(Store::class.java) {
        all().filter { it.ended == null && it.bootCount != bootCount && it.events.none { e -> e.kind == "scored" } }.map { run ->
            val s = summary(run); writeExport(run, s) // before the marker, so a crash here retries on next launch
            Journal(file(run.id)).use { it.write(JSONObject().put("t", "e").put("el", 0).put("k", "scored").put("d", s.outcome.name)) }
            run to s
        }
    }

    fun baseline(): Baseline = runCatching {
        val o = JSONObject(baselineFile.readText()); val v = o.getJSONObject("values")
        Baseline(Metric.entries.associateWith { v.getDouble(it.key) }, o.getDouble("runtimeMin"), o.getDouble("stability"), o.getString("name"), true)
    }.getOrDefault(Baseline.PROVISIONAL)

    fun setBaseline(b: Baseline?) {
        if (b == null) { baselineFile.delete(); return }
        val v = JSONObject(); b.values.forEach { (m, x) -> v.put(m.key, x) }
        baselineFile.writeText(JSONObject().put("name", b.name).put("runtimeMin", b.runtimeMin).put("stability", b.stability).put("values", v).toString())
    }

    var config: Config
        get() = runCatching { Config.fromJson(JSONObject(prefs.getString("config", null)!!)) }.getOrDefault(Config())
        set(c) = prefs.edit().putString("config", c.toJson().toString()).apply()

    private fun export(id: String) = ctx.getExternalFilesDir("results")?.let { File(it, "$id.json") }
    /** Copy for `adb pull /sdcard/Android/data/app.flatline/files/results`. */
    fun writeExport(run: RunData, s: Summary) { runCatching { export(run.id)?.writeText(json(run, s)) } }

    fun json(run: RunData, s: Summary): String {
        val base = baseline()
        val o = JSONObject().put("run", run.header).put("gpu", run.events.lastOrNull { it.kind == "gpu" }?.detail ?: JSONObject.NULL).put("outcome", s.outcome.name).put("ranked", s.caveats.isEmpty()).put("caveats", JSONArray(s.caveats))
            .put("score", s.score ?: JSONObject.NULL).put("performance", s.performance ?: JSONObject.NULL).put("endurance", s.endurance ?: JSONObject.NULL)
            .put("stability", s.stability ?: JSONObject.NULL).put("runtimeMin", s.runtimeMin).put("coolingMin", s.coolingMin).put("energyWh", s.energyWh)
            .put("peakBatteryC", s.peakBatC).put("firstLevel", s.firstLevel).put("lastLevel", s.lastLevel).put("loops", s.loops)
            .put("baseline", base.name).put("baselineMeasured", base.measured)
        o.put("averages", JSONObject().also { a -> s.means.forEach { (m, v) -> a.put(m.key, v) } })
        o.put("measurements", JSONArray().also { a -> run.measures.forEach { a.put(JSONObject().put("loop", it.loop).put("metric", it.metric.key).put("value", it.value)) } })
        return o.toString(2)
    }

    fun csv(run: RunData) = buildString {
        val t0 = run.samples.firstOrNull()?.el ?: 0
        appendLine("type,seconds,battery_pct,volts,milliamps,battery_c,thermal_status,cpu_mhz,visible,charging,power_saving,cooling,loop,metric,value,unit")
        run.samples.forEach { appendLine("sample,${(it.el - t0) / 1000},${it.level},${it.mv / 1000.0},${it.ma},${it.batC},${it.thermal},${it.mhz},${it.visible},${it.plugged},${it.saver},${it.cooling},,,,") }
        run.measures.forEach { appendLine("measurement,${(it.el - t0) / 1000},,,,,,,,,,,${it.loop},${it.metric.key},${it.value},${it.metric.unit}") }
    }

    companion object {
        val isEmulator get() = Build.HARDWARE in setOf("ranchu", "goldfish") || Build.PRODUCT.startsWith("sdk_")
    }
}
