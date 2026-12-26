package app.flatline

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Typeface
import androidx.core.content.FileProvider
import java.io.File
import java.text.DateFormat
import java.util.Date
import kotlin.math.roundToInt

/** A 1080 x 1350 picture of one result, for sharing. */
object ResultCard {
    private const val W = 1080; private const val H = 1350; private const val M = 72f
    private fun paint(size: Float, color: Int, bold: Boolean = false) = Paint(Paint.ANTI_ALIAS_FLAG).apply { textSize = size; this.color = color; typeface = Typeface.create(Typeface.SANS_SERIF, if (bold) Typeface.BOLD else Typeface.NORMAL) }
    private val ink = Color.rgb(244, 243, 239); private val dim = Color.rgb(169, 168, 162); private val amber = Color.rgb(255, 99, 159); private val blue = Color.rgb(88,246,236)
    private fun hm(min: Double) = min.roundToInt().let { if (it >= 60) "${it / 60}h ${"%02d".format(it % 60)}m" else "$it min" }

    fun draw(run: RunData, s: Summary, base: Baseline): Bitmap {
        val bmp = Bitmap.createBitmap(W, H, Bitmap.Config.ARGB_8888); val c = Canvas(bmp); c.drawColor(Color.rgb(9,10,27))
        val glow = Paint().apply { shader = android.graphics.LinearGradient(0f,0f,W.toFloat(),0f,blue,amber,android.graphics.Shader.TileMode.CLAMP) }
        c.drawRect(0f,0f,W.toFloat(),18f,glow)
        for(i in 0..9) c.drawLine(W-300f+i*24,300f,W-370f+i*24,445f,paint(1f, Color.rgb(75,48,109)).apply{strokeWidth=8f})
        c.drawText("FLATLINE", M, 118f, paint(34f, amber, true).apply { letterSpacing = .12f })
        c.drawText(DateFormat.getDateInstance(DateFormat.MEDIUM).format(Date(run.wall)), W - M, 118f, paint(30f, dim).apply { textAlign = Paint.Align.RIGHT })
        val name = paint(56f, ink, true); val device = run.header.optString("device"); while (name.measureText(device) > W - 2 * M) name.textSize -= 2
        c.drawText(device, M, 206f, name)
        c.drawText(run.title + run.header.optInt("storageGb").let { if (it > 0) " · $it GB" else "" }, M, 254f, paint(32f, dim))
        // Everyday profiles lead with the time, which is what people ask about.
        val lead = if (run.mode == Mode.DRAIN && run.profile != Profile.TORTURE) hm(s.runtimeMin) else s.score?.let { "%,d".format(it) } ?: "No score"
        c.drawText(lead, M - 6, 440f, paint(180f, ink, true).apply { while (measureText(lead) > W - 2 * M) textSize -= 4 })
        c.drawText(if (run.mode == Mode.DRAIN && run.profile != Profile.TORTURE) "of ${run.profile.label.lowercase()}" + (s.score?.let { " · score %,d".format(it) } ?: "") else s.outcome.label, M, 494f, paint(34f, dim))
        val facts = listOfNotNull(if (run.mode == Mode.DRAIN) "Lasted" to hm(s.runtimeMin) else null, "Performance" to (s.performance?.let { "%,d".format(it) } ?: "–"),
            "Stability" to (s.stability?.let { "${(it * 100).roundToInt()}%" } ?: "–"), "Hottest battery" to "${s.peakBatC.roundToInt()} °C")
        facts.forEachIndexed { i, (k, v) -> val x = M + i * (W - 2 * M) / facts.size; c.drawText(v, x, 596f, paint(42f, ink, true)); c.drawText(k, x, 636f, paint(26f, dim)) }
        val t0 = run.samples.firstOrNull()?.el ?: 0
        val speed = Scoring.loopIndex(run, base).map { (l, v) -> (run.measures.last { it.loop == l }.el - t0) / 60000f to v.toFloat() }
        // Scaled to the first loops, so the chart reads as "how much speed was left".
        val top = speed.take(2).maxOfOrNull { it.second } ?: 1f
        val end = maxOf(run.samples.lastOrNull()?.let { (it.el - t0) / 60000f } ?: 1f, 1f)
        chart(c, 700f, "Speed, % of start", speed.map { it.first to it.second / top * 100 }, end, amber)
        chart(c, 980f, "Battery, %", run.samples.filterIndexed { i, _ -> i % maxOf(1, run.samples.size / 300) == 0 }.map { (it.el - t0) / 60000f to it.level.toFloat() }, end, blue)
        val foot = if (s.caveats.isEmpty()) if (base.measured) "1,000 = ${base.name}" else "Ranked result · scored against estimated reference values" else "Unranked: ${s.caveats.joinToString(". ")}"
        val fp = paint(25f, if (s.caveats.isEmpty()) dim else amber); c.drawText(foot, 0, fp.breakText(foot, true, W - 2 * M, null), M, 1290f, fp)
        return bmp
    }

    private fun chart(c: Canvas, y: Float, title: String, pts: List<Pair<Float, Float>>, end: Float, color: Int) {
        val h = 170f; val left = M + 70; val w = W - M - left; val hi = maxOf(100f, pts.maxOfOrNull { it.second } ?: 100f)
        c.drawText(title, M, y, paint(28f, ink, true)); val t = y + 26; val grid = Paint().apply { this.color = Color.rgb(56, 56, 56); strokeWidth = 2f }
        for (v in listOf(0, 50, 100)) { val py = t + h * (1 - v / hi); c.drawLine(left, py, left + w, py, grid); c.drawText("$v", left - 14, py + 8, paint(22f, dim).apply { textAlign = Paint.Align.RIGHT }) }
        if (pts.size > 1) {
            val p = Path(); pts.forEachIndexed { i, (x, v) -> val px = left + w * x / end; val py = t + h * (1 - v / hi); if (i == 0) p.moveTo(px, py) else p.lineTo(px, py) }
            c.drawPath(p, Paint(Paint.ANTI_ALIAS_FLAG).apply { this.color = color; style = Paint.Style.STROKE; strokeWidth = 6f; strokeJoin = Paint.Join.ROUND; strokeCap = Paint.Cap.ROUND })
        } else c.drawText("Not enough data", left + 12, t + h / 2, paint(24f, dim))
        c.drawText(hm(end.toDouble()), left + w, t + h + 32, paint(22f, dim).apply { textAlign = Paint.Align.RIGHT })
    }

    fun share(ctx: Context, run: RunData, s: Summary, base: Baseline): Intent {
        val f = File(ctx.cacheDir, "share").apply { mkdirs() }.let { File(it, "flatline-result.png") }
        f.outputStream().use { draw(run, s, base).compress(Bitmap.CompressFormat.PNG, 100, it) }
        val uri = FileProvider.getUriForFile(ctx, "app.flatline.files", f)
        return Intent.createChooser(Intent(Intent.ACTION_SEND).setType("image/png").putExtra(Intent.EXTRA_STREAM, uri).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION).apply { clipData = android.content.ClipData.newRawUri(null, uri) }, null)
    }
}
