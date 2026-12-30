package app.flatline

import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.pow

enum class Outcome(val label: String) {
    DRAINED("Ran until the battery died"), FINISHED("Finished"), STOPPED("Stopped by you"),
    RESTARTED("Phone restarted early"), POWER_LOST("Power cut out early"), INTERRUPTED("App was closed during the run"),
}

data class Baseline(val values: Map<Metric, Double>, val runtimeMin: Double, val stability: Double, val name: String, val measured: Boolean) {
    companion object {
        fun provisional(p: Profile) = Baseline(Metric.entries.associateWith { it.reference }, p.runtimeRef, p.stabilityRef, "Provisional S26 Ultra estimate", false)
    }
}

data class Summary(
    val outcome: Outcome, val score: Int?, val performance: Int?, val endurance: Int?, val stability: Double?,
    val means: Map<Metric, Double>, val groups: Map<String, Int>, val loops: Int,
    val runtimeMin: Double, val coolingMin: Double, val energyWh: Double, val peakBatC: Double, val peakThermal: Int,
    val firstLevel: Int, val lastLevel: Int,
    /** Reasons this result must not be compared with others. Empty = ranked. */
    val caveats: List<String>,
    val checks: Long, val errors: Long,
)

object Scoring {
    const val MAX_GAP_MS = 30_000L
    /** Phones shut down at 0-1%, but the gauge can jump over the last few points under heavy load. */
    const val EMPTY_LEVEL = 5

    fun outcome(run: RunData, currentBoot: Int): Outcome {
        when (run.ended) { "finished" -> return Outcome.FINISHED; "stopped" -> return Outcome.STOPPED }
        if (run.bootCount == currentBoot) return Outcome.INTERRUPTED
        val last = run.samples.lastOrNull()
        val resumedAfterEmpty = last?.plugged == true
        if (last != null && last.level <= EMPTY_LEVEL && !resumedAfterEmpty) return Outcome.DRAINED
        return if (run.events.any { it.kind == "shutdown" }) Outcome.RESTARTED else Outcome.POWER_LOST
    }

    private class Times(val activeMs: Long, val coolingMs: Long, val gapMs: Long, val hiddenMs: Long, val pluggedMs: Long, val wh: Double)

    /** Time that cannot be trusted as load (gaps, cooling pauses, charging) never counts towards runtime. */
    private fun times(run: RunData): Times {
        var active = 0L; var cool = 0L; var gap = 0L; var hidden = 0L; var plug = 0L; var wh = 0.0
        run.samples.zipWithNext { a, b ->
            val dt = b.el - a.el
            when {
                dt <= 0 -> Unit
                dt > MAX_GAP_MS -> gap += dt
                a.plugged || b.plugged -> plug += dt
                else -> {
                    if (a.cooling) cool += dt else { active += dt; if (!a.visible) hidden += dt }
                    wh += (a.mv * a.ma + b.mv * b.ma) / 2 / 1e6 * dt / 3.6e6
                }
            }
        }
        return Times(active, cool, gap, hidden, plug, wh)
    }

    fun ratio(m: Metric, value: Double, ref: Double) = if (m.lowerIsBetter) ref / value else value / ref

    private fun geomean(xs: List<Pair<Double, Double>>): Double? {
        val scored = xs.filter { it.second > 0 }; val w = scored.sumOf { it.second }
        return if (w <= 0 || scored.any { it.first <= 0 }) null else exp(scored.sumOf { ln(it.first) * it.second } / w)
    }

    fun loopIndex(run: RunData, base: Baseline): List<Pair<Int, Double>> = run.measures.groupBy { it.loop }.toSortedMap()
        .mapNotNull { (loop, ms) -> geomean(ms.map { ratio(it.metric, it.value, base.values.getValue(it.metric)) to it.metric.weight })?.let { loop to it * 1000 } }

    /** Stability of one metric: its 5th percentile loop over its 95th, so a single odd loop cannot set the result. */
    fun stability(values: List<Double>, lowerIsBetter: Boolean): Double? {
        if (values.size < 3) return null
        val s = values.map { if (lowerIsBetter) 1 / it else it }.sorted()
        fun pct(p: Double): Double { val x = p * (s.size - 1); val i = x.toInt(); return s[i] + (s[minOf(i + 1, s.size - 1)] - s[i]) * (x - i) }
        return pct(.05) / pct(.95)
    }

    fun summarize(run: RunData, currentBoot: Int, base: Baseline): Summary {
        val out = outcome(run, currentBoot)
        val t = times(run)
        val by = run.measures.filter { it.value > 0 && it.value.isFinite() }.groupBy({ it.metric }, { it.value })
        // Rates average arithmetically; latency averages directly in ns.
        val means = by.mapValues { it.value.average() }
        fun index(ms: Map<Metric, Double>) = geomean(ms.map { (m, v) -> ratio(m, v, base.values.getValue(m)) to m.weight })
        val perf = if (run.config.sweep) null else index(means)
        val stab = if (run.config.sweep) null else geomean(by.mapNotNull { (m, v) -> stability(v, m.lowerIsBetter)?.let { it to m.weight } })
        val runtime = t.activeMs / 60000.0
        val end = if (run.mode == Mode.DRAIN && out == Outcome.DRAINED && runtime > 0) runtime / base.runtimeMin else null
        val score = when {
            perf == null || run.config.startC > 0 -> null
            run.mode == Mode.QUICK -> perf
            run.mode == Mode.STRESS -> stab?.let { perf.pow(.75) * (it / base.stability).pow(.25) }
            // Everyday profiles are mostly about how long the phone lasts; torture is mostly about speed.
            end != null && stab != null && run.profile != Profile.TORTURE -> perf.pow(.25) * end.pow(.65) * (stab / base.stability).pow(.10)
            end != null && stab != null -> perf.pow(.45) * end.pow(.35) * (stab / base.stability).pow(.20)
            else -> null // A drain that did not reach empty has no endurance, so it gets no overall score.
        }
        val first = run.samples.firstOrNull(); val last = run.samples.lastOrNull()
        val checks = run.checks.sumOf { it.checks + it.gpuChecks }; val errors = run.checks.sumOf { it.errors + it.gpuErrors }
        val caveats = if (run.mode == Mode.RECHARGE) emptyList() else buildList {
            if (run.header.optBoolean("restored")) add("Restored from backup")
            if (!run.config.isStandard) add("Custom settings")
            val missing = (run.config.expected - by.keys).map { it.phase.label }.distinct()
            if (missing.isNotEmpty()) add("Did not run: ${missing.joinToString(", ").lowercase()}")
            if (run.header.optInt("scoreVersion", 1) != SCORE_VERSION) add("Older scoring version")
            if (errors > 0) add("$errors wrong calculations")
            if (run.samples.any { it.saver }) add("Power saving was on")
            if (t.pluggedMs > 0) add("Charger was connected")
            if (run.mode == Mode.DRAIN) {
                if (out != Outcome.DRAINED) add(if (run.config.stopAt > 0) "Partial discharge" else "Did not reach empty")
                if ((first?.level ?: 0) < 99) add("Started at ${first?.level ?: 0}%, not full")
            } else if (out != Outcome.FINISHED) add("Did not finish")
            val total = max(1L, t.activeMs)
            if (t.hiddenMs > total / 50) add("App was in the background for ${t.hiddenMs / 60000 + 1} min")
            if (t.gapMs > 120_000) add("${t.gapMs / 60000} min missing from the log")
            if (run.header.optBoolean("emulator")) add("Emulator")
        }
        fun pts(d: Double?) = d?.let { Math.round(it * 1000).toInt() }
        return Summary(out, pts(score), pts(perf), pts(end), stab, means,
            if (run.config.sweep) emptyMap() else means.entries.groupBy { it.key.group }.mapNotNull { (g, es) -> pts(index(es.associate { it.toPair() }))?.let { g to it } }.toMap(),
            run.measures.maxOfOrNull { it.loop } ?: 0, runtime, t.coolingMs / 60000.0, t.wh,
            run.samples.maxOfOrNull { it.batC } ?: 0.0, run.samples.maxOfOrNull { it.thermal } ?: 0,
            first?.level ?: 0, last?.level ?: 0, caveats, checks, errors)
    }

    fun baselineFrom(run: RunData, s: Summary, name: String): Baseline? {
        if (s.outcome != Outcome.DRAINED || s.caveats.isNotEmpty() || s.stability == null) return null
        return Baseline(Baseline.provisional(run.profile).values + s.means, s.runtimeMin, s.stability, name, true)
    }
}
