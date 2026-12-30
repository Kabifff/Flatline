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

import androidx.compose.ui.graphics.asImageBitmap
import com.google.zxing.BarcodeFormat
import com.google.zxing.qrcode.QRCodeWriter

@Composable internal fun PublicLink(url:String) {
    val ctx=LocalContext.current
    val qr=remember(url) {
        val matrix=QRCodeWriter().encode(url,BarcodeFormat.QR_CODE,448,448)
        android.graphics.Bitmap.createBitmap(IntArray(448*448){ if(matrix[it%448,it/448]) android.graphics.Color.BLACK else android.graphics.Color.WHITE },
            448,448,android.graphics.Bitmap.Config.ARGB_8888).asImageBitmap()
    }
    Image(qr, "QR code for public result", Modifier.size(184.dp))
    TextButton({
        ctx.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT,url),"Share public score"))
    }){Text("Share result link")}
}

@Composable internal fun CommunityPanel(profile:Profile) {
    var open by remember {mutableStateOf(false)}
    OutlinedButton({open=!open}){Text(if(open) "Close comparison" else "Compare shared results")}
    if(!open) return
    var rows by remember(profile) {mutableStateOf<List<JSONObject>?>(null)}
    var error by remember(profile) {mutableStateOf(false)}
    var query by remember {mutableStateOf("")}
    var verified by remember {mutableStateOf(false)}
    var selected by remember(profile) {mutableStateOf(emptyList<JSONObject>())}
    var ranking by remember {mutableStateOf("score")}
    var group by remember {mutableStateOf("Model")}
    LaunchedEffect(profile) {
        try {rows=withContext(Dispatchers.IO){Leaderboard.community(profile)}}
        catch (_:java.io.IOException){error=true}
        catch (_:org.json.JSONException){error=true}
        catch (_:IllegalStateException){error=true}
    }
    if(error){Note("Shared results are unavailable on this server.");return}
    val results=rows ?: run {Note("Loading…");return}
    if(results.isEmpty()){Note("No public summaries yet.");return}
    Panel {
        Note("Top 500 opted-in results for ${profile.label}. Verification refers to the model. Hardware details are self-reported.")
        OutlinedTextField(query,{query=it},label={Text("Model, RAM, chip, firmware…")})
        Note("Order and group medians within this sample")
        FlowRow(horizontalArrangement=Arrangement.spacedBy(6.dp)){
            listOf("score","performance","stability","endurance","minutes").forEach { key ->
                FilterChip(ranking==key,{ranking=key},{Text(key)})
            }
        }
        Toggle("Verified model only",verified){verified=it}
        FlowRow(horizontalArrangement=Arrangement.spacedBy(6.dp)){
            listOf("Model","Chip","RAM","Storage","Android","Firmware").forEach { key ->
                FilterChip(group==key,{group=key},{Text(key)})
            }
        }
    }
    fun value(r:JSONObject,k:String):String = when(k){
        "Model" -> r.optString("model")
        "Chip" -> r.optString("chip")
        "RAM" -> "${r.optInt("ram")} MB"
        "Storage" -> "${r.optInt("storage")} GB"
        "Firmware" -> r.optString("build")
        else -> "Android ${r.optString("android")}"
    }
    val filtered=results.filter {r -> (!verified || r.optInt("attested")==1) &&
        (listOf("Model","Chip","RAM","Storage","Android","Firmware").any {value(r,it).contains(query,true)} ||
            Devices.find(r.optString("model"))?.name?.contains(query,true)==true) && r.optDouble(ranking).isFinite() }
        .sortedByDescending { it.getDouble(ranking) }
    filtered.firstOrNull()?.let { Pair2("Best shared $ranking",it.optString("model")+" / "+it.optString(ranking)) }
    Heading("Community references")
    Panel {
        Note("Median $ranking in this filtered sample. At least three submissions per group.")
        val groups=filtered.groupBy {value(it,group)}.filterValues {it.size>=3}.map { (key,list) ->
            Triple(key,Diagnostics.median(list.map {it.getDouble(ranking)}),list.size)
        }.sortedByDescending {it.second}
        if(groups.isEmpty()) Note("Insufficient sample")
        groups.take(20).forEach{Pair2(it.first,"%.2f · n=%d".format(it.second,it.third))}
    }
    if(selected.isNotEmpty()) {
        Heading("Side by side")
        val scroll=rememberScrollState()
        Row(Modifier.horizontalScroll(scroll),horizontalArrangement=Arrangement.spacedBy(10.dp)){
            selected.forEach {r->Column(Modifier.width(215.dp)){Panel {
                Text(r.optString("model"),color=laser)
                listOf("Chip","RAM","Storage","Android","Firmware").forEach {Note(value(r,it))}
                Pair2("Score",r.optString("score"))
                Pair2("Stability",r.optString("stability"))
                var price by remember(r){mutableStateOf("")}
                OutlinedTextField(price,{price=it.take(10)},label={Text("Local price")}, singleLine=true)
                price.toDoubleOrNull()?.takeIf { it>0 && it.isFinite() }?.let {
                    Pair2("Points / 100","%.1f".format(100*r.optDouble("score")/it))
                }
                Pair2("Performance",r.optString("performance"))
                Pair2("Endurance",r.optString("endurance"))
                Pair2("Percentile",r.optString("percentile")+"%")
                Note(r.optString("day"))
                TextButton({selected=selected-r}){Text("Remove")}
            }}}
        }
    }
    var limit by remember(query,profile){mutableIntStateOf(12)}
    Heading("Pick up to four results")
    filtered.take(limit).forEach { r ->
        FilterChip(r in selected, {selected=if(r in selected) selected-r else selected+r},
            {Text("${r.optString("model")} · ${r.optString(ranking)} · "+if(r.optInt("attested")==1)"Verified" else "Unverified")},
            enabled=selected.size<4 || r in selected)
    }
    if(limit<filtered.size) TextButton({limit+=12}){Text("Show more")}
}
