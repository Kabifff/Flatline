package app.flatline

import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Shader
import android.os.SystemClock
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream

/** Workloads that go through the Android framework: photo, document, data and database work. */
object Work {
    /** One task = edit a photo, search and rewrite a document, round-trip JSON, zip and unzip. */
    fun everydayRate(ms: Int, stop: () -> Boolean): Double {
        val src = Bitmap.createBitmap(1600, 1200, Bitmap.Config.ARGB_8888)
        Canvas(src).drawRect(0f, 0f, 1600f, 1200f, Paint().apply { shader = LinearGradient(0f, 0f, 1600f, 1200f, intArrayOf(Color.RED, Color.YELLOW, Color.BLUE), null, Shader.TileMode.MIRROR) })
        val doc = (0 until 4000).joinToString(" ") { "word$it value=${it * 37 % 1000}" }
        val find = Regex("value=(\\d+)")
        val t0 = SystemClock.elapsedRealtimeNanos(); var n = 0; var el: Double
        do {
            photo(src, n)
            var sum = 0L; val text = find.replace(doc) { sum += it.groupValues[1].toLong(); "v:${it.groupValues[1]}" }
            val arr = JSONArray(); for (i in 0 until 400) arr.put(JSONObject().put("id", i).put("name", "row $i").put("score", i * 1.5 + sum))
            val parsed = JSONArray(arr.toString()); check(parsed.length() == 400)
            val zip = ByteArrayOutputStream().also { o -> GZIPOutputStream(o).use { it.write(text.toByteArray()) } }.toByteArray()
            check(GZIPInputStream(zip.inputStream()).readBytes().size == text.length)
            n++; el = (SystemClock.elapsedRealtimeNanos() - t0) / 1e9
        } while (el * 1000 < ms && !stop())
        src.recycle()
        return if (stop()) -1.0 else n / el
    }

    private fun photo(src: Bitmap, seed: Int) {
        val small = Bitmap.createScaledBitmap(src, 800, 600, true)
        val out = Bitmap.createBitmap(800, 600, Bitmap.Config.ARGB_8888)
        Canvas(out).drawBitmap(small, 0f, 0f, Paint().apply { colorFilter = ColorMatrixColorFilter(ColorMatrix().apply { setSaturation(.5f + seed % 10 / 10f) }) })
        val jpg = ByteArrayOutputStream(); out.compress(Bitmap.CompressFormat.JPEG, 85, jpg)
        BitmapFactory.decodeByteArray(jpg.toByteArray(), 0, jpg.size())?.recycle()
        small.recycle(); out.recycle()
    }

    /** Rows inserted, updated, read and deleted per second in SQLite. */
    fun databaseRate(ctx: Context, ms: Int, stop: () -> Boolean): Double {
        val name = "bench.db"; ctx.deleteDatabase(name)
        try {
            ctx.openOrCreateDatabase(name, Context.MODE_PRIVATE, null).use { db ->
                db.execSQL("CREATE TABLE t(id INTEGER PRIMARY KEY, k INTEGER, v TEXT)"); db.execSQL("CREATE INDEX i ON t(k)")
                val t0 = SystemClock.elapsedRealtimeNanos(); var rows = 0L; var el: Double
                do {
                    db.beginTransaction()
                    try { for (i in 0 until 500) db.insert("t", null, ContentValues().apply { put("k", i % 50); put("v", "value number $i") }); db.setTransactionSuccessful() } finally { db.endTransaction() }
                    db.execSQL("UPDATE t SET v = v || '!' WHERE k < 25")
                    db.rawQuery("SELECT k, count(*), max(v) FROM t GROUP BY k", null).use { while (it.moveToNext()) it.getString(2) }
                    db.execSQL("DELETE FROM t"); rows += 500 + 250 + 500 + 500
                    el = (SystemClock.elapsedRealtimeNanos() - t0) / 1e9
                } while (el * 1000 < ms && !stop())
                return if (stop()) -1.0 else rows / el
            }
        } finally { ctx.deleteDatabase(name) }
    }
}
