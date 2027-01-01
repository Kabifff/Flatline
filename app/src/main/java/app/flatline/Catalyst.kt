package app.flatline

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import kotlin.math.*

@Composable internal fun ResearchTrace(stars:Boolean,units:Long) {
    Canvas(Modifier.fillMaxWidth().height(112.dp).background(Bg)) {
        val r=size.height*.43f
        val c=center
        for(i in -6..6) {
            val p=i*r/4
            drawLine(Line.copy(.38f),Offset(0f,c.y+p),Offset(size.width,c.y+p))
            drawLine(Line.copy(.38f),Offset(c.x+p,0f),Offset(c.x+p,size.height))
        }
        if(stars) {
            for(i in 0..511) {
                val angle=i*.097+i%2*PI+units%360*PI/180
                val d=r*sqrt((i+1)/512f)
                drawCircle(if(i%2==0) laser else sunset,1.7f,c+Offset(cos(angle).toFloat(),sin(angle).toFloat())*d)
            }
        } else {
            drawCircle(laser.copy(.28f),r)
            drawCircle(laser,r,style=Stroke(2f))
            for(x in listOf(-.375f,.375f)) drawCircle(Bg,r*.30f,c+Offset(x,-.15f)*r)
            drawCircle(Amber,r*.15f,c+Offset(0f,.5f)*r)
            val a=units%144*PI/144
            val v=Offset(cos(a).toFloat(),sin(a).toFloat())
            for(i in -5..5) {
                val mid=c+Offset(-v.y,v.x)*(r*i/6)
                drawLine(sunset.copy(.65f),mid-v*r,mid+v*r,2f)
            }
        }
    }
}

@Composable internal fun Catalyst(act:MainActivity,store:Store,back:()->Unit) {
    var contribute by remember { mutableStateOf(false) }
    val cores=remember { Runtime.getRuntime().availableProcessors().coerceIn(1,64) }
    var threads by remember { mutableIntStateOf(cores) }
    var seconds by remember { mutableIntStateOf(30) }
    var power by remember { mutableStateOf(false) }
    var limit by remember { mutableIntStateOf(minOf(store.config.pauseAt,42)) }
    var ct by remember { mutableStateOf(true) }
    var gravity by remember { mutableStateOf(true) }
    var message by remember { mutableStateOf("") }
    val selected=sciencePhases.filter { if(it==Phase.TOMOGRAPHY)ct else gravity }.toSet()
    Page("Catalyst",back) {
        Text("F L  /  RESEARCH MODE",color=laser,fontFamily=FontFamily.Monospace)
        Row(horizontalArrangement=Arrangement.spacedBy(10.dp)) {
            FilterChip(!contribute,{contribute=false},{Text("Benchmark")})
            FilterChip(contribute,{contribute=true},{Text("Contribute")})
        }
        if(contribute) {
            Contribute(act,store)
        } else {
            Panel {
                ResearchTrace(!ct,0)
                Heading("Offline science")
                Note("Local synthetic workloads. No patient data, uploads, research credit or leaderboard score.")
                Toggle("CT reconstruction",ct){ct=it}
                if(ct) Note("Rebuild a 96 × 96 slice from 144 simulated X-ray views using filtered backprojection.")
                Toggle("Stellar gravity",gravity){gravity=it}
                if(gravity) Note("Evaluate gravitational forces for 512 bodies and check the net force.")
            }
            Panel {
                Heading("Processor load")
                Choice("CPU workers  /  $cores available",listOf(1,max(1,cores/2),cores).distinct(),threads){threads=it}
                Choice("Seconds per workload",listOf(10,30,60,120),seconds){seconds=it}
                Choice("Stop at battery °C",listOf(38,40,42,45,limit).distinct().sorted(),limit){limit=it}
                Toggle("Require external power",power){power=it}
                Note("Stops on severe thermal pressure, unavailable temperature or 15% battery when unplugged. Sensors are sampled periodically. Pause BOINC before testing.")
                Button({
                    val s=Probe(act).sample(0,true,false)
                    val cfg=Config(phaseSec=seconds,threads=threads,phases=selected,pauseAt=limit,requirePower=power)
                    if(scienceAllowed(cfg,s)) act.begin(Mode.QUICK,cfg)
                    else message="Check the temperature, battery level and power source before starting."
                },Modifier.fillMaxWidth(),enabled=selected.isNotEmpty()){Text("Start  /  ${seconds*selected.size} s")}
                if(message.isNotBlank())Note(message)
            }
        }
    }
}

@Composable private fun Contribute(act:MainActivity,store:Store) {
    var error by remember {mutableStateOf(false)}
    fun launch(intent:Intent) {error=runCatching { act.startActivity(intent) }.isFailure}
    fun web(url:String)=launch(Intent(Intent.ACTION_VIEW,Uri.parse(url)))
    Panel {
        Heading("Volunteer with BOINC")
        Note("1  Review a project and confirm Android work is available. Try Asteroids@home or Einstein@Home in the BOINC directory.")
        OutlinedButton({web("https://boinc.berkeley.edu/projects.php")}){Text("Browse projects")}
        Note("2  Open BOINC, choose a project and review its CPU, charging, network and temperature preferences.")
        Button({
            val intent=act.packageManager.getLaunchIntentForPackage("edu.berkeley.boinc")
            if(intent!=null)launch(intent) else web("https://boinc.berkeley.edu/download_all.php?platform=android")
        },Modifier.fillMaxWidth()){Text("Open or get BOINC")}
        Note("3  BOINC downloads tasks, runs them and submits results. Project software and terms vary. Flatline does not connect to your account or control BOINC.")
        if(error) Note("Could not open the app or browser.")
    }
    Panel {
        Heading("My contribution log")
        Note("Enter cumulative CPU hours from completed BOINC tasks. This local, self-reported total is separate from benchmark time and project credits.")
        var hours by remember { mutableStateOf(store.prefs.getString("boincHours","0") ?: "0") }
        var field by remember {mutableStateOf(hours)}
        OutlinedTextField(field,{field=it.take(12)},label={Text("Total CPU hours")},singleLine=true)
        val value=field.toDoubleOrNull()
        OutlinedButton({hours=field;store.prefs.edit().putString("boincHours",hours).apply()},
            enabled=value!=null && value.isFinite() && value>=0 && field!=hours){Text("Save total")}
        Pair2("Logged locally","$hours h")
        val total=hours.toDoubleOrNull() ?: 0.0
        for(m in listOf(1,24,100,1000)) if(total>=m) Text("★  $m CPU hours",color=Amber)
    }
}

@Composable internal fun ScienceResult(r:RunData,s:Summary,back:()->Unit,save:()->Unit,delete:()->Unit) {
    var confirm by remember {mutableStateOf(false)}
    Page("Catalyst",back) {
        Heading("Offline benchmark")
        Note("Synthetic data  /  ${r.config.phaseSec} s per test  /  unranked")
        r.events.filter { it.kind in setOf("science_stop","phase_failed","error") }.forEach { Note(it.detail) }
        if(r.ended!="finished") Note("Interrupted. Only completed measurements are shown.")
        val readings=r.events.filter { it.kind=="science" }
        if(readings.isEmpty())Note("No completed workloads.")
        for(e in readings) {
            val parts=e.detail.split('|')
            if(parts.size!=4)continue
            val count=parts[1].toLongOrNull() ?: continue
            val seconds=parts[2].toDoubleOrNull() ?: continue
            if(seconds<=0 || !seconds.isFinite())continue
            val stars=parts[0]==Phase.GRAVITY.name
            Panel {
                ResearchTrace(stars,count)
                Heading(if(stars)"Stellar gravity" else "CT reconstruction")
                Pair2(if(stars)"Fields / s" else "Slices / s","%.2f".format(count/seconds))
                Pair2("Verified units",count.toString())
                Pair2("Workers",parts[3])
                if(stars)Pair2("Million pairs / s","%.2f".format(count*512.0*511/seconds/1e6))
            }
        }
        Panel {
            Pair2("Peak battery","%.1f °C".format(s.peakBatC))
            if(s.energyWh>0 && r.samples.none { it.plugged } && s.runtimeMin>0) {
                Pair2("Estimated energy","%.4f Wh".format(s.energyWh))
                Pair2("Mean device power","%.2f W".format(s.energyWh*60/s.runtimeMin))
                Note("Whole session estimate from battery samples. Short runs may have few samples.")
            }
            Button(save){Text("Export JSON")}
            TextButton({confirm=true}) { Text("Delete result") }
        }
    }
    if(confirm)AlertDialog(onDismissRequest={confirm=false},title={Text("Delete this result?")},
        confirmButton={TextButton(delete){Text("Delete")}},dismissButton={TextButton({confirm=false}){Text("Cancel")}})
}
