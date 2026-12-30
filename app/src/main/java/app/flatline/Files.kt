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

import android.graphics.Paint
import android.graphics.pdf.PdfDocument
import java.io.InputStream
import java.io.OutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

internal object Files {
    fun report(r:RunData,s:Summary,b:Baseline) = buildList {
        add("FLATLINE   /   ${r.title}")
        add("${r.header.optString("device")}   •   Android ${r.header.optString("android")}   •   ${r.header.optString("build")}")
        add(DateFormat.getDateTimeInstance().format(Date(r.wall)))
        add("Score ${s.score ?: "—"}   •   ${s.outcome.label}   •   ${b.name}")
        addAll(s.caveats)
        add("Battery ${s.firstLevel}% to ${s.lastLevel}%   •   ${s.peakBatC} °C peak   •   %.2f Wh".format(s.energyWh))
        addAll(Diagnostics.health(r,s,b))
        addAll(Report.throttling(r,b))
        Report.recharge(r)?.let { add("Peak charge %.2f W".format(it.peakW)); it.minutesTo.forEach { (level,t)-> add("$level% after %.1f minutes".format(t)) } }
        s.means.forEach { (m,v)-> add("${m.label}   %.2f ${m.unit}".format(v)) }
        add("Config   "+r.config.toJson())
        r.events.filter {it.kind!="frames"}.forEach { add("${it.el} ms   ${it.kind}   ${it.detail}") }
    }
    fun pdf(lines:List<String>,out:OutputStream) {
        val doc = PdfDocument()
        try {
            val p=Paint(Paint.ANTI_ALIAS_FLAG).apply {textSize=11f}
            val rows=lines.flatMap { it.chunked(70) }
            rows.chunked(44).forEachIndexed { i,part ->
                val page=doc.startPage(PdfDocument.PageInfo.Builder(595,842,i+1).create())
                val canvas=page.canvas
                canvas.drawColor(0xff090a1b.toInt())
                part.forEachIndexed { n,line ->
                    p.color=if(n==0) 0xff58f6ec.toInt() else 0xfff7f5ff.toInt()
                    canvas.drawText(line,32f,42f+n*17f,p)
                }
                doc.finishPage(page)
            }
            doc.writeTo(out)
        } finally { doc.close() }
    }
    fun html(lines:List<String>) = "<!doctype html><meta charset=utf-8><title>Flatline</title><style>body{background:#090a1b;color:#f7f5ff;font:16px system-ui;max-width:54em;margin:auto;padding:2em;overflow-wrap:anywhere}p:first-child{color:#58f6ec;font-size:2em}p:nth-child(4){color:#ff639f}</style>"+
        lines.joinToString(""){"<p>"+android.text.TextUtils.htmlEncode(it)+"</p>"}

    fun backup(store:Store,out:OutputStream) {
        ZipOutputStream(out).use {zip ->
            for(run in store.all()) {
                if(run.ended==null && run.events.none{it.kind=="scored"}) continue
                zip.putNextEntry(ZipEntry(run.id+".log"))
                store.file(run.id).inputStream().use { it.copyTo(zip) }
                zip.closeEntry()
            }
        }
    }
    fun restore(store:Store,input:InputStream):Int {
        var count=0
        var bytes=0L
        ZipInputStream(input).use { zip ->
            repeat(501) { index ->
                val entry=zip.nextEntry ?: return count
                require(index<500 && entry.name.matches(Regex("run-[0-9]{1,16}[.]log")))
                val id=entry.name.removeSuffix(".log")
                val target=store.file(id)
                val temp=File.createTempFile("restore",".tmp",target.parentFile)
                try {
                    temp.outputStream().buffered().use { stream ->
                        val buf=ByteArray(16384)
                        var fileBytes=0
                        while(true) {
                            val n=zip.read(buf)
                            if(n<0) break
                            bytes+=n; fileBytes+=n
                            require(bytes<=128*1024*1024 && fileBytes<=16*1024*1024)
                            stream.write(buf,0,n)
                        }
                    }
                    if(!target.exists()){
                        val records=temp.readLines().filter { it.isNotBlank() }.map { requireNotNull(Journal.decode(it)) }
                        val r=requireNotNull(RunData.parse(records))
                        require(records.first()===r.header && r.id==id && r.header.optString("device").length<=128)
                        require(r.ended!=null || r.events.any{it.kind=="scored"})
                        require(r.samples.zipWithNext().all { (a,b) -> a.el<=b.el })
                        require(r.events.filter {it.kind=="frames"}.all { e ->
                            val trace=JSONObject(e.detail).getJSONArray("trace")
                            trace.length()<=120 && (0 until trace.length()).all {trace.getDouble(it).isFinite()}
                        })
                        require(r.measures.all {it.value.isFinite() && it.value>0 && it.loop>0})
                        require(r.samples.all {it.level in 0..100 && it.batC.isFinite() && it.ma.isFinite()})
                        r.header.put("restored",true)
                        temp.bufferedWriter().use { writer -> records.forEach {writer.appendLine(Journal.encode(it))} }
                        if(!target.exists() && temp.renameTo(target)) count++
                    }
                } finally {temp.delete()}
            }
        }
        return count
    }
}

@Composable internal fun ReportFiles(r:RunData,s:Summary,b:Baseline) {
    val ctx=LocalContext.current
    val scope=rememberCoroutineScope()
    var status by remember {mutableStateOf("")}
    fun save(uri:android.net.Uri?,pdf:Boolean) {
        if(uri==null) return
        scope.launch {
            status=withContext(Dispatchers.IO) {
                runCatching {
                    val lines=Files.report(r,s,b)
                    requireNotNull(ctx.contentResolver.openOutputStream(uri)).use {
                        if(pdf) Files.pdf(lines,it) else it.write(Files.html(lines).toByteArray())
                    }
                    "Saved"
                }.getOrElse {"Could not save report"}
            }
        }
    }
    val pdf=rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/pdf")){ save(it,true) }
    val html=rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/html")){ save(it,false) }
    Row {TextButton({pdf.launch("${r.id}.pdf")}){Text("Save PDF")}; TextButton({html.launch("${r.id}.html")}){Text("Save HTML")}}
    if(status.isNotBlank()) Note(status)
}

@Composable internal fun ArchivePanel(store:Store,refresh:()->Unit) {
    val scope=rememberCoroutineScope()
    val resolver=LocalContext.current.contentResolver
    var status by remember {mutableStateOf("")}
    var secure by remember {mutableStateOf(false)}
    var pass by remember {mutableStateOf("")}
    var busy by remember {mutableStateOf(false)}
    fun process(uri:android.net.Uri?,restore:Boolean,encrypted:Boolean=false) {
        if(uri==null || busy)return
        val secret=pass
        if(encrypted && secret.length<12){ status="Enter the passphrase and choose the file again."; return }
        pass=""
        busy=true
        scope.launch {
            status=withContext(Dispatchers.IO) {
                runCatching {
                    if(restore) {
                        val count=requireNotNull(resolver.openInputStream(uri)).use {Files.restore(store,if(encrypted) PrivateArchive.open(secret,it) else it)}
                        "$count results restored"
                    } else {
                        val sealedBytes=if(encrypted) PrivateArchive.seal(secret){Files.backup(store,it)} else null
                        requireNotNull(resolver.openOutputStream(uri,"wt")).use {
                            if(sealedBytes==null) Files.backup(store,it) else it.write(sealedBytes)
                        }
                        "Backup saved"
                    }
                }.getOrElse {"Could not finish. Check passphrase, file size and free space."}
            }
            busy=false
            refresh()
        }
    }
    val save=rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/zip")){process(it,false)}
    val load=rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()){process(it,true)}
    val seal=rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")){process(it,false,true)}
    val unseal=rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()){process(it,true,true)}
    Heading("Local backup")
    Note("Completed test logs only. Restore trusted Flatline archives. Existing runs are skipped and restored runs are unranked.")
    Toggle("Passphrase protected transfer",secure) { secure=it; pass="" }
    if(secure) {
        Note("Choose a local or synced folder. Under 8 MiB compressed. Use a unique passphrase of at least 12 characters. Lost passphrases cannot be recovered.")
        OutlinedTextField(pass,{pass=it},label={Text("Passphrase")},singleLine=true,
            visualTransformation=androidx.compose.ui.text.input.PasswordVisualTransformation(),
            keyboardOptions=androidx.compose.foundation.text.KeyboardOptions(keyboardType=androidx.compose.ui.text.input.KeyboardType.Password))
        Row {
            TextButton({seal.launch("Flatline.flt")},enabled=!busy && pass.length>=12){ Text("Encrypt") }
            TextButton({unseal.launch(arrayOf("*/*"))},enabled=!busy && pass.length>=12){ Text("Decrypt and restore") }
        }
    } else if(!busy) Row {TextButton({save.launch("Flatline-results.zip")}){Text("Backup")}; TextButton({load.launch(arrayOf("application/zip"))}){Text("Restore")}}
    if(status.isNotBlank()) Note(status)
}
