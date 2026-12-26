package app.flatline

import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.ceil
import kotlin.math.sqrt
import kotlin.math.roundToInt

object Diagnostics {
    data class Frames(val fps: Double, val low: Double, val tail: Double?, val stalls: Int, val count: Int, val warmPeak: Double, val trace: List<Double>) {
        fun encode(name: String) = JSONObject().put("name", name).put("fps", fps).put("low", low)
            .put("tail", tail).put("stalls", stalls).put("count", count).put("warmPeak",warmPeak).put("trace", JSONArray(trace)).toString()
    }
    fun frames(seconds: List<Double>): Frames? {
        val t = seconds.drop(seconds.size / 10)
        if (t.size < 3 || t.any { !it.isFinite() || it <= 0 }) return null
        val order = t.sortedDescending()
        fun low(n: Int) = 1.0 / order.take(maxOf(1, t.size / n)).average()
        val threshold = maxOf(.05, order[t.size / 2] * 2)
        // Peak per bucket keeps individual hitches visible on long runs.
        val trace = t.chunked(ceil(t.size / 120.0).toInt()).map { (it.max() * 10000).roundToInt() / 10.0 }
        return Frames(1 / t.average(), low(100), if (t.size >= 1000) low(1000) else null,
            t.count { it > threshold }, t.size, (seconds.take(seconds.size/10).maxOrNull() ?: 0.0)*1000, trace)
    }

    fun median(xs: List<Double>): Double {
        val s = xs.sorted()
        return (s[(s.size - 1) / 2] + s[s.size / 2]) / 2
    }

    fun complete(run: RunData, base: Baseline): List<Pair<Int, Double>> {
        val expected = run.config.expected
        val full = run.measures.groupBy { it.loop }.filterValues { ms ->
            expected.isNotEmpty() && ms.map { it.metric }.containsAll(expected)
        }
        return Scoring.loopIndex(run, base).filter { it.first in full }
    }

    fun efficiency(s: Summary): Double? {
        val performance = s.performance ?: return null
        if (s.runtimeMin < 1 || s.energyWh <= 0 || s.coolingMin > 0) return null
        return performance * s.runtimeMin / (60 * s.energyWh)
    }

    fun prediction(s: Summary): Double? {
        val drop = s.firstLevel - s.lastLevel
        return if (drop >= 10 && s.runtimeMin >= 10 && s.coolingMin == 0.0) s.runtimeMin * 100 / drop else null
    }

    fun pooled(runs: List<RunData>): Baseline? {
        val first = runs.firstOrNull() ?: return null
        val bases = runs.distinctBy { it.id }.filter {
            it.profile == first.profile && it.header.optString("model") == first.header.optString("model") &&
                it.header.optInt("storageGb") == first.header.optInt("storageGb") && it.mode == Mode.DRAIN
        }.mapNotNull { r ->
            val s = Scoring.summarize(r, r.bootCount + 1, Baseline.provisional(r.profile))
            if (r.events.none { it.kind == "scored" && it.detail == "DRAINED" }) null else Scoring.baselineFrom(r, s, "")
        }
        if (bases.size < 3) return null
        return Baseline(Metric.entries.associateWith { m -> median(bases.map { it.values.getValue(m) }) },
            median(bases.map { it.runtimeMin }), median(bases.map { it.stability }), "Median of ${bases.size} clean drains", true)
    }

    fun health(run: RunData, s: Summary, base: Baseline): List<String> = buildList {
        if (s.errors > 0) add("${s.errors} wrong answers. Repeat after cooling before trusting this result.")
        else if (s.checks > 0) add("${s.checks} calculations checked without an error.")
        else add("Calculation integrity was not measured.")
        if (run.samples.none { it.plugged } && run.samples.all { it.ma > 0 }) {
            efficiency(s)?.let { add("%.1f performance points per watt · whole phone, estimated".format(it)) }
            if (run.mode == Mode.DRAIN) prediction(s)?.let { add("%.1f h projected from full under this workload".format(it / 60)) }
        }
        val loops = complete(run, base)
        val values = loops.map { it.second }
        if (values.size >= 2) {
            val avg = values.average()
            val sd = sqrt(values.sumOf { (it - avg) * (it - avg) } / (values.size - 1))
            add("%d complete loops · mean %.0f ± %.0f SD · median %.0f".format(values.size, avg, sd, median(values)))
            add("Peak %.0f · sustained %.0f pts (second half)".format(values.max(), median(values.drop(values.size / 2))))
            val ref = values.take(2).max()
            val drop = values.indexOfFirst { it < .9 * ref }
            if (drop >= 0) {
                val recovered = values.indices.firstOrNull { it > drop && values[it] >= .95 * ref }
                fun elapsed(i: Int) = run.measures.last { it.loop == loops[i].first }.el
                add("Below 90% of initial speed in loop ${loops[drop].first}. " +
                    if (recovered == null) "No recovery to 95% observed." else "Recovered to 95% after ${(elapsed(recovered) - elapsed(drop)) / 1000}s.")
            }
        }
        if (s.coolingMin > 0 || s.peakThermal >= 3) add("Thermal pressure recorded. Let the phone cool before repeating.")
        Report.battery(run)?.let {
            add("Capacity %.0f mAh · %s confidence".format(it.fullMah, if (it.fromGauge && s.firstLevel - s.lastLevel >= 90) "higher, charge counter" else "limited, estimate"))
        }
        if (run.events.any { it.kind == "skipped" }) add("Some tests did not run. See the event log before comparing.")
    }
}
