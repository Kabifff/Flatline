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

@Composable internal fun DelayedQuick(act:MainActivity,store:Store) {
    var at by remember {mutableLongStateOf(0L)}
    var message by remember {mutableStateOf("")}
    val owner = act.lifecycle
    DisposableEffect(at) {
        val observer = androidx.lifecycle.LifecycleEventObserver { _,event ->
            if(event == androidx.lifecycle.Lifecycle.Event.ON_PAUSE && at!=0L){
                at=0L
                message="Countdown cancelled because the app lost focus."
            }
        }
        owner.addObserver(observer)
        onDispose { owner.removeObserver(observer) }
    }
    LaunchedEffect(at) {
        val deadline=at
        if(deadline>0L) {
            while(SystemClock.elapsedRealtime()<deadline) {
                message="Quick starts in ${(deadline-SystemClock.elapsedRealtime()+999)/1000}s. Stay on this screen."
                delay(1000)
            }
            val s=Probe(act).sample(0,true,false)
            if(act.hasWindowFocus() && at==deadline && s.batC in 1.0..35.0 && s.level>=20 && !s.plugged && RunService.live.value==null) {
                act.begin(Mode.QUICK,store.config)
                message=""
            } else message="Cancelled. The phone must be cool, unplugged, in focus and at least 20% charged."
            at=0L
        }
    }
    Panel {
        Note("Delayed Quick · starts automatically while this page stays open. Locking or leaving the app cancels the timer.")
        if(at==0L) {
            FlowRow {listOf(15,60,180).forEach {delaySec->
                TextButton({at=SystemClock.elapsedRealtime()+delaySec*1000}) {Text("Start in ${delaySec}s")}
            }}
        } else OutlinedButton({at=0L;message="Cancelled"}){Text("Cancel countdown")}
        if(message.isNotEmpty()) Note(message)
    }
}

@Composable internal fun MatchedComparisons(history:List<Pair<RunData,Summary>>) {
    val comparable=history.filter { (r,s) -> r.header.optInt("scoreVersion")==SCORE_VERSION &&
        s.errors==0L && s.performance!=null && s.outcome in setOf(Outcome.DRAINED,Outcome.FINISHED) &&
        r.config.expected.isNotEmpty() && s.means.keys.containsAll(r.config.expected) }
    val (run,score)=comparable.firstOrNull() ?: return
    val peers=comparable.drop(1).filter {(r,_) -> r.config==run.config && r.mode==run.mode &&
        r.header.optString("model")==run.header.optString("model") && r.header.optInt("storageGb")==run.header.optInt("storageGb") &&
        r.header.optBoolean("restored")==run.header.optBoolean("restored")}.take(10)
    Heading("Matched performance")
    Panel {
        Note("${run.title} · same device model, storage, scoring version and settings")
        if(peers.isEmpty()) Note("Repeat this configuration for a comparison.")
        else {
            val values=peers.mapNotNull {it.second.performance?.toDouble()}
            val ref=Diagnostics.median(values)
            Pair2("Previous median","%.0f · n=%d".format(ref,values.size))
            if(ref>0) Pair2("Change","%+.1f%%".format(100*(score.performance!!/ref-1)))
            score.groups.forEach{(label,value)->
                val past=peers.mapNotNull {it.second.groups[label]?.toDouble()}
                if(past.size>=3){
                    val mid=Diagnostics.median(past)
                    if(mid>0 && value<mid*.9) Note("$label is over 10% below your recent median. Repeat under similar thermal conditions.")
                }
            }
            val prior=peers.firstOrNull {it.first.header.optString("build")!=run.header.optString("build")}
            prior?.let { (r,s)-> Note("Last other firmware · ${r.header.optString("build")} · ${s.performance} pts") }
        }
    }
}
