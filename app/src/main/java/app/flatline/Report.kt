package app.flatline

import kotlin.math.abs
import kotlin.math.roundToInt

/** Plain-language findings worked out from a run's log. */
object Report {
    private fun hm(ms: Long): String { val m = (ms / 60000.0).roundToInt(); return if (m < 60) "$m min" else "${m / 60} h ${m % 60} min" }
    private fun median(x: List<Double>) = x.sorted().let { if (it.size % 2 == 1) it[it.size / 2] else (it[it.size / 2 - 1] + it[it.size / 2]) / 2 }

    fun throttling(run: RunData, base: Baseline): List<String> {
        if (run.mode == Mode.RECHARGE || run.config.sweep) return emptyList()
        val scores = Scoring.loopIndex(run, base).toMap()
        // Compare like with like: leave out a last loop that the battery cut short.
        val full = run.measures.groupBy { it.loop }.mapValues { it.value.size }.let { n -> val most = n.values.maxOrNull() ?: 0; n.filter { it.value == most }.keys }
        val loops = scores.filterKeys { it in full }.map { (loop, s) -> run.measures.last { it.loop == loop }.el to s }
        if (loops.size < 4) return listOf("There are too few complete loops to judge slowdown. At least 4 are needed.")
        val t0 = run.samples.firstOrNull()?.el ?: loops.first().first
        fun near(el: Long) = run.samples.minByOrNull { abs(it.el - el) }
        fun at(el: Long) = near(el)?.let { " with the battery at ${it.batC.roundToInt()} °C" } ?: ""
        val start = maxOf(loops[0].second, loops[1].second)
        val smooth = loops.indices.map { i -> loops.subList(maxOf(0, i - 1), minOf(loops.size, i + 2)).map { it.second }.average() }
        val slow = smooth.indices.firstOrNull { smooth[it] < start * .9 }
        val out = ArrayList<String>()
        if (slow == null) out += "No real slowdown: speed stayed within 10% of the start for the whole run."
        else {
            out += "Kept at least 90% of its starting speed for ${hm(loops[slow].first - t0)}, then dropped below it${at(loops[slow].first)}."
            out += "Over the second half it ran at ${(median(loops.drop(loops.size / 2).map { it.second }) / start * 100).roundToInt()}% of its starting speed."
            val low = loops.minBy { it.second }
            out += "Slowest point: ${(low.second / start * 100).roundToInt()}% after ${hm(low.first - t0)}${at(low.first)}."
            val parts = run.measures.filter { it.loop in full && it.metric.weight > 0 }.groupBy { it.metric.group }.mapValues { (_, ms) ->
                ms.groupBy { it.metric }.map { (m, v) -> val x = v.map { if (m.lowerIsBetter) 1 / it.value else it.value }; median(x.drop(x.size / 2)) / maxOf(x[0], x.getOrElse(1) { x[0] }) }.average()
            }
            val worst = parts.minByOrNull { it.value }
            if (parts.size > 1 && worst != null) out += "${worst.key} slowed the most, to ${(worst.value * 100).roundToInt()}%."
        }
        val low = loops.filter { (near(it.first)?.level ?: 100) <= 15 }; val mid = loops.filter { (near(it.first)?.level ?: 0) in 16..50 }
        if (low.size >= 2 && mid.size >= 2) { val r = low.map { it.second }.average() / mid.map { it.second }.average(); if (r < .93) out += "Below 15% battery it slowed by another ${((1 - r) * 100).roundToInt()}%." }
        val pauses = run.events.count { it.kind == "cooling" }
        if (pauses > 0) out += "The test had to pause $pauses ${if (pauses == 1) "time" else "times"} to let the phone cool."
        return out
    }

    data class Battery(val deliveredMah: Double, val fullMah: Double, val percent: Int?, val fromGauge: Boolean)

    /** Full capacity estimated from the charge delivered during a long discharge. Null when there isn't enough to go on. */
    fun battery(run: RunData, ratedMah: Int? = Devices.find(run.header.optString("model"))?.batteryMah): Battery? {
        if (run.mode != Mode.DRAIN || run.samples.any { it.plugged }) return null
        val a = run.samples.firstOrNull() ?: return null; val b = run.samples.last()
        val drop = a.level - b.level
        if (drop < 50 || run.samples.zipWithNext().any { (x, y) -> y.el - x.el > 10 * 60_000 }) return null
        val gauge = if (a.chargeMah > 0 && b.chargeMah > 0) a.chargeMah - b.chargeMah else 0.0
        val current = run.samples.zipWithNext { x, y -> (x.ma + y.ma) / 2 * (y.el - x.el) / 3.6e6 }.sum()
        val used = if (gauge > 0) gauge else current
        val full = used / drop * 100
        val pct = ratedMah?.let { (full / it * 100).roundToInt() }
        // Outside this range the readings are wrong, not the battery.
        if (full < 500 || (pct != null && pct !in 40..125)) return null
        return Battery(used, full, pct, gauge > 0)
    }

    data class Recharge(val from: Int, val to: Int, val minutesTo: Map<Int, Double>, val peakW: Double, val peakC: Double)
    fun recharge(run: RunData): Recharge? {
        val s = run.samples.dropWhile { !it.plugged }; if (run.mode != Mode.RECHARGE || s.size < 2) return null
        val t0 = s.first().el
        val marks = listOf(20, 50, 80, 90, 100).mapNotNull { m -> if (s.first().level >= m) null else s.firstOrNull { it.level >= m }?.let { m to (it.el - t0) / 60000.0 } }.toMap()
        return Recharge(s.first().level, s.last().level, marks, s.filter { it.plugged }.maxOf { it.mv * it.ma / 1e6 }, s.maxOf { it.batC })
    }
}
