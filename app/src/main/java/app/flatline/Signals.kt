package app.flatline

import android.Manifest.permission.*
import android.content.pm.PackageManager.PERMISSION_GRANTED
import android.location.*
import android.media.*
import android.net.*
import android.os.*
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material3.*
import androidx.compose.runtime.*
import kotlinx.coroutines.*
import java.net.*
import kotlin.math.abs

private suspend fun latency(net: Network): String {
    val times=mutableListOf<Double>()
    repeat(6) {
        currentCoroutineContext().ensureActive()
        val start=System.nanoTime()
        try {
            val url=URL(Leaderboard.url+"/v1/models?profile=TORTURE")
            val connection=net.openConnection(url) as HttpURLConnection
            try {
                connection.instanceFollowRedirects=false
                connection.connectTimeout=3000
                connection.readTimeout=3000
                connection.useCaches=false
                if(connection.responseCode==200) {
                    times.add((System.nanoTime()-start)/1e6)
                    connection.inputStream.use { it.read() }
                }
            } finally { connection.disconnect() }
        } catch (_:java.io.IOException) { /* Count failed requests below. */ }
        delay(500)
    }
    if(times.size<2) return "Only ${times.size} of 6 responses. Insufficient data."
    return "Median %.0f ms  /  mean successive difference %.0f ms  /  %d failed requests".format(
        Diagnostics.median(times),times.zipWithNext { a,b -> abs(b-a) }.average(),6-times.size)
}

@Composable internal fun SignalLab(act:MainActivity) {
    var open by remember { mutableStateOf(false) }
    Toggle("Signal diagnostics",open){open=it}
    if(!open)return
    val scope=rememberCoroutineScope()
    Panel {
        Heading("Wi-Fi response time")
        Note("Sends six HTTPS requests to the Flatline leaderboard over active Wi-Fi. The service sees your IP address. Includes network and server time.")
        var report by remember {mutableStateOf("")}
        var busy by remember {mutableStateOf(false)}
        OutlinedButton({
            busy=true
            scope.launch {
                try {
                    val cm=act.getSystemService(ConnectivityManager::class.java)
                    val net=cm.activeNetwork
                    val caps=cm.getNetworkCapabilities(net)
                    report=if(net!=null && caps?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)==true &&
                        caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN)==false)
                        withContext(Dispatchers.IO){ latency(net) } else "Requires active Wi-Fi without a VPN."
                } catch(e:SecurityException){report="Network access unavailable"}
                finally{busy=false}
            }
        },enabled=!busy && Leaderboard.available){Text(if(busy) "Measuring" else "Measure responses")}
        if(report.isNotBlank())Note(report)
    }
    Panel {
        Heading("Satellite fix")
        Note("Optional precise location access for up to 60 seconds. Only elapsed time and estimated accuracy are displayed. Flatline does not save or send coordinates.")
        var running by remember {mutableStateOf(false)}
        var status by remember {mutableStateOf("")}
        val ask=rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
            if(it[ACCESS_FINE_LOCATION]==true)running=true else status="Precise location unavailable."
        }
        OutlinedButton({
            if(running) {running=false;status="Stopped"}
            else if(act.checkSelfPermission(ACCESS_FINE_LOCATION)==PERMISSION_GRANTED)running=true
            else ask.launch(arrayOf(ACCESS_COARSE_LOCATION,ACCESS_FINE_LOCATION))
        }) {Text(if(running)"Cancel fix" else "Time next GPS fix")}
        if(running) DisposableEffect(Unit) {
            val lm=act.getSystemService(LocationManager::class.java)
            val start=SystemClock.elapsedRealtimeNanos()
            val listener=LocationListener { fix ->
                if(fix.elapsedRealtimeNanos>=start) {
                    status="%.2f s  /  estimated accuracy %.1f m".format((fix.elapsedRealtimeNanos-start)/1e9,fix.accuracy)
                    running=false
                }
            }
            status="Waiting for GPS"
            try {
                if(act.checkSelfPermission(ACCESS_FINE_LOCATION)==PERMISSION_GRANTED && lm.isProviderEnabled(LocationManager.GPS_PROVIDER))
                    lm.requestLocationUpdates(LocationManager.GPS_PROVIDER,0L,0f,listener,Looper.getMainLooper())
                else {status="GPS unavailable";running=false}
            } catch (_:RuntimeException){status="GPS unavailable";running=false}
            val timeout=scope.launch {delay(60000);status="No fix after 60 seconds";running=false}
            onDispose { timeout.cancel();lm.removeUpdates(listener) }
        }
        Note(status)
    }
    Panel {
        Heading("Bluetooth audio")
        val am=remember {act.getSystemService(AudioManager::class.java)}
        fun count()=am.getDevices(AudioManager.GET_DEVICES_OUTPUTS).count {
            it.type in listOf(AudioDeviceInfo.TYPE_BLUETOOTH_A2DP,AudioDeviceInfo.TYPE_BLUETOOTH_SCO,
                AudioDeviceInfo.TYPE_BLE_HEADSET, AudioDeviceInfo.TYPE_BLE_SPEAKER)
        }
        var outputs by remember { mutableIntStateOf(count()) }
        var drops by remember { mutableIntStateOf(0) }
        DisposableEffect(am){
            val callback=object: AudioDeviceCallback() {
                fun update(){val next=count();if(next<outputs)drops++;outputs=next}
                override fun onAudioDevicesAdded(devices:Array<out AudioDeviceInfo>){update()}
                override fun onAudioDevicesRemoved(devices:Array<out AudioDeviceInfo>){update()}
            }
            am.registerAudioDeviceCallback(callback,Handler(Looper.getMainLooper()))
            onDispose { am.unregisterAudioDeviceCallback(callback) }
        }
        Pair2("Available routes",outputs.toString())
        Pair2("Route count drops",drops.toString())
        Note("Counts changes while this panel is open. Route changes include intentional disconnects.")
    }
}
