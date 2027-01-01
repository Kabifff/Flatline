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
import kotlinx.coroutines.flow.update
import org.json.JSONObject
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.exp
import kotlin.math.ln

data class Live(val id: String, val mode: Mode, val config: Config, val sample: Sample, val phase: Phase?, val loop: Int, val startedEl: Long, val loopScores: List<Double>, val scienceUnits: Long = 0)

/** Runs the test loop. The journal on disk is the only state that has to survive the battery dying. */
class RunService : Service() {
    companion object {
        val live = MutableStateFlow<Live?>(null)
        /** Id of the last run that ended while the app was alive, so the UI can open it. */
        val finished = MutableStateFlow<String?>(null)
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

    @Volatile private var targetReached = false
    private lateinit var journal: Journal
    private lateinit var store: Store
    private lateinit var probe: Probe
    @Volatile private var cooling = false
    @Volatile private var sampling = true
    private var gpuLogged = false

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        channel(this, "run", "Test in progress", NotificationManager.IMPORTANCE_LOW)
        val charging = intent?.getStringExtra("mode") == Mode.RECHARGE.name
        val note = Notification.Builder(this, "run").setOnlyAlertOnce(true).setSmallIcon(R.drawable.ic_stat).setContentTitle(if (charging) "Recording the recharge" else "Stress test running").setContentText(if (charging) "Keep the charger connected. You can use the phone" else "Keep the app open and unplugged")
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
            targetReached = false
            logged.clear(); gpuLogged = false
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
            runCatching { PulseWidget.refresh(this,live.value) }
            sampler = Thread({ sampleLoop() }, "sampler").apply { start() }
            if (cfg.science && !scienceAllowed(cfg,live.value!!.sample)) {
                event("science_stop","Check external power, battery reserve and temperature")
                stop()
            }
            if (mode == Mode.DRAIN && cfg.stopAt > 0 && live.value!!.sample.level <= cfg.stopAt) {
                targetReached = true
                stop()
            }
            if (mode == Mode.RECHARGE) recharge()
            else if (!stopping && Phase.VERIFY in cfg.phases) Native.learn()
            val loops = when (mode) { Mode.DRAIN -> Int.MAX_VALUE; Mode.STRESS -> cfg.repeats; Mode.QUICK -> 1; Mode.RECHARGE -> 0 }
            var loop = firstLoop
            while (loop <= loops && !stopping) {
                if (cfg.startC > 0 && mode == Mode.STRESS && !prepareTrial(loop, cfg)) break
                val workload = if (cfg.sweep && mode == Mode.STRESS && cfg.startC == 0)
                    cfg.copy(renderHeight=sweepHeight(loop),width=0) else cfg
                runLoop(loop, workload)
                loop++
            }
            event("end", if (stopping && !targetReached) "stopped" else "finished")
        } catch (t: Throwable) {
            Log.e("Flatline", "Run failed", t)
            runCatching { event("error", t.toString()); event("end", "stopped") }
        } finally {
            sampling = false; sampler?.interrupt(); sampler?.join(6000); Gpu.stop(); Native.vkClose(); Video.close()
            shutdown?.let { unregisterReceiver(it) }
            runCatching { journal.close() }
            id?.let { i -> store.load(i)?.let { store.writeExport(it, store.summary(it)) }; finished.value = i }
            runCatching { getExternalFilesDir(null)?.resolve("live.json")?.delete() }
            runCatching { PulseWidget.refresh(this,null) }
            live.value = null; if (wake.isHeld) wake.release()
            busy.set(false); stopForeground(STOP_FOREGROUND_REMOVE); stopSelf()
        }
    }

    private fun header(id: String, mode: Mode, cfg: Config): JSONObject {
        val gb = Probe.storageGb(this)
        return JSONObject().put("t", "start").put("id", id).put("mode", mode.name).put("config", cfg.toJson()).put("boot", store.bootCount)
            .put("wall", System.currentTimeMillis()).put("el", now()).put("app", packageManager.getPackageInfo(packageName, 0).versionName)
            .put("scoreVersion", SCORE_VERSION).put("model", Build.MODEL).put("maker",Build.MANUFACTURER).put("device", Devices.find(Build.MODEL)?.name ?: "${Build.MANUFACTURER} ${Build.MODEL}").put("storageGb", gb)
            .put("target", Devices.isTarget(Build.MODEL, gb)).put("android", Build.VERSION.RELEASE).put("build", Build.DISPLAY)
            .put("ramMb", android.app.ActivityManager.MemoryInfo().also { getSystemService(android.app.ActivityManager::class.java).getMemoryInfo(it) }.totalMem / 1048576)
            .put("soc", if (Build.VERSION.SDK_INT >= 31) Build.SOC_MODEL else Build.HARDWARE).put("emulator", Store.isEmulator)
    }

    private fun now() = SystemClock.elapsedRealtime()
    private fun event(kind: String, detail: String) = journal.write(JSONObject().put("t", "e").put("el", now()).put("k", kind).put("d", detail))

    private fun takeSample(): Sample {
        val s = probe.sample(now(), Gpu.view != null, cooling)
        journal.write(JSONObject().put("t", "s").put("el", s.el).put("lvl", s.level).put("mv", s.mv).put("ma", s.ma).put("tc", s.batC).put("th", s.thermal)
            .put("hr", s.headroom).put("mhz", s.mhz).put("vis", s.visible).put("plug", s.plugged).put("ps", s.saver).put("cool", s.cooling).put("cc", s.chargeMah))
        return s
    }

    private fun sampleLoop() {
        while (sampling) {
            try {
                val level = live.value?.sample?.level ?: 100
                val charging = live.value?.mode == Mode.RECHARGE
                Thread.sleep(if (charging) 10_000 else if (live.value?.config?.science == true) 1000 else if (level <= 3) 2000 else 5000)
                val s = takeSample()
                live.update { it?.copy(sample = s) }
                if (live.value?.config?.startC == 0) runCatching {
                    val l=live.value ?: return@runCatching
                    PulseWidget.refresh(this,l)
                    if(store.prefs.getBoolean("mirror",false) && l.mode!=Mode.RECHARGE) {
                        val note=Notification.Builder(this,"run").setSmallIcon(R.drawable.ic_stat)
                            .setContentTitle("Flatline / Loop ${l.loop}").setOnlyAlertOnce(true)
                            .setContentText("${l.phase?.label ?: l.mode.label}  ${s.level}%  ${s.batC} C")
                            .setContentIntent(openApp(this)).setOngoing(true).build()
                        getSystemService(NotificationManager::class.java).notify(NOTE_ID,note)
                    }
                }
                if (store.prefs.getBoolean("automation",false)) runCatching {
                    val dir = getExternalFilesDir(null) ?: return@runCatching
                    val l = live.value ?: return@runCatching
                    val tmp = dir.resolve("live.tmp")
                    tmp.writeText(JSONObject().put("id",l.id).put("phase",l.phase?.name ?: "Rest")
                        .put("level",s.level).put("temp",s.batC).put("loop",l.loop)
                        .put("index",l.loopScores.lastOrNull()).put("wall",System.currentTimeMillis()).toString())
                    tmp.renameTo(dir.resolve("live.json"))
                }
                if (charging) continue
                val run = live.value ?: continue
                if (run.config.science && !scienceAllowed(run.config,s)) {
                    event("science_stop","Power requirement, reserve or thermal limit reached")
                    stop()
                    return
                }
                if (run.config.startC > 0 && (s.level <= 15 || s.plugged)) {
                    event("precision_abort", "Battery reserve or connected charger")
                    stop()
                    return
                }
                if (run.mode == Mode.DRAIN && run.config.stopAt > 0 && s.level <= run.config.stopAt) {
                    targetReached = true
                    event("target", s.level.toString())
                    stop()
                    return
                }
                val hot = s.batC >= run.config.pauseAt || s.thermal >= PowerManager.THERMAL_STATUS_CRITICAL
                if (!cooling && hot) { cooling = true; Native.cancel(true); event("cooling", "${s.batC} C, thermal status ${s.thermal}") }
                else if (cooling && s.batC < minOf(RESUME_C, run.config.pauseAt - 4.0) && s.thermal < PowerManager.THERMAL_STATUS_CRITICAL) { event("cooled", "${s.batC} C"); cooling = false }
            } catch (_: InterruptedException) { return } catch (t: Exception) { Log.e("Flatline", "Sample failed", t) }
        }
    }

    /** Records until the battery is full. Ends early if the charger stays away. */
    private fun recharge() {
        val start = now(); var plugged = 0L; var at100 = 0L
        while (!stopping) {
            Thread.sleep(1000); val s = live.value?.sample ?: continue
            if (s.plugged) plugged = now()
            if (s.level >= 100 && at100 == 0L) at100 = now()
            if (s.level >= 100 && (probe.isFull() || now() - at100 > 15 * 60_000)) return
            if (now() - maxOf(plugged, start) > (if (plugged == 0L) 10 else 3) * 60_000) { event("unplugged", "${s.level}%"); stopping = true }
        }
    }

    private fun halted() = stopping || cooling
    /** Blocks while the phone cools down, then re-arms the native kernels. */
    private fun awaitCool() { while (cooling && !stopping) Thread.sleep(250); if (!stopping) Native.cancel(false); if (stopping) Native.cancel(true) }

    private fun prepareTrial(loop: Int, cfg: Config): Boolean {
        live.value = live.value?.copy(phase = null, loop = loop)
        val ready = now() + if (loop == 1) 0L else cfg.restSec * 1000L
        val cpu = android.os.Process.getElapsedCpuTime()
        val start = now()
        while (!stopping) {
            val s = live.value?.sample ?: return false
            if (s.level <= 15 || s.plugged || now() > ready + 1800000L) {
                event("precision_abort", "Battery reserve, charger or cooling timeout")
                stop()
                return false
            }
            if (now() >= ready && s.el >= ready && !cooling && s.batC > 0 && s.batC <= cfg.startC && s.thermal <= 1 && s.visible) {
                val busyMs = android.os.Process.getElapsedCpuTime() - cpu
                event("trial", "$loop|${s.batC}|$busyMs|${now()-start}")
                return true
            }
            Thread.sleep(500)
        }
        return false
    }

    private fun runLoop(loop: Int, cfg: Config) {
        val got = LinkedHashMap<Metric, Double>()
        val phases = Phase.entries.filter { it in cfg.phases }
        for (phase in if (cfg.shuffle && cfg.startC > 0) phases.shuffled(kotlin.random.Random(loop)) else phases) {
            // A phase cut short by the heat cut-off is thrown away and measured again.
            while (!stopping) {
                awaitCool(); if (stopping) return
                live.value = live.value?.copy(phase = phase, loop = loop, scienceUnits = 0)
                val began = now()
                val r = try { runPhase(phase, cfg) } catch (e: Exception) {
                    Log.e("Flatline", "$phase failed", e)
                    event("phase_failed", "$phase: $e")
                    if (phase in sciencePhases) stop()
                    emptyMap()
                }
                event("phase", "$loop|${phase.name}|${now() - began}|${if (halted()) "interrupted" else "complete"}")
                if (halted()) continue
                if (r.isEmpty() && Metric.entries.any { it.phase == phase }) event("skipped", phase.name)
                for ((m, v) in r) if (v.isFinite() && v > 0) { got[m] = v; journal.write(JSONObject().put("t", "m").put("el", now()).put("loop", loop).put("k", m.key).put("v", v)) }
                break
            }
        }
        if (stopping) return
        if (cfg.startC > 0) event("trial_complete",loop.toString())
        val base = store.baseline(cfg.profile); val w = got.keys.sumOf { it.weight }
        if (w > 0) { val x = 1000 * exp(got.entries.sumOf { (m, v) -> ln(Scoring.ratio(m, v, base.values.getValue(m))) * m.weight } / w); live.value = live.value?.let { it.copy(loopScores = it.loopScores + x) } }
        // With nothing measurable (for example only GPU tests while in the background) don't spin.
        else if (!cfg.scienceOnly) Thread.sleep(1000)
    }

    private fun geo(xs: List<Double>) = if (xs.any { it <= 0 }) -1.0 else exp(xs.sumOf { ln(it) } / xs.size)

    private fun runPhase(p: Phase, cfg: Config): Map<Metric, Double> {
        val ms = cfg.phaseSec * 1000; val th = if (cfg.threads > 0) cfg.threads else Runtime.getRuntime().availableProcessors()
        return when (p) {
            Phase.TOMOGRAPHY, Phase.GRAVITY -> {
                val reading=Science.measure(p,th,ms,::halted) { count ->
                    live.update { it?.copy(scienceUnits=count) }
                }
                if(reading!=null) event("science","${p.name}|${reading.units}|${reading.seconds}|${reading.workers}")
                emptyMap()
            }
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
            Phase.VULKAN -> vulkan(false, cfg.renderWidth, cfg.renderHeight, ms, Metric.VK_SCENE)
            Phase.RAYS -> vulkan(true, cfg.renderWidth * 3 / 4, cfg.renderHeight * 3 / 4, ms, Metric.VK_RAYS)
            Phase.VIDEO -> mapOf(Metric.VIDEO_ENC to Video.encodeRate(ms / 2, ::halted), Metric.VIDEO_DEC to Video.decodeRate(ms / 2, ::halted)).also { once("codec", Video.info) }
            Phase.WEB -> web("bench", ms)?.let { mapOf(Metric.WEB to it) }.orEmpty()
            Phase.BROWSE -> web("browse", ms)?.let { mapOf(Metric.BROWSE to it) }.orEmpty()
            Phase.VERIFY -> { verify(th, ms); emptyMap() }
            Phase.GAME -> {
                val end = now() + ms
                // Three threads busy about 40% of the time, like a game's logic, physics and audio.
                val cpu = List(3) { k -> Thread { var x = 1.0 + k; while (now() < end && !halted()) { val t = System.nanoTime(); while (System.nanoTime() - t < 6_500_000L) repeat(500) { x = x * 1.0000001 + 1e-9 }; Thread.sleep(10) }; if (x == 0.0) Log.v("Flatline", "") }.apply { start() } }
                val f = gpu(Gpu.Job.GAME, ms, cfg)?.let { Gpu.paced(it,cfg.cap) }; cpu.forEach { it.join() }
                if (f == null) emptyMap() else mapOf(Metric.GAME_FPS to f)
            }
            Phase.PLAYBACK -> onVideo { s, stop -> Video.play(s, ms, stop) }?.let { mapOf(Metric.PLAY to it) }.orEmpty()
            Phase.CAMERA -> onVideo { s, stop -> Camera.record(this, s, ms, stop) }?.let { mapOf(Metric.CAMERA to minOf(it, 30.0)) }.orEmpty()
            Phase.LIGHT -> { Stage.await(::halted) { Stage.web }?.still(); val end = now() + ms; while (now() < end && !halted()) { Work.everydayRate(200, ::halted); Thread.sleep(800) }; emptyMap() }
            Phase.IDLE -> { Stage.await(::halted) { Stage.web }?.still(); val end = now() + ms; while (now() < end && !halted()) Thread.sleep(200); emptyMap() }
        }
    }

    private val logged = HashSet<String>()
    private fun once(kind: String, detail: String) { if (detail.isNotEmpty() && logged.add(kind)) event(kind, detail) }

    private fun vulkan(rays: Boolean, width: Int, height: Int, ms: Int, m: Metric): Map<Metric, Double> {
        val info = Native.vkInfo(); once("vulkan", info); if (info.startsWith("!")) return emptyMap()
        val times = Native.vkFrames(rays, width, height, ms).toList()
        if (!halted()) frameReport(m.label, times)
        return Gpu.fps(times)?.let { mapOf(m to it.first) }.orEmpty()
    }
    private fun web(what: String, ms: Int): Double? = Stage.await(::halted) { Stage.web }?.measure(what, ms, ::halted)
    /** Runs a test on the on-screen video surface, and stops it if the surface goes away. */
    private fun onVideo(test: (android.view.Surface, () -> Boolean) -> Double?): Double? {
        val s = Stage.await(::halted) { Stage.video } ?: return null; val stop = { halted() || Stage.video !== s }
        return test(s, stop).takeIf { !stop() }
    }
    private fun verify(threads: Int, ms: Int) {
        val r = Native.verify(threads, ms * 3 / 4); var n = 0L; var bad = 0L; var seed = 1; val end = now() + ms / 4
        if (!Native.vkInfo().startsWith("!")) while (now() < end && !halted()) { val g = Native.vkCheck(seed++) ?: break; n += g[0]; bad += g[1] }
        if (!halted()) journal.write(JSONObject().put("t", "c").put("el", now()).put("loop", live.value?.loop ?: 0).put("n", r[0]).put("bad", r[1]).put("core", r[2]).put("gn", n).put("gbad", bad))
    }

    private fun frameReport(name: String, times: List<Double>) {
        Diagnostics.frames(times)?.let { event("frames", it.encode(name)) }
    }

    private fun gpu(job: Gpu.Job, ms: Int, cfg: Config): List<Double>? {
        Gpu.renderHeight = cfg.renderHeight
        val giveUp = now() + maxOf(2000, ms / 4); while (Gpu.view == null && now() < giveUp && !halted()) Thread.sleep(50)
        val v = Gpu.view ?: return null
        if (!Gpu.start(job, cfg.renderWidth, cfg.neon, cfg.scene, cfg.cap)) return null
        val end = now() + ms; while (now() < end && !halted() && Gpu.view === v) Thread.sleep(50)
        val phase = Gpu.active
        val f = Gpu.stop()
        (phase?.failure ?: if (job == Gpu.Job.COMPUTE) Gpu.computeError else Gpu.error)?.let { event("gpu_error", it); return null }
        // The GPU's name is only known once drawing has started, which is after the log header is written.
        if (!gpuLogged && Gpu.info.isNotEmpty()) { gpuLogged = true; event("gpu", Gpu.info) }
        if (halted() || Gpu.view !== v) return null
        if (job != Gpu.Job.COMPUTE) {
            once("shader_ms", Gpu.compileMs.toString())
            frameReport(live.value?.phase?.label ?: job.name, f)
        }
        return f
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
                Reminders.schedule(ctx)
                for ((run, s) in done.filter { it.first.mode != Mode.RECHARGE }) {
                    val title = s.score?.let { "Score: $it" } ?: s.outcome.label
                    val text = "%s · %d:%02d of load · %d loops".format(s.outcome.label, s.runtimeMin.toInt() / 60, s.runtimeMin.toInt() % 60, s.loops)
                    ctx.getSystemService(NotificationManager::class.java).notify(run.id.hashCode(), Notification.Builder(ctx, "result").setSmallIcon(R.drawable.ic_stat)
                        .setContentTitle(title).setContentText(text).setAutoCancel(true).setContentIntent(RunService.openApp(ctx, run.id)).build())
                }
                if (Store(ctx).prefs.getBoolean("autoRecharge", true) && done.any { (r, s) -> r.mode == Mode.DRAIN && s.outcome == Outcome.DRAINED }) RunService.start(ctx, Mode.RECHARGE, Config())
            } catch (t: Throwable) { Log.e("Flatline", "Scoring after boot failed", t) } finally { pending.finish() }
        }.start()
    }
}
