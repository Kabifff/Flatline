package app.flatline

import androidx.compose.animation.core.*
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.geometry.*
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import kotlin.math.*

@Composable internal fun ConsoleSettings(store: Store) {
    listOf("mirror" to "Live notification for paired watches","scope" to "Live gauges and scope","heat" to "Heat reactive instruments",
        "boot" to "Startup sequence","click" to "Panel sound","touch" to "Panel haptics").forEach { (key,label) ->
        var enabled by remember { mutableStateOf(store.prefs.getBoolean(key,key=="scope" || key=="heat")) }
        Toggle(label,enabled) { enabled=it; store.prefs.edit().putBoolean(key,it).apply() }
    }
}

@Composable internal fun Console(store: Store, sample: Sample, gpu: String) {
    if (!store.prefs.getBoolean("scope",true)) return
    val view=LocalView.current
    var channel by remember { mutableIntStateOf(0) }
    val value = when(channel) {
        0 -> sample.batC.toFloat()/60
        1 -> sample.mhz/5000f
        else -> sample.level/100f
    }.coerceIn(0f,1f)
    val data = remember(channel) { mutableStateListOf<Float>() }
    LaunchedEffect(sample.el,channel) {
        data.add(value)
        if(data.size>60) data.removeAt(0)
    }
    val beam = if(store.prefs.getBoolean("heat",true) && sample.batC>=40) sunset else laser
    val needle by animateFloatAsState(value,tween(540),label="Instrument")
    Panel {
        Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.SpaceBetween) {
            listOf("THERM","CPU","CELL").forEachIndexed { i,name ->
                FilterChip(channel==i,{
                    channel=i
                    if(store.prefs.getBoolean("touch",false)) view.performHapticFeedback(android.view.HapticFeedbackConstants.CLOCK_TICK)
                    if(store.prefs.getBoolean("click",false)) view.playSoundEffect(android.view.SoundEffectConstants.CLICK)
                },{ Text(name,fontFamily=FontFamily.Monospace) })
            }
        }
        Row(verticalAlignment=Alignment.CenterVertically) {
            Box(contentAlignment=Alignment.Center) {
                Canvas(Modifier.size(108.dp)) {
                    drawArc(Line,140f,260f,false,style=Stroke(6.dp.toPx()))
                    drawArc(beam,140f,260f*needle,false,style=Stroke(6.dp.toPx()))
                    repeat(21) { i ->
                        val a=(140+i*13)*PI/180
                        val d=Offset(cos(a).toFloat(),sin(a).toFloat())*size.width
                        drawLine(Dim,center+d*.40f,center+d*.44f,2f)
                    }
                }
                Text(when(channel){0 -> "${sample.batC}°";1 -> "${sample.mhz}";else -> "${sample.level}%"},color=beam,fontFamily=FontFamily.Monospace)
            }
            Canvas(Modifier.weight(1f).padding(start=20.dp).height(92.dp)) {
                val w=size.width
                val h=size.height
                for(i in 0..8) {
                    drawLine(Line,Offset(i*w/8,0f),Offset(i*w/8,h))
                    drawLine(Line,Offset(0f,i*h/8),Offset(w,i*h/8))
                }
                fun point(i:Int)=Offset(w*(60-data.size+i)/59,h*(1-data[i]))
                for(i in 1 until data.size) drawLine(beam,point(i-1),point(i),2.dp.toPx())
                if(data.isNotEmpty()) drawCircle(beam,3.dp.toPx(),point(data.lastIndex))
            }
        }
        Note(when(channel) {
            0 -> "Battery temperature  /  0–60 °C"
            1 -> "Fastest core  /  0–5000 MHz  ·  GPU $gpu"
            else -> "Battery charge  /  0–100%  ·  ${sample.mv} mV"
        })
    }
}

internal fun sweepHeight(loop: Int) = listOf(540,720,1080,1440,2160)[(loop-1).coerceIn(0,4)]

@Composable internal fun GraphicsLab(act: MainActivity,store: Store) {
    var open by remember { mutableStateOf(false) }
    Toggle("Graphics studio",open) { open=it }
    if(!open) return
    val custom = remember { store.config }
    val gpu = custom.copy(phases=setOf(Phase.GPU_SCENE),startC=0,sweep=false)
    Panel {
        Heading(if(custom.neon) "Night Drive" else scenes[custom.scene])
        Note("Choose a scene and target in Settings. These OpenGL runs are unranked. The display can limit game pacing.")
        OutlinedButton({act.begin(Mode.QUICK,gpu)}) { Text("Preview  /  ${gpu.renderHeight}p") }
        OutlinedButton({act.begin(Mode.QUICK,gpu.copy(profile=Profile.GAMING,phases=setOf(Phase.GAME)))}) {
            Text("Game  /  "+if (gpu.cap==0) "display paced" else "${gpu.cap} fps")
        }
        OutlinedButton({act.begin(Mode.STRESS,gpu.copy(sweep=true,repeats=5,width=0))}) {
            Text("Resolution sweep  /  540p to 2160p")
        }
        OutlinedButton({act.begin(Mode.STRESS,gpu)}) { Text("Endurance  /  ${gpu.repeats} loops") }
    }
}

@Composable internal fun CompletionStrip(id:String) {
    val progress = remember(id) { Animatable(0f) }
    LaunchedEffect(id) { progress.animateTo(1f,tween(780)) }
    Canvas(Modifier.fillMaxWidth().height(7.dp)) {
        repeat(54) { i ->
            val dx = size.width/54
            drawRect(if(i>=progress.value*54) Line else if(i<40) laser else sunset,
                Offset(i*dx,0f),Size(dx*.73f,size.height))
        }
    }
}
