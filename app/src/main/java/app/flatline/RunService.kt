package app.flatline

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import android.os.SystemClock
import android.util.Log
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import kotlinx.coroutines.flow.MutableStateFlow
import org.json.JSONObject
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.exp
import kotlin.math.ln

data class Live(val id: String, val mode: Mode, val config: Config, val sample: Sample, val phase: Phase?, val loop: Int, val startedEl: Long, val loopScores: List<Double>)

/** Runs the test loop. The journal on disk is the only state that has to survive the battery dying. */
class RunService : Service() {
    companion object {
        val live = MutableStateFlow<Live?>(null)
        /** Id of the last run that ended while the app was alive, so the UI can open it. */
        val finished = MutableStateFlow<String?>(null)
        const val STRESS_LOOPS = 20
        const val PAUSE_C = 50.0
        const val RESUME_C = 46.0
        private const val NOTE_ID = 1
        private val busy = AtomicBoolean(false)
        @Volatile private var stopping = false

        fun start(ctx: Context, mode: Mode, config: Config) = launch(ctx, Intent(ctx, RunService::class.java).putExtra("mode", mode.name).putExtra("config", config.toJson().toString()))
        fun resume(ctx: Context, id: String) = launch(ctx, Intent(ctx, RunService::class.java).putExtra("resume", id))
        private fun launch(ctx: Context, i: Intent) { ContextCompat.startForegroundService(ctx, i) }
        fun stop() { stopping = true; Native.cancel(true) }

        fun channel(ctx: Context, id: String, name: String, importance: Int) {
            ctx.getSystemService(NotificationManager::class.java).createNotificationChannel(NotificationChannel(id, name, importance))
        }
        fun openApp(ctx: Context, runId: String? = null): PendingIntent = PendingIntent.getActivity(ctx, runId.hashCode(),
            Intent(ctx, MainActivity::class.java).putExtra("open", runId), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
    }

    private lateinit var journal: Journal
    private lateinit var store: Store
    private lateinit var probe: Probe
    @Volatile private var cooling = false
    @Volatile private var sampling = true
    private var gpuLogged = false

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        channel(this, "run", "Test in progress", NotificationManager.IMPORTANCE_LOW)
        val note = Notification.Builder(this, "run").setSmallIcon(R.drawable.ic_stat).setContentTitle("Stress test running").setContentText("Keep the app open and unplugged")
            .setOngoing(true).setContentIntent(openApp(this)).build()
        ServiceCompat.startForeground(this, NOTE_ID, note, if (Build.VERSION.SDK_INT >= 34) ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE else 0)
        if (intent == null) { stopSelf(); return START_NOT_STICKY }
        if (busy.compareAndSet(false, true)) Thread({ execute(intent) }, "engine").start()
        return START_NOT_STICKY
    }

    private fun execute(intent: Intent) {
        val wake = getSystemService(PowerManager::class.java).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "flatline:run")
        var shutdown: BroadcastReceiver? = null; var sampler: Thread? = null; var id: String? = null
        try {
            wake.acquire(24 * 3600_000L)
            stopping = false; cooling = false; sampling = true; Native.cancel(false)
            store = Store(this); probe = Probe(this)
            val old = intent.getStringExtra("resume")?.let { store.load(it) }
            val mode = old?.mode ?: Mode.valueOf(intent.getStringExtra("mode")!!)
            val cfg = old?.config ?: Config.fromJson(JSONObject(intent.getStringExtra("config")!!))
            id = old?.id ?: "run-${System.currentTimeMillis()}"
            journal = Journal(store.file(id))
            if (old == null) journal.write(header(id, mode, cfg)) else event("resumed", "")
            shutdown = object : BroadcastReceiver() { override fun onReceive(c: Context?, i: Intent?) { runCatching { event("shutdown", "") } } }
            ContextCompat.registerReceiver(this, shutdown, IntentFilter(Intent.ACTION_SHUTDOWN), ContextCompat.RECEIVER_NOT_EXPORTED)

            val firstLoop = (old?.measures?.maxOfOrNull { it.loop } ?: 0) + 1
            live.value = Live(id, mode, cfg, takeSample(), null, firstLoop, old?.samples?.firstOrNull()?.el ?: now(), emptyList())
            sampler = Thread({ sampleLoop() }, "sampler").apply { start() }
            val loops = when (mode) { Mode.DRAIN -> Int.MAX_VALUE; Mode.STRESS -> STRESS_LOOPS; Mode.QUICK -> 1 }
            var loop = firstLoop
            while (loop <= loops && !stopping) { runLoop(loop, cfg); loop++ }
            event("end", if (stopping) "stopped" else "finished")
        } catch (t: Throwable) {
            Log.e("Flatline", "Run failed", t)
            runCatching { event("error", t.toString()); event("end", "stopped") }
        } finally {
            sampling = false; sampler?.interrupt(); sampler?.join(6000); Gpu.stop()
            shutdown?.let { unregisterReceiver(it) }
            runCatching { journal.close() }
            id?.let { i -> store.load(i)?.let { store.writeExport(it, store.summary(it)) }; finished.value = i }
            live.value = null; if (wake.isHeld) wake.release()
            busy.set(false); stopForeground(STOP_FOREGROUND_REMOVE); stopSelf()
        }
    }

    private fun header(id: String, mode: Mode, cfg: Config): JSONObject {
        val gb = Probe.storageGb(this)
        return JSONObject().put("t", "start").put("id", id).put("mode", mode.name).put("config", cfg.toJson()).put("boot", store.bootCount)
            .put("wall", System.currentTimeMillis()).put("el", now()).put("app", packageManager.getPackageInfo(packageName, 0).versionName)
            .put("model", Build.MODEL).put("device", Devices.find(Build.MODEL)?.name ?: "${Build.MANUFACTURER} ${Build.MODEL}").put("storageGb", gb)
            .put("target", Devices.isTarget(Build.MODEL, gb)).put("android", Build.VERSION.RELEASE).put("build", Build.DISPLAY)
            .put("soc", if (Build.VERSION.SDK_INT >= 31) Build.SOC_MODEL else Build.HARDWARE).put("emulator", Store.isEmulator)
    }

    private fun now() = SystemClock.elapsedRealtime()
    private fun event(kind: String, detail: String) = journal.write(JSONObject().put("t", "e").put("el", now()).put("k", kind).put("d", detail))

    private fun takeSample(): Sample {
        val s = probe.sample(now(), Gpu.view != null, cooling)
        journal.write(JSONObject().put("t", "s").put("el", s.el).put("lvl", s.level).put("mv", s.mv).put("ma", s.ma).put("tc", s.batC).put("th", s.thermal)
            .put("hr", s.headroom).put("mhz", s.mhz).put("vis", s.visible).put("plug", s.plugged).put("ps", s.saver).put("cool", s.cooling))
        return s
    }

    private fun sampleLoop() {
        while (sampling) {
            try {
                val level = live.value?.sample?.level ?: 100
                Thread.sleep(if (level <= 3) 2000 else 5000)
                val s = takeSample()
                live.value = live.value?.copy(sample = s)
                val hot = s.batC >= PAUSE_C || s.thermal >= PowerManager.THERMAL_STATUS_CRITICAL
                if (!cooling && hot) { cooling = true; Native.cancel(true); event("cooling", "${s.batC} C, thermal status ${s.thermal}") }
                else if (cooling && s.batC < RESUME_C && s.thermal < PowerManager.THERMAL_STATUS_CRITICAL) { event("cooled", "${s.batC} C"); cooling = false }
            } catch (_: InterruptedException) { return } catch (t: Exception) { Log.e("Flatline", "Sample failed", t) }
        }
    }

    private fun halted() = stopping || cooling
    /** Blocks while the phone cools down, then re-arms the native kernels. */
    private fun awaitCool() { while (cooling && !stopping) Thread.sleep(250); if (!stopping) Native.cancel(false); if (stopping) Native.cancel(true) }

    private fun runLoop(loop: Int, cfg: Config) {
        val got = LinkedHashMap<Metric, Double>()
        for (phase in Phase.entries.filter { it in cfg.phases }) {
            // A phase cut short by the heat cut-off is thrown away and measured again.
            while (!stopping) {
                awaitCool(); if (stopping) return
                live.value = live.value?.copy(phase = phase, loop = loop)
                val r = try { runPhase(phase, cfg) } catch (e: Exception) { Log.e("Flatline", "$phase failed", e); event("phase_failed", "$phase: $e"); emptyMap() }
                if (halted()) continue
                if (r.isEmpty()) event("skipped", phase.name)
                for ((m, v) in r) if (v.isFinite() && v > 0) { got[m] = v; journal.write(JSONObject().put("t", "m").put("el", now()).put("loop", loop).put("k", m.key).put("v", v)) }
                break
            }
        }
        if (stopping) return
        val base = store.baseline(); val w = got.keys.sumOf { it.weight }
        if (w > 0) { val x = 1000 * exp(got.entries.sumOf { (m, v) -> ln(Scoring.ratio(m, v, base.values.getValue(m))) * m.weight } / w); live.value = live.value?.let { it.copy(loopScores = it.loopScores + x) } }
        // With nothing measurable (for example only GPU tests while in the background) don't spin.
        else Thread.sleep(1000)
    }

    private fun geo(xs: List<Double>) = if (xs.any { it <= 0 }) -1.0 else exp(xs.sumOf { ln(it) } / xs.size)

    private fun runPhase(p: Phase, cfg: Config): Map<Metric, Double> {
        val ms = cfg.phaseSec * 1000; val th = if (cfg.threads > 0) cfg.threads else Runtime.getRuntime().availableProcessors()
        return when (p) {
            Phase.CPU_SINGLE -> mapOf(Metric.CPU_SINGLE to geo((0..4).map { Native.cpu(it, 1, ms / 5) }))
            Phase.CPU_MULTI -> mapOf(Metric.CPU_MULTI to geo((0..4).map { Native.cpu(it, th, ms / 5) }))
            Phase.GPU_SCENE -> gpu(Gpu.Job.SCENE, ms, cfg)?.let { Gpu.fps(it) }?.let { mapOf(Metric.GPU_SCENE to it.first, Metric.GPU_LOW to it.second) }.orEmpty()
            Phase.GPU_COMPUTE -> gpu(Gpu.Job.COMPUTE, ms, cfg)?.takeIf { it.size >= 3 }?.let { mapOf(Metric.GPU_COMPUTE to it.sorted()[it.size / 2]) }.orEmpty()
            Phase.MEMORY -> mapOf(Metric.MEM_COPY to Native.memCopy(minOf(th, 4), ms / 2), Metric.MEM_LAT to Native.memLatency(ms / 2))
            Phase.STORAGE -> {
                if (filesDir.usableSpace < 1_000_000_000L) return emptyMap()
                val s = Native.storage(File(filesDir, "storage-test.bin").path, 64, ms / 5)
                val db = Work.databaseRate(this, ms / 4, ::halted)
                if (s == null) mapOf(Metric.STO_DB to db)
                else mapOf(Metric.STO_SEQ_W to s[0], Metric.STO_SEQ_R to s[1], Metric.STO_RAND_R to s[2], Metric.STO_RAND_W to s[3], Metric.STO_DB to db)
            }
            Phase.AI -> mapOf(Metric.AI_F32 to Native.aiFloat(th, ms / 2), Metric.AI_I8 to Native.aiInt8(th, ms / 2))
            Phase.WORK -> mapOf(Metric.WORK to Work.everydayRate(ms, ::halted))
            Phase.BURN -> {
                val end = now() + 2 * ms
                val cpu = Thread { var k = 0; while (now() < end && !halted()) { if (k % 2 == 0) Native.cpu(k / 2 % 5, th, 1000) else Native.aiFloat(th, 1000); k++ } }.apply { start() }
                val f = gpu(Gpu.Job.SCENE, 2 * ms, cfg)?.let { Gpu.fps(it) }
                cpu.join(); if (f == null) emptyMap() else mapOf(Metric.BURN_GPU to f.first)
            }
        }
    }

    /** Null when the app is not on screen, since Android only lets a visible app draw. */
    private fun gpu(job: Gpu.Job, ms: Int, cfg: Config): List<Double>? {
        Gpu.renderHeight = cfg.renderHeight
        val giveUp = now() + maxOf(2000, ms / 4); while (Gpu.view == null && now() < giveUp && !halted()) Thread.sleep(50)
        val v = Gpu.view ?: return null
        if (!Gpu.start(job)) return null
        val end = now() + ms; while (now() < end && !halted() && Gpu.view === v) Thread.sleep(50)
        val f = Gpu.stop(); (if (job == Gpu.Job.COMPUTE) Gpu.computeError else Gpu.error)?.let { event("gpu_error", it); return null }
        // The GPU's name is only known once drawing has started, which is after the log header is written.
        if (!gpuLogged && Gpu.info.isNotEmpty()) { gpuLogged = true; event("gpu", Gpu.info) }
        return if (halted() || Gpu.view !== v) null else f
    }
}

/** After the phone is charged and started again, scores the run the battery cut off. */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, intent: Intent) {
        if (intent.action != Intent.ACTION_BOOT_COMPLETED) return
        val pending = goAsync()
        Thread {
            try {
                val done = Store(ctx).finishAfterBoot()
                RunService.channel(ctx, "result", "Test results", NotificationManager.IMPORTANCE_HIGH)
                for ((run, s) in done) {
                    val title = s.score?.let { "Score: $it" } ?: s.outcome.label
                    val text = "%s · %d:%02d of load · %d loops".format(s.outcome.label, s.runtimeMin.toInt() / 60, s.runtimeMin.toInt() % 60, s.loops)
                    ctx.getSystemService(NotificationManager::class.java).notify(run.id.hashCode(), Notification.Builder(ctx, "result").setSmallIcon(R.drawable.ic_stat)
                        .setContentTitle(title).setContentText(text).setAutoCancel(true).setContentIntent(RunService.openApp(ctx, run.id)).build())
                }
            } catch (t: Throwable) { Log.e("Flatline", "Scoring after boot failed", t) } finally { pending.finish() }
        }.start()
    }
}
