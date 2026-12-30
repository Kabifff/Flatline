package app.flatline

import androidx.compose.runtime.*
import androidx.compose.material3.*
import kotlin.math.*

internal data class PrecisionStats(val mean: Double, val radius: Double, val cv: Double, val unusual: Set<Int>)

internal fun trialStats(scores: List<Double>): PrecisionStats? {
    val n = scores.size
    if (n !in 3..10 || scores.any { !it.isFinite() || it <= 0 }) return null
    fun middle(v: List<Double>) = v.sorted().let { (it[n/2]+it[(n-1)/2])/2 }
    val mean = scores.average()
    val sd = sqrt(scores.sumOf { (it-mean).pow(2) }/(n-1))
    val med = middle(scores)
    val dev = scores.map { abs(it-med) }
    val threshold = 3.5 * 1.4826 * middle(dev)
    val t = listOf(4.303,3.182,2.776,2.571,2.447,2.365,2.306,2.262)[n-3]
    return PrecisionStats(mean, t * sd / sqrt(n.toDouble()), 100*sd/mean,
        dev.indices.filter { dev[it] > threshold }.toSet())
}

internal fun matchedTrials(r: RunData, base: Baseline): List<Pair<Int,Double>> {
    val cfg = r.config
    return Scoring.loopIndex(r,base).filter { (loop,_) ->
        val metrics = r.measures.filter { it.loop == loop && it.metric.weight > 0 }
        metrics.size == cfg.expected.size && metrics.map { it.metric }.toSet() == cfg.expected &&
            r.events.any { it.kind == "trial_complete" && it.detail == loop.toString() } &&
            r.events.any { it.kind == "trial" && it.detail.substringBefore("|") == loop.toString() }
    }
}

@Composable internal fun PrecisionReport(r: RunData, base: Baseline, store: Store) {
    val cfg = r.config
    val scores = remember(r,base) { matchedTrials(r,base) }
    val disturbed = r.samples.drop(1).any { !it.visible || it.saver || it.plugged || it.cooling } ||
        r.events.any { it.kind in setOf("cooling","phase_failed","precision_abort","skipped","resumed") }
    Panel {
        Heading("Precision  /  ${scores.size} of ${cfg.repeats} matched")
        Note("Only loops with every scored metric count. Outliers stay in the mean.")
        r.events.lastOrNull { it.kind == "precision_abort" }?.let { Note(it.detail) }
        if (disturbed) Note("Check run conditions. Visibility, power, cooling or workload interruptions detected.")
        val stats = trialStats(scores.map { it.second })
        scores.forEachIndexed { i, (loop, score) ->
            Pair2("Loop $loop", "%.1f".format(score) + if (stats?.unusual?.contains(i)==true) "  * outlier" else "")
        }
        val waits = r.events.filter { it.kind == "trial" }.map { it.detail.split("|") }
        val elapsed = waits.sumOf { it.getOrNull(3)?.toLongOrNull() ?: 0L }
        val cpu = waits.sumOf { it.getOrNull(2)?.toLongOrNull() ?: 0L }
        if (elapsed > 0) Note("Rest overhead  ·  $cpu ms process CPU in $elapsed ms")
        if (stats == null) Note("At least three matched loops needed.")
        else {
            Pair2("Mean index", "%.1f".format(stats.mean))
            Pair2("Approx. 95% interval", "%.1f to %.1f".format(stats.mean-stats.radius, stats.mean+stats.radius))
            Note("Student t assumes independent trials. Heat drift can narrow the interval artificially.")
            val reliable = r.checks.all { it.errors==0L && it.gpuErrors==0L } && !r.header.optBoolean("restored") && !disturbed && scores.size == cfg.repeats && stats.unusual.isEmpty()
            val grade = when { !reliable -> "Review"; stats.cv <= 2 -> "High"; stats.cv <= 5 -> "Moderate"; else -> "Low" }
            Pair2("Repeatability", "$grade  /  %.2f%% CV".format(stats.cv))
            val key = "ref/" + SCORE_VERSION + "/" + r.header.optString("model") + "/" + cfg.toJson().toString() + "/" + Metric.entries.joinToString { base.values[it].toString() }
            var ref by remember(key) { mutableStateOf(store.prefs.getFloat(key,0f)) }
            if (ref > 0) Pair2("vs local reference", "%+.2f%%".format(100*(stats.mean/ref-1)))
            if (reliable && stats.cv <= 5) {
                Note("Save as A, change one condition and repeat these settings for B. Ranking is unaffected.")
                OutlinedButton({ ref = stats.mean.toFloat(); store.prefs.edit().putFloat(key,ref).apply() }) {
                    Text(if (ref > 0) "Replace reference" else "Set local reference")
                }
            }
        }
    }
}
