package app.flatline

import android.app.usage.StorageStatsManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import android.os.Build
import android.os.PowerManager
import android.os.storage.StorageManager
import java.io.File
import kotlin.math.abs

/** Reads battery, heat and clock state. */
class Probe(private val ctx: Context) {
    private val bm = ctx.getSystemService(BatteryManager::class.java)
    private val pm = ctx.getSystemService(PowerManager::class.java)
    private val freqFiles = (0 until Runtime.getRuntime().availableProcessors()).map { File("/sys/devices/system/cpu/cpu$it/cpufreq/scaling_cur_freq") }

    fun sample(el: Long, visible: Boolean, cooling: Boolean): Sample {
        val i = ctx.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED)) ?: Intent()
        val head = pm.getThermalHeadroom(0).toDouble()
        return Sample(el, i.getIntExtra(BatteryManager.EXTRA_LEVEL, 0) * 100 / i.getIntExtra(BatteryManager.EXTRA_SCALE, 100).coerceAtLeast(1),
            i.getIntExtra(BatteryManager.EXTRA_VOLTAGE, 0), milliamps(bm.getLongProperty(BatteryManager.BATTERY_PROPERTY_CURRENT_NOW)),
            i.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, 0) / 10.0, pm.currentThermalStatus, if (head.isFinite()) head else 0.0,
            freqFiles.maxOf { f -> runCatching { f.readText().trim().toInt() / 1000 }.getOrDefault(0) }, visible,
            i.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) != 0, pm.isPowerSaveMode, cooling, chargeMah(bm.getIntProperty(BatteryManager.BATTERY_PROPERTY_CHARGE_COUNTER)))
    }

    fun isFull() = ctx.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))?.getIntExtra(BatteryManager.EXTRA_STATUS, 0) == BatteryManager.BATTERY_STATUS_FULL

    companion object {
        /** Android specifies microamps, but many Samsung phones report milliamps. No phone draws 30 A, or runs this test on 30 mA. */
        fun milliamps(raw: Long): Double = if (raw == Long.MIN_VALUE) 0.0 else abs(raw).let { if (it > 30_000) it / 1000.0 else it.toDouble() }

        /** Microamp-hours, as specified. Anything that isn't a plausible phone battery counts as not reported. */
        fun chargeMah(raw: Int): Double = (raw / 1000.0).let { if (it in 1.0..20_000.0) it else 0.0 }

        /** Marketed storage size, e.g. 512. */
        fun storageGb(ctx: Context): Int = runCatching {
            (ctx.getSystemService(StorageStatsManager::class.java).getTotalBytes(StorageManager.UUID_DEFAULT) / 1_000_000_000).toInt()
        }.getOrDefault(0)
    }
}
