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
    val source=rows ?: run {Note("Loading…");return}
    val results=remember(source) {
        source.map { original ->
            val r=JSONObject(original.toString())
            val watts=r.optDouble("meanW")
            if(watts in 0.01..100.0 && r.optDouble("performance").isFinite())
                r.put("pointsPerW",r.getDouble("performance")/watts)
            r
        }
    }
    if(results.isEmpty()){Note("No public summaries yet.");return}
    Panel {
        Note("Top 500 opted-in results for ${profile.label}. Verification refers to the model. Hardware details are self-reported.")
        OutlinedTextField(query,{query=it},label={Text("Model, RAM, chip, firmware…")})
        Note("Order and group medians within this sample. Regions, pilot codes and power are optional and self-reported. Points per watt uses the performance index.")
        FlowRow(horizontalArrangement=Arrangement.spacedBy(6.dp)){
            listOf("score","performance","stability","endurance","minutes","pointsPerW").forEach { key ->
                FilterChip(ranking==key,{ranking=key},{Text(key)})
            }
        }
        Toggle("Verified model only",verified){verified=it}
        FlowRow(horizontalArrangement=Arrangement.spacedBy(6.dp)){
            communityKeys.forEach { key ->
                FilterChip(group==key,{group=key},{Text(key)})
            }
        }
    }
    fun value(r:JSONObject,k:String):String = when(k){
        "Model" -> r.optString("model")
        "Maker" -> r.optString("maker").takeUnless { it.isBlank() || it=="null" } ?: "Unspecified"
        "Pilot" -> r.optString("pilot").takeUnless { it.isBlank() || it=="null" } ?: "Unlinked"
        "Region" -> r.optString("region").takeUnless { it.isBlank() || it=="null" } ?: "Unspecified"
        "Chip" -> r.optString("chip")
        "RAM" -> "${r.optInt("ram")} MB"
        "Storage" -> "${r.optInt("storage")} GB"
        "Firmware" -> r.optString("build")
        else -> "Android ${r.optString("android")}"
    }
    val filtered=results.filter {r -> (!verified || r.optInt("attested")==1) &&
        (communityKeys.any {value(r,it).contains(query,true)} ||
            Devices.find(r.optString("model"))?.name?.contains(query,true)==true) && r.optDouble(ranking).isFinite() }
        .sortedByDescending { it.getDouble(ranking) }
    filtered.firstOrNull()?.let { Pair2("Best shared $ranking",it.optString("model")+" / "+it.optString(ranking)) }
    Heading("Community references")
    Panel {
        Note("Median $ranking in this filtered sample. At least three submissions per group.")
        val groups=filtered.groupBy {value(it,group)}.filterValues {it.size>=3}.map { (key,list) ->
            Triple(key,Diagnostics.median(list.map {it.getDouble(ranking)}),list.size)
        }.sortedByDescending {it.second}
        AggregateExport(groups,profile,group,ranking)
        if(groups.isEmpty()) Note("Insufficient sample")
        groups.take(20).forEach{Pair2(it.first,"%.2f · n=%d".format(it.second,it.third))}
    }
    if(selected.isNotEmpty()) {
        Heading("Side by side")
        val scroll=rememberScrollState()
        Row(Modifier.horizontalScroll(scroll),horizontalArrangement=Arrangement.spacedBy(10.dp)){
            selected.forEach {r->Column(Modifier.width(215.dp)){Panel {
                Text(r.optString("model"),color=laser)
                communityKeys.drop(1).forEach {Note(value(r,it))}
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

data class PublicDetails(val alias:String?=null,val region:String?=null,val hardware:Boolean=false)

private val communityKeys=listOf("Model","Chip","RAM","Storage","Android","Firmware","Maker","Region","Pilot")

@Composable internal fun PublicOptions(prefs:android.content.SharedPreferences,details:PublicDetails,set:(PublicDetails)->Unit) {
    Note("Optional public fields. A pilot code links any shared runs that use it. Anyone can copy a code. It does not prove identity.")
    Toggle("Attach local pilot code",details.alias!=null) { enabled ->
        val code=if(!enabled) null else prefs.getString("pilot",null) ?: java.util.UUID.randomUUID().toString().replace("-","").take(12).also {
            prefs.edit().putString("pilot",it).apply()
        }
        set(details.copy(alias=code))
    }
    details.alias?.let { Note("Public pilot code $it") }
    Toggle("Publish maker and estimated watts",details.hardware){set(details.copy(hardware=it))}
    Note("Public region. Choose manually or omit.")
    Row(Modifier.horizontalScroll(rememberScrollState()),horizontalArrangement=Arrangement.spacedBy(6.dp)){
        listOf(null,"Africa","Asia","Europe","North America","South America","Oceania").forEach { region ->
            FilterChip(details.region==region,{set(details.copy(region=region))},{Text(region ?: "Omit")})
        }
    }
}

@Composable private fun AggregateExport(groups:List<Triple<String,Double,Int>>,profile:Profile,key:String,ranking:String){
    if(groups.isEmpty() || key=="Pilot")return
    val ctx=LocalContext.current
    val scope=rememberCoroutineScope()
    var status by remember {mutableStateOf("")}
    val save=rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        if(uri!=null)scope.launch {
            status=withContext(Dispatchers.IO) {
                runCatching {
                    val rows=org.json.JSONArray()
                    groups.forEach { (name,median,n) ->
                        rows.put(JSONObject().put("group",name).put("median",median).put("n",n))
                    }
                    val json=JSONObject().put("profile",profile.name).put("groupBy",key).put("metric",ranking)
                        .put("scope","Filtered top 500 shared results, groups of at least three").put("rows",rows)
                    requireNotNull(ctx.contentResolver.openOutputStream(uri)).use { it.write(json.toString(2).toByteArray()) }
                    "Exported group medians"
                }.getOrElse { "Could not write file" }
            }
        }
    }
    TextButton({save.launch("Flatline-groups.json")}) {Text("Export grouped data")}
    if(status.isNotBlank())Note(status)
}
