package app.flatline

import android.content.*
import android.hardware.*
import android.os.Build
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.unit.dp
import java.io.*
import kotlinx.coroutines.*

private suspend fun verifyBlocks(dir: File, mb: Int, disk: Boolean): String {
    val size = 1024*1024
    val start = System.nanoTime()
    val seed = System.nanoTime()
    val rng = java.util.Random(seed)
    val expected = ByteArray(size)
    val actual = ByteArray(size)
    val memory = ArrayList<ByteArray>()
    if (disk) require(dir.usableSpace > (mb+128L)*size) { "Low storage" }
    else {
        val vm=Runtime.getRuntime()
        require(vm.maxMemory()-vm.totalMemory()+vm.freeMemory() > (mb+32L)*size) { "Low heap headroom" }
    }
    val file = if (disk) File.createTempFile("flatline-", ".tmp", dir) else null
    try {
        val output = file?.let { FileOutputStream(it) }
        output.use {
            repeat(mb) {
                currentCoroutineContext().ensureActive()
                rng.nextBytes(expected)
                if (output != null) output.write(expected) else memory.add(expected.clone())
            }
            output?.fd?.sync()
        }
        val wrote = System.nanoTime()
        rng.setSeed(seed)
        val input = file?.let { DataInputStream(FileInputStream(it)) }
        input.use {
            repeat(mb) { index ->
                currentCoroutineContext().ensureActive()
                rng.nextBytes(expected)
                input?.readFully(actual)
                check(expected.contentEquals(if (input == null) memory[index] else actual)) { "Mismatch in block $index" }
            }
        }
        return "$mb MiB verified  ·  fill %.0f ms  /  check %.0f ms".format((wrote-start)/1e6,(System.nanoTime()-wrote)/1e6)
    } finally { file?.delete() }
}

@Composable internal fun HardwareTools(act: MainActivity, store: Store, history: List<Pair<RunData,Summary>>) {
    var open by remember { mutableStateOf(false) }
    Toggle("Hardware diagnostics",open) { open=it }
    if(!open) return
    val scope=rememberCoroutineScope()
    var job by remember { mutableStateOf<Job?>(null) }
    var mb by remember { mutableIntStateOf(8) }
    var result by remember { mutableStateOf(store.prefs.getString("lastBlock","").orEmpty()) }
    Panel {
        Heading("Block integrity")
        Note("One pass with random data. Timings include generation and cache. Storage uses a private temporary file.")
        Choice("MiB",listOf(1,8,32,64),mb){ mb=it }
        Row(horizontalArrangement=Arrangement.spacedBy(8.dp)) {
            listOf(false,true).forEach { disk ->
                OutlinedButton({
                    val size=mb
                    job=scope.launch {
                        try {
                            result=withContext(Dispatchers.IO){verifyBlocks(act.cacheDir,size,disk)}
                            result=(if(disk) "Storage " else "Heap ")+result
                            store.prefs.edit().putString("lastBlock",result).apply()
                        } catch(e: CancellationException){ throw e }
                        catch(e: Exception){ result=e.message ?: "Unavailable" }
                        catch(e: OutOfMemoryError){ result="Insufficient heap" }
                        finally { job=null }
                    }
                },enabled=job==null){ Text(if(disk) "Storage" else "Memory") }
            }
        }
        if(job!=null) TextButton({ job?.cancel() }) { Text("Cancel") } else Note(result)
    }
    Panel {
        Heading("Panel and motion")
        val display=act.display ?: return@Panel
        Pair2("Active mode","%.1f Hz".format(display.refreshRate))
        Pair2("HDR types",display.hdrCapabilities.supportedHdrTypes.joinToString().ifEmpty { "None" })
        val sensors=remember { act.getSystemService(SensorManager::class.java) }
        val types=listOf(Sensor.TYPE_ACCELEROMETER,Sensor.TYPE_GYROSCOPE,Sensor.TYPE_MAGNETIC_FIELD,
            Sensor.TYPE_PROXIMITY,Sensor.TYPE_LIGHT)
        var selected by remember { mutableIntStateOf(0) }
        Choice("1 Accel / 2 Gyro / 3 Compass / 4 Near / 5 Lux", (1..5).toList(),selected+1){selected=it-1}
        val sensor=remember(selected){sensors.getDefaultSensor(types[selected])}
        var values by remember(selected){ mutableStateOf("Waiting") }
        DisposableEffect(sensor) {
            val listener=object: SensorEventListener {
                override fun onAccuracyChanged(s:Sensor?,accuracy:Int) {}
                override fun onSensorChanged(e:SensorEvent) {
                    values=e.values.take(3).joinToString("   ") { "%.2f".format(it) }
                }
            }
            if(sensor==null || !sensors.registerListener(listener,sensor,SensorManager.SENSOR_DELAY_NORMAL)) values="Unavailable"
            onDispose { sensors.unregisterListener(listener) }
        }
        Note(sensor?.name.orEmpty()+"  "+values)
    }
    Panel {
        Heading("Charge comparisons")
        if(Build.VERSION.SDK_INT>=34){
            val cycles=remember { act.registerReceiver(null,IntentFilter(Intent.ACTION_BATTERY_CHANGED))
                ?.getIntExtra(android.os.BatteryManager.EXTRA_CYCLE_COUNT,-1) ?: -1 }
            if(cycles>=0) Pair2("Reported cycles",cycles.toString())
        }
        val charges=history.filter { it.first.mode==Mode.RECHARGE }.take(5)
        if(charges.isEmpty()) Note("Record a recharge and label the charger here.")
        charges.forEach { (run,_) ->
            val q=Report.recharge(run) ?: return@forEach
            val key="charger/"+run.id
            var label by remember(key){ mutableStateOf(store.prefs.getString(key,"").orEmpty()) }
            OutlinedTextField(label,{ label=it.take(40); store.prefs.edit().putString(key,label).apply() },
                label={Text("Charger · "+run.id.takeLast(6))},singleLine=true)
            Note("${q.from}–${q.to}%  ·  peak %.1f W  /  %.1f °C".format(q.peakW,q.peakC))
            for (from in listOf(20,50,80)) {
                val to=if(from==80) 100 else from+30
                val a=run.samples.firstOrNull { it.level==from }
                val b=run.samples.firstOrNull { it.level==to }
                if(a!=null && b!=null && b.el>a.el) Pair2("$from–$to%", "%.1f min".format((b.el-a.el)/60000.0))
            }
        }
    }
}

@Composable internal fun RunInsights(history:List<Pair<RunData,Summary>>) {
    var expanded by remember { mutableStateOf(false) }
    Toggle("Personal records and energy",expanded) { expanded=it }
    if(!expanded)return
    val rows=remember(history) {
        history.filter { (r,s) -> !r.header.optBoolean("restored") && r.mode!=Mode.RECHARGE &&
            r.header.optString("model")==Build.MODEL && r.header.optInt("scoreVersion")==SCORE_VERSION &&
            !r.config.sweep && s.errors==0L && r.samples.none { it.plugged } }
    }
    Panel {
        Heading("Personal bests")
        val ranked=rows.filter { (run,s) -> run.mode==Mode.DRAIN && s.caveats.isEmpty() && s.score!=null }
        if(ranked.isEmpty()) Note("Complete a ranked drain to set a record.")
        ranked.groupBy { it.first.profile }.forEach { (p,items) ->
            Pair2(p.label,items.maxOf { it.second.score ?: 0 }.toString())
        }
        if (ranked.isNotEmpty()) Note("★ First full drain")
        if (ranked.any { (it.second.stability ?: 0.0)>=.95 }) Note("★ 95% stability")
        if (ranked.map { it.first.profile }.distinct().size>=3) Note("★ Three profiles")
    }
    Panel {
        Heading("Power by brightness")
        var tariff by remember { mutableStateOf("") }
        OutlinedTextField(tariff,{tariff=it.take(10)},label={Text("Local price per kWh")},singleLine=true)
        Note("Latest eligible workload, grouped by requested brightness. Whole-device energy estimate excludes charger losses. Compare similar starting conditions.")
        val eligible=rows.filter { (r,s) -> s.runtimeMin>=1 && s.energyWh>0 && s.performance!=null &&
            s.coolingMin==0.0 && r.config.startC==0 && r.samples.drop(1).all { it.visible } }
        val ref=eligible.firstOrNull()?.first
        if(ref==null) Note("Need visible, unplugged runs of at least one minute with power readings.")
        else {
            Note(ref.title)
            val matches=eligible.filter { (r,_) -> r.mode==ref.mode && r.config.copy(brightnessPct=1)==ref.config.copy(brightnessPct=1) }
            matches.groupBy {it.first.config.brightnessPct}.toSortedMap().forEach { (pct,runs) ->
                val watts=Diagnostics.median(runs.map { it.second.energyWh*60/it.second.runtimeMin })
                val efficiency=Diagnostics.median(runs.map { (_,s) -> s.performance!!*s.runtimeMin/(60*s.energyWh) })
                Pair2("$pct%  /  n=${runs.size}", "%.2f W  /  %.1f pts/W".format(watts,efficiency))
                tariff.toDoubleOrNull()?.takeIf {it.isFinite() && it>0}?.let {
                    Pair2("Cost per 100 hours","%.3f".format(it*watts/10))
                }
            }
        }
    }
}
