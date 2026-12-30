package app.flatline

import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.SystemClock
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.*
import org.json.JSONObject
import java.io.File
import java.text.DateFormat
import java.util.Date
import kotlin.math.roundToInt

@Composable internal fun TestOptions(c: Config, store: Store, set: (Config)->Unit) {
    val ctx = LocalContext.current
    val display = ctx.display.mode
    val width = maxOf(display.physicalWidth,display.physicalHeight)
    val height = minOf(display.physicalWidth,display.physicalHeight)
    if (height in 180..2160 && width in 180..4320) {
        FilterChip(c.width != 0,{ set(c.copy(width=width,renderHeight=height)) },{Text("Native · $width × $height")})
    }
    Choice("Stability loops",listOf(3,5,10,20,50,100),c.repeats) {set(c.copy(repeats=it))}
    Choice("Pause at battery °C",listOf(38,40,42,45,48,50),c.pauseAt) {set(c.copy(pauseAt=it))}
    Heading("OpenGL studio")
    FlowRow(horizontalArrangement=Arrangement.spacedBy(8.dp)) {
        scenes.forEachIndexed { i,name ->
            FilterChip(i==c.scene && !c.neon,{set(c.copy(scene=i,neon=false))},{Text(name)})
        }
    }
    Choice("Game target fps (0 = display paced)",listOf(0,30,60,90,120),c.cap) { set(c.copy(cap=it)) }
    Toggle("Night Drive · custom OpenGL scene", c.neon) {set(c.copy(neon=it,scene=0))}
    Heading(tr("Presets","Perfiles"))
    var name by remember { mutableStateOf("") }
    var presets by remember { mutableStateOf(store.prefs.all.keys.filter { it.startsWith("preset:") }.sorted()) }
    FlowRow(horizontalArrangement=Arrangement.spacedBy(8.dp)) {
        mapOf("CPU" to setOf(Phase.CPU_SINGLE,Phase.CPU_MULTI), "Vulkan" to setOf(Phase.VULKAN),
            "Ray tracing" to setOf(Phase.RAYS), "Gaming" to setOf(Phase.GAME),
            "Night Drive" to setOf(Phase.GPU_SCENE), "Full suite" to Profile.TORTURE.phases).forEach { (title, tests) ->
            OutlinedButton({ set(c.copy(phases=tests,neon=title=="Night Drive",scene=0)) }) { Text(title) }
        }
    }
    Note("Choose Quick for a single pass or Stability for repeated loops. Custom runs are unranked.")
    OutlinedTextField(name,{name=it.take(32)},label={Text("Preset name")},singleLine=true)
    TextButton({
        val key="preset:"+name.trim()
        store.prefs.edit().putString(key,c.toJson().toString()).apply()
        presets=(presets+key).distinct().sorted()
        name=""
    },enabled=name.isNotBlank()) {Text("Save current settings")}
    PresetExchange(c,set)
    presets.forEach { key ->
        Row {
            TextButton({set(Config.fromJson(JSONObject(store.prefs.getString(key,null)!!)))}) {Text(key.removePrefix("preset:"))}
            TextButton({store.prefs.edit().remove(key).apply(); presets=presets-key}) {Text("Remove")}
        }
    }
}

private fun available(ctx: Context) = android.app.ActivityManager.MemoryInfo().also {
    ctx.getSystemService(android.app.ActivityManager::class.java).getMemoryInfo(it)
}.availMem / 1048576

@Composable internal fun LiveInstruments(l: Live, now: Long) {
    val ctx=LocalContext.current
    val mem=remember(l.sample.el) { available(ctx) }
    Note("CPU ${l.sample.mhz.takeIf { it>0 } ?: "—"} MHz · $mem MB free")
    Gpu.active?.lastFps?.takeIf {it>0}?.let { Note("GPU · %.1f fps".format(it)) }
    val cfg=l.config
    val seconds=(now-l.startedEl)/1000
    val total=when(l.mode) {
        Mode.STRESS -> cfg.repeats*cfg.loopSeconds
        Mode.QUICK -> cfg.loopSeconds
        else -> 0
    }
    if(total>0) {
        val progress by androidx.compose.animation.core.animateFloatAsState(
            targetValue=(seconds.toFloat()/total).coerceIn(0f,1f),
            animationSpec=androidx.compose.animation.core.tween(420), label="Run progress")
        LinearProgressIndicator(progress={ progress },modifier=Modifier.fillMaxWidth())
        Note(if(total>seconds) "About ${(total-seconds+59)/60} min remaining" else "Finishing measured work")
    } else Note("Target · ${cfg.stopAt}%")
}

@Composable internal fun DiagnosticPanel(run:RunData,s:Summary,base:Baseline) {
    Heading(tr("Health report","Diagnóstico"))
    Panel {
        remember(run,base) { Diagnostics.health(run,s,base) }.forEach {Note(it)}
        Note("Firmware · ${run.header.optString("build")}")
        run.events.filter { it.kind in setOf("gpu","vulkan","shader_ms") }.forEach {
            Note(if(it.kind=="shader_ms") "GL shader compile and link · ${it.detail} ms" else it.detail)
        }
        if(Phase.RAYS in run.config.phases && Metric.VK_RAYS !in s.means) Note("Ray tracing unavailable or interrupted.")
    }
    val frames=remember(run) { run.events.filter { it.kind=="frames" }.mapNotNull { runCatching { JSONObject(it.detail) }.getOrNull() } }
    if(frames.isNotEmpty()){
        Heading("Frame pacing")
        var ix by remember(run) { mutableIntStateOf(0) }
        val f=frames[ix]
        if(frames.size>1) {
            Row {TextButton({ix--},enabled=ix>0){Text("Previous")};TextButton({ix++},enabled=ix<frames.lastIndex){Text("Next")}}
        }
        Panel {
            Note("${ix+1} / ${frames.size} · ${f.optString("name")}")
            Pair2("Average","%.1f fps".format(f.optDouble("fps")))
            Pair2("1% low","%.1f fps".format(f.optDouble("low")))
            Pair2("0.1% low",if(f.has("tail")) "%.1f fps".format(f.optDouble("tail")) else "Needs 1,000 frames")
            if (f.optDouble("warmPeak",0.0)>0) Pair2("Warm-up peak","%.1f ms".format(f.getDouble("warmPeak")))
            Pair2("Hitches","${f.optInt("stalls")} of ${f.optInt("count")}")
            Note("Hitches exceed both 50 ms and twice the median frame time. The chart retains the slowest frame per bucket.")
        }
        f.optJSONArray("trace")?.let { a -> if(a.length()>0) Chart("Frame time","ms",List(a.length()){it.toDouble() to a.getDouble(it)},0.0,x={"#${it.toInt()+1}"}) }
    }
    var show by remember {mutableStateOf(false)}
    TextButton({show=!show}) {Text(if(show) "Hide test log" else "Show test log")}
    if(show) Panel { run.events.filter { it.kind!="frames" }.takeLast(100).forEach { Note("${it.kind} · ${it.detail.take(180)}") } }
}

private fun gpuClock(root:Boolean):String {
    val path="/sys/class/kgsl/kgsl-3d0/gpuclk"
    val raw=runCatching {
        if(!root) File(path).readText() else {
            val p=ProcessBuilder("su","-c","cat /sys/class/kgsl/kgsl-3d0/gpuclk").start()
            try { if(p.waitFor(5,java.util.concurrent.TimeUnit.SECONDS)) p.inputStream.bufferedReader().readLine().orEmpty() else "" }
            finally { p.destroy() }
        }
    }.getOrNull()?.trim()?.toLongOrNull()
    return raw?.let { "${it/1000000} MHz" } ?: "Unavailable"
}

@Composable internal fun LabScreen(act:MainActivity,store:Store,back:()->Unit) {
    val probe=remember {Probe(act)}
    var sample by remember {mutableStateOf(probe.sample(0,true,false))}
    var gpu by remember {mutableStateOf("…")}
    var root by remember {mutableStateOf(false)}
    var history by remember { mutableStateOf(emptyList<Pair<RunData,Summary>>()) }
    var revision by remember {mutableIntStateOf(0)}
    LaunchedEffect(revision) {history=withContext(Dispatchers.IO){store.all().map{ it to store.summary(it) }}}
    LaunchedEffect(root) {
        while(isActive) {
            sample=withContext(Dispatchers.IO){probe.sample(SystemClock.elapsedRealtime(),true,false)}
            gpu=withContext(Dispatchers.IO){gpuClock(root)}
            if(root && gpu=="Unavailable") root=false
            delay(if(root)5000 else 1800)
        }
    }
    Page(tr("Performance lab","Laboratorio"),back) {
        Panel {
            Pair2("Fastest core", if(sample.mhz>0) "${sample.mhz} MHz" else "Unavailable")
            Pair2("GPU clock",gpu)
            Pair2("Available memory","${available(act)} MB")
            Pair2("Battery","${sample.level}% · ${sample.batC} °C")
            Pair2("Power magnitude",if(sample.ma>0) "%.2f W".format(sample.mv*sample.ma/1e6) else "Unavailable")
            Note("Optional root reads only the Qualcomm GPU clock while this screen is open. Requires an existing root manager.")
            Toggle("Root clock monitoring",root){ root=it }
        }
        Console(store,sample,gpu)
        if(act.packageManager.hasSystemFeature(android.content.pm.PackageManager.FEATURE_PICTURE_IN_PICTURE)) {
            var blocked by remember {mutableStateOf(false)}
            OutlinedButton({
                blocked= !runCatching { act.enterPictureInPictureMode(android.app.PictureInPictureParams.Builder()
                    .setAspectRatio(android.util.Rational(16,9)).build()) }.getOrDefault(false)
            }) {Text("Float hardware monitor")}
            if(blocked) Note("Picture-in-picture is unavailable. Check the system settings for Flatline.")
        }
        GraphicsLab(act,store)
        InferenceTools(act)
        HardwareTools(act,store,history)
        SignalLab(act)
        RunInsights(history)
        StandbyPanel(store,sample)
        SchedulePanel(act)
        DelayedQuick(act,store)
        MatchedComparisons(history)
        Heading("Battery outlook")
        Panel {
            val estimates=history.filter { !it.first.header.optBoolean("restored") && it.first.header.optString("model")==Build.MODEL }
            val capacity=estimates.mapNotNull { Report.battery(it.first)?.percent }.take(5)
            if(capacity.isEmpty()) Note("Discharge by at least 50 percentage points for capacity estimates.")
            else {
                Pair2("Recent capacity","%.0f%% of rated".format(capacity.average()))
                Note("Newest first · "+capacity.joinToString(" / "){"$it%"})
                if(capacity.size>=3 && capacity.take(3).all {it<80}) Note("Three estimates below 80%. Confirm with service diagnostics before replacing the battery.")
            }
            Profile.entries.forEach { profile ->
                val minutes=estimates.filter { (r,s) -> r.mode==Mode.DRAIN && r.profile==profile && r.samples.none { it.plugged } && r.config.copy(stopAt=0).isStandard }
                    .mapNotNull { Diagnostics.prediction(it.second) }.take(5)
                Pair2(profile.label,if(minutes.isEmpty()) "Need longer run" else "%.1f h".format(Diagnostics.median(minutes)/60))
            }
            Note("Full-charge projection from up to five matching runs with ≥10% discharge and ≥10 minutes under load.")
        }
        Heading("Firmware and driver history")
        history.take(12).forEach { (run,s) -> Panel {
            Note("${run.title} · ${DateFormat.getDateInstance().format(Date(run.wall))}")
            Pair2(run.header.optString("build"),s.performance?.toString() ?: "—")
            run.events.filter { it.kind=="gpu" || it.kind=="vulkan" }.forEach{Note(it.detail)}
        } }
        ArchivePanel(store){revision++}
    }
}

@Composable private fun StandbyPanel(store:Store,s:Sample) {
    val prefs=store.prefs
    var start by remember {mutableLongStateOf(prefs.getLong("standby",0))}
    var last by remember {mutableStateOf(prefs.getString("standbyLast",""))}
    Heading("Standby drain")
    Panel {
        Note("Start unplugged, turn off the screen, then return here after sleep. No wake lock. Charging or using the phone between readings invalidates this estimate.")
        if(!last.isNullOrEmpty()) Note(last!!)
        OutlinedButton({
            val now=SystemClock.elapsedRealtime()
            if(start==0L) {
                start=now
                prefs.edit().putLong("standby",now).putInt("startPct",s.level).putInt("startBoot",store.bootCount).apply()
            } else {
                val hours=(now-start)/3600000.0
                val drop=prefs.getInt("startPct",0)-s.level
                last=if(hours>=.25 && !s.plugged && drop>=0 && prefs.getInt("startBoot",-1)==store.bootCount)
                    "%.2f h · %d percentage points · %.2f points/h".format(hours,drop,drop/hours)
                    else "Invalid interval. Use at least 15 minutes without charging or rebooting."
                start=0L
                prefs.edit().remove("standby").putString("standbyLast",last).apply()
            }
        },enabled=start!=0L || !s.plugged){ Text(if(start==0L)"Start standby test" else "Finish standby test") }
    }
}

@Composable private fun SchedulePanel(ctx:Context) {
    val am=ctx.getSystemService(android.app.AlarmManager::class.java)
    val pi=android.app.PendingIntent.getBroadcast(ctx,42,Intent(ctx,Reminders::class.java).setAction("app.flatline.SCHEDULE"),android.app.PendingIntent.FLAG_IMMUTABLE)
    var message by remember {mutableStateOf("")}
    Heading("Schedule a benchmark")
    Panel {
        Note("Android will remind you to start the test. Keep the phone nearby for heat and battery checks.")
        FlowRow { listOf(1,4,8,24).forEach { hours ->
            TextButton({
                val at=System.currentTimeMillis()+hours*3600000L
                am.set(android.app.AlarmManager.RTC,at,pi)
                message="Reminder around "+DateFormat.getDateTimeInstance().format(Date(at))
            }){Text("+${hours}h")}
        }; TextButton({am.cancel(pi);message="Cancelled"}){Text("Cancel")} }
        if(message.isNotEmpty()) Note(message)
    }
}

@Composable internal fun FloatingPanel(act:MainActivity) {
    val probe=remember {Probe(act)}
    var s by remember {mutableStateOf(probe.sample(0,true,false))}
    LaunchedEffect(Unit) {
        while(isActive) {
            delay(2000)
            s=withContext(Dispatchers.IO){probe.sample(SystemClock.elapsedRealtime(),true,false)}
        }
    }
    Column(Modifier.fillMaxSize().background(Bg).padding(8.dp),verticalArrangement=Arrangement.Center) {
        Text("FL  /  ${s.level}%   ${s.batC} °C",color=if(s.batC>=40) sunset else laser)
        Text(if(s.mhz>0) "${s.mhz} MHz" else "Clock unavailable",color=Ink)
        if(s.ma>0)Text("%.2f W".format(s.mv*s.ma/1e6),color=Dim)
    }
}

@Composable internal fun PresetExchange(c:Config,set:(Config)->Unit) {
    val ctx=LocalContext.current
    var text by remember { mutableStateOf("") }
    var expanded by remember { mutableStateOf(false) }
    TextButton({expanded=!expanded}) { Text("Exchange community presets") }
    if(!expanded)return
    OutlinedButton({
        val intent=Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT,"Flatline/1 "+c.toJson())
        ctx.startActivity(Intent.createChooser(intent,"Share test settings"))
    }){Text("Share settings")}
    OutlinedTextField(text,{text=it.take(2048)},label={Text("Paste Flatline/1 preset")},maxLines=4)
    val parsed=remember(text) {
        if(!text.startsWith("Flatline/1 ")) null else runCatching {
            val json=JSONObject(text.removePrefix("Flatline/1 "))
            val cfg=Config.fromJson(json)
            require(json.getString("phases")==cfg.phases.sorted().joinToString(","){it.name})
            require(cfg.profile==Profile.TORTURE && cfg.startC==0 && !cfg.sweep)
            cfg.copy(stopAt=0,pauseAt=minOf(c.pauseAt,cfg.pauseAt))
        }.getOrNull()
    }
    if(parsed!=null) {
        Note(parsed.phases.joinToString { it.label })
        Note("${parsed.phaseSec} s per phase  /  ${parsed.repeats} loops  /  ${parsed.renderHeight}p  /  brightness ${parsed.brightnessPct}%")
        OutlinedButton({set(parsed); text="";expanded=false}){Text("Apply without starting")}
    } else if(text.isNotBlank()) Note("Invalid or unsupported preset")
}
