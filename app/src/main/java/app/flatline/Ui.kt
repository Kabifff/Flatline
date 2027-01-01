package app.flatline

import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.DateFormat
import java.util.Date
import kotlin.math.roundToInt

private sealed interface Screen { data object Catalyst : Screen; data object Home : Screen; data class Result(val id: String) : Screen; data object Custom : Screen; data object Phone : Screen; data object Display : Screen; data object History : Screen; data object Board : Screen; data object Update : Screen; data object Lab : Screen }

internal fun hm(min: Double) = min.roundToInt().let { "${it / 60}h ${"%02d".format(it % 60)}m" }
internal fun num(v: Double) = if (v == 0.0) "0" else if (v >= 100) "%,.0f".format(v) else if (v >= 10) "%.1f".format(v) else "%.2f".format(v)
internal fun device(r: RunData) = r.header.optString("device")

@Composable fun App(act: MainActivity) {
    val store = remember { Store(act) }
    val live by RunService.live.collectAsState(); val finished by RunService.finished.collectAsState()
    var screen by remember { mutableStateOf<Screen>(Screen.Home) }
    LaunchedEffect(finished) { finished?.let { screen = Screen.Result(it); RunService.finished.value = null } }
    LaunchedEffect(act.openRun.value) { act.openRun.value?.let { screen = Screen.Result(it); act.openRun.value = null } }
    LaunchedEffect(act.openUpdates.value) {
        if (act.openUpdates.value) { screen = Screen.Update; act.openUpdates.value = false }
    }
    LaunchedEffect(live?.id) { act.holdScreen(live?.takeIf { it.mode != Mode.RECHARGE }?.config) }
    MaterialTheme(colorScheme = palette()) {
        Surface(Modifier.fillMaxSize(), color = Bg) {
            val l = live
            if (act.floating.value && l==null) FloatingPanel(act)
            else if (l?.mode == Mode.RECHARGE) RechargeScreen(l) else if (l != null) RunScreen(act, l) else when (val s = screen) {
                Screen.Home -> Home(act, store) { screen = it }
                is Screen.Result -> ResultScreen(act, store, s.id) { screen = Screen.Home }
                Screen.Custom -> CustomScreen(store, { screen = Screen.Update }) { screen = Screen.Home }
                Screen.Update -> UpdateScreen(store) { screen = Screen.Custom }
                Screen.Lab -> LabScreen(act, store) { screen = Screen.Home }
                Screen.Catalyst -> Catalyst(act,store) { screen=Screen.Home }
                Screen.Phone -> PhoneScreen { screen = Screen.Home }
                Screen.Display -> DisplayTest { screen = Screen.Home }
                Screen.History -> HistoryScreen(act, store) { screen = Screen.Home }
                Screen.Board -> BoardScreen { screen = Screen.Home }
            }
        }
    }
}

// ---------- building blocks ----------
@Composable internal fun Page(title: String, back: (() -> Unit)? = null, content: @Composable ColumnScope.() -> Unit) {
    if (back != null) BackHandler(onBack = back)
    Column(Modifier.fillMaxSize().safeDrawingPadding().wrapContentWidth(Alignment.CenterHorizontally).widthIn(max=840.dp).fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp, vertical = 16.dp), Arrangement.spacedBy(14.dp)) {
        if (back != null) TextButton(back, contentPadding = PaddingValues(0.dp)) { Text(tr("Back","Volver")) }
        if (title == "Flatline") Horizon() else Text(title, fontSize = 28.sp, fontWeight = FontWeight.Bold, color = Ink)
        content(); Spacer(Modifier.height(24.dp))
    }
}
@Composable internal fun Panel(content: @Composable ColumnScope.() -> Unit) = Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(Card).border(1.dp, Line.copy(alpha=.65f), RoundedCornerShape(14.dp)).padding(16.dp), Arrangement.spacedBy(8.dp), content = content)
@Composable internal fun Heading(t: String) = Text(t, fontSize = 17.sp, fontWeight = FontWeight.SemiBold, color = violet, modifier = Modifier.padding(top = 8.dp).semantics { heading() })
@Composable internal fun Note(t: String) = Text(t, color = Dim, fontSize = 14.sp, lineHeight = 20.sp)
@Composable internal fun Pair2(k: String, v: String) = Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween) {
    Text(k, color = Dim, fontSize = 14.sp, modifier = Modifier.weight(1f)); Text(v, color = Ink, fontSize = 14.sp, modifier = Modifier.padding(start = 12.dp))
}

@Composable private fun UpdateScreen(store: Store, back: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var auto by remember { mutableStateOf(Updates.enabled(ctx)) }
    var release by remember { mutableStateOf(Updates.cached(ctx)) }
    var checked by remember { mutableLongStateOf(store.prefs.getLong("updateChecked", 0)) }
    var busy by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf("") }
    fun launchUpdate(progress: String, action: suspend () -> Unit) {
        busy = true
        message = progress
        scope.launch {
            try { action() }
            catch (e: kotlinx.coroutines.CancellationException) { throw e }
            catch (e: Exception) { message = "Update failed. ${e.message ?: "Try again later."}" }
            finally { busy = false }
        }
    }
    Page("App updates", back) {
        Panel {
            Pair2("Installed", BuildConfig.VERSION_NAME)
            if (checked > 0) Note("Last checked ${DateFormat.getDateTimeInstance().format(Date(checked))}")
            Button(enabled = !busy, onClick = {
                launchUpdate("Checking GitHub…") {
                    release = withContext(Dispatchers.IO) { Updates.checkLatest(ctx) }
                    checked = store.prefs.getLong("updateChecked", 0)
                    message = if (release == null) "Flatline is up to date." else ""
                }
            }) { Text(tr("Check for updates","Buscar actualizaciones")) }
            release?.let { update ->
                Text("Flatline ${update.version} available", color = Amber)
                Button(enabled = !busy, onClick = {
                    launchUpdate("Preparing and verifying the update…") {
                        val file = withContext(Dispatchers.IO) { Updates.prepare(ctx, update) }
                        message = if (ctx.packageManager.canRequestPackageInstalls()) "Confirm installation in Android."
                            else "Allow installations from Flatline, then return and tap Install again."
                        Updates.install(ctx, file)
                    }
                }) { Text(if (Updates.ready(ctx, update)) "Install update" else "Download and install") }
            }
            if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
            if (message.isNotEmpty()) Note(message)
        }
        Panel {
            Toggle("Automatic updates", auto) { on ->
                if (Updates.configure(ctx, on)) auto = on
                else message = "Android could not schedule updates. Please try again."
            }
            Note("Check GitHub about once a day and download verified stable updates on unmetered networks. Android asks before installing. Updates pause during benchmarks.")
            if (auto && !ctx.getSystemService(android.app.NotificationManager::class.java).areNotificationsEnabled()) {
                TextButton({ ctx.startActivity(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                    .putExtra(Settings.EXTRA_APP_PACKAGE, ctx.packageName)) }) { Text("Enable update notifications") }
            }
        }
    }
}

// ---------- home ----------
private data class Ready(val ok: Boolean, val text: String, val fix: Intent? = null)
private fun checks(act: MainActivity): List<Ready> {
    val s = Probe(act).sample(0, true, false)
    val notify = act.getSystemService(android.app.NotificationManager::class.java).areNotificationsEnabled()
    val exempt = act.getSystemService(android.os.PowerManager::class.java).isIgnoringBatteryOptimizations(act.packageName)
    val app = Uri.parse("package:${act.packageName}")
    return listOf(
        Ready(s.level >= 99, if (s.level >= 99) "Battery is full" else "Battery is at ${s.level}%. Charge to 100% for a ranked score"),
        Ready(!s.plugged, if (s.plugged) "Unplug the charger" else "Charger is unplugged"),
        Ready(!s.saver, if (s.saver) "Turn off Power saving" else "Power saving is off", Intent(Settings.ACTION_BATTERY_SAVER_SETTINGS)),
        Ready(s.batC < 35, "Battery is at ${s.batC} °C" + if (s.batC < 35) "" else ". Let it cool below 35 °C"),
        Ready(notify, if (notify) "Notifications are on" else "Allow notifications to get your score after restart", Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, act.packageName)),
        Ready(exempt, if (exempt) "Background battery use is unrestricted" else "Set battery use to Unrestricted, so One UI doesn't put the app to sleep", Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, app)),
    )
}

@Composable private fun Home(act: MainActivity, store: Store, go: (Screen) -> Unit) {
    var mode by remember { mutableStateOf(Mode.DRAIN) }; var profile by remember { mutableStateOf(Profile.TORTURE) }
    var list by remember { mutableStateOf<List<Pair<RunData, Summary>>?>(null) }
    var broken by remember { mutableStateOf<RunData?>(null) }
    var checks by remember { mutableStateOf(checks(act)) }
    var confirm by remember { mutableStateOf(false) }
    var target by remember { mutableIntStateOf(0) }
    val stored = remember { store.config }
    var precise by remember { mutableStateOf(false) }
    var trial by remember { mutableStateOf(stored.copy(startC = 33, repeats = 3)) }
    val config = if (mode == Mode.STRESS && precise) trial else if (mode == Mode.DRAIN) (if (profile != Profile.TORTURE) Config.standard(profile).copy(pauseAt = stored.pauseAt) else stored).copy(stopAt = target) else stored
    LaunchedEffect(Unit) {
        withContext(Dispatchers.IO) { store.finishAfterBoot(); broken = store.interrupted(); list = store.all().map { it to store.summary(it) } }
        while (true) { delay(2000); checks = checks(act) }
    }
    Page("Flatline") {
        val gb = remember { Probe.storageGb(act) }
        Note("${Devices.find(Build.MODEL)?.name ?: Build.MODEL} · $gb GB" + if (Devices.isTarget(Build.MODEL, gb)) " · reference phone" else "")
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button({ go(Screen.Lab) }, Modifier.weight(1f)) { Text(tr("Lab","Laboratorio")) }
            OutlinedButton({ go(Screen.Custom) }, Modifier.weight(1f)) { Text(tr("Settings","Ajustes")) }
        }
        OutlinedButton({go(Screen.Catalyst)},Modifier.fillMaxWidth()) { Text("Catalyst  /  Research Mode") }
        broken?.let { r ->
            Panel {
                Text("A test was interrupted", color = Ink, fontWeight = FontWeight.SemiBold); Note("The app closed at ${r.samples.lastOrNull()?.level ?: "?"}% battery. Continue where it left off, or keep what was measured.")
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button({ RunService.resume(act, r.id) }) { Text("Continue test") }
                    TextButton({ Journal(store.file(r.id)).use { it.write(org.json.JSONObject().put("t", "e").put("el", 0).put("k", "end").put("d", "stopped")) }; go(Screen.Result(r.id)) }) { Text("End it") }
                }
            }
        }
        Panel {
            Mode.entries.forEach { m ->
                val selected = m == mode && !precise
                Row(Modifier.fillMaxWidth().selectable(selected, role = Role.RadioButton) { mode = m; precise = false }.padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                    RadioButton(selected, null); Column(Modifier.padding(start = 12.dp)) { Text(if (spanish) listOf("Descarga","Estabilidad","Prueba rápida","Registro de carga")[m.ordinal] else if (m == Mode.DRAIN && target > 0) "Partial discharge" else m.label, color = Ink, fontWeight = FontWeight.Medium)
                    Note(when(m) {
                        Mode.DRAIN -> if (target > 0) "Stops at $target% · unranked" else m.blurb
                        Mode.STRESS -> "${stored.repeats} loops of selected tests"
                        Mode.QUICK -> "One loop · about ${stored.loopSeconds / 60 + 1} min"
                        else -> m.blurb
                    }) }
                }
                if (m == Mode.STRESS) {
                    Row(Modifier.fillMaxWidth().selectable(precise,role=Role.RadioButton) {
                        mode=Mode.STRESS
                        precise=true
                    }.padding(vertical=6.dp),verticalAlignment=Alignment.CenterVertically) {
                        RadioButton(precise,null)
                        Column(Modifier.padding(start=12.dp)) {
                            Text(tr("Precision Mode","Modo de precision"),color=laser,fontWeight=FontWeight.SemiBold)
                            Note(tr("Cool between trials and compare repeatability","Enfriar entre pruebas y comparar resultados"))
                        }
                    }
                }
            }
        }
        if (mode == Mode.STRESS && precise) Panel {
            Column(verticalArrangement=Arrangement.spacedBy(8.dp)) {
                Note("Reference setup  /  1. Choose your normal workload. 2. Unplug, turn off battery saver and close other apps. 3. Run the trials and save a stable mean from Results.")
                OutlinedButton({ trial=stored.copy(startC=33,repeats=5,restSec=300,shuffle=false) }) { Text("Use reference settings") }
                OutlinedButton({ trial=stored.copy(startC=32,repeats=10,restSec=1800,pauseAt=minOf(42,stored.pauseAt)) }) { Text("Long session / 30 min rests") }
                Choice("Repetitions", listOf(3,5,10), trial.repeats) { trial = trial.copy(repeats = it) }
                Choice("Maximum starting battery temperature (C)", listOf(28,30,32,33,35,37), trial.startC) { trial = trial.copy(startC = it) }
                Choice("Minimum rest (seconds)", listOf(0,60,300,900,1800), trial.restSec) { trial = trial.copy(restSec = it) }
                Toggle("Shuffle phases per loop", trial.shuffle) { trial = trial.copy(shuffle = it) }
                Note("Unranked. Stay unplugged and keep Flatline visible. Stops at 15% or after 30 extra minutes waiting for cool conditions.")
            }
        }
        if (mode == Mode.DRAIN) Panel {
            Text(tr("Drain by","Carga de trabajo"), color = Ink, fontWeight = FontWeight.SemiBold)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) { Profile.entries.forEach { p -> FilterChip(p == profile, { profile = p }, { Text(p.label) }) } }
            Note(profile.blurb + ".")
            Choice(tr("Stop at battery % · 0 runs to shutdown","Fin de descarga (%)"), listOf(0,10,20,30,50,80), target) { target = it }
            if (target > 0) Slider(target.toFloat(), { target = it.roundToInt() }, valueRange=1f..99f, steps=97)
            if (target > 0) Note("Stop at $target%. Sampling may overshoot slightly.")
        }
        if (mode == Mode.DRAIN) Panel {
            Text(tr("Before you start","Antes de empezar"), color = Ink, fontWeight = FontWeight.SemiBold)
            checks.forEach { c ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(if (c.ok) "✓" else "!", color = if (c.ok) Good else Amber, fontWeight = FontWeight.Bold, modifier = Modifier.width(22.dp))
                    Text(c.text, color = if (c.ok) Dim else Ink, fontSize = 14.sp, modifier = Modifier.weight(1f))
                    if (!c.ok && c.fix != null) TextButton({ runCatching { act.startActivity(c.fix) } }) { Text("Fix") }
                }
            }
            Note(tr("Airplane mode keeps calls and syncing out of the result.","El modo avión evita llamadas y sincronizaciones."))
        }
        if (mode != Mode.RECHARGE && !config.isStandard) Note("Custom settings are on, so the result will be unranked.")
        Button({ if (mode == Mode.DRAIN) confirm = true else act.begin(mode, config) }, Modifier.fillMaxWidth().heightIn(min=54.dp),
            enabled = mode != Mode.DRAIN || target == 0 || target < Probe(act).sample(0,true,false).level) { Text(if (mode == Mode.STRESS && precise) "Start precision test" else if (spanish) "Iniciar prueba" else if (mode == Mode.DRAIN) "Start drain test" else "Start ${mode.label.lowercase()}", fontSize = 16.sp) }
        if (act.cameraRefused.value) Note("The camera profile needs camera access. You can allow it in the phone's settings for Flatline.")
        Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween) { TextButton({ go(Screen.History) }) { Text(tr("History","Historial")) }; TextButton({ go(Screen.Board) }) { Text(tr("Leaderboard","Clasificación")) }; TextButton({ go(Screen.Phone) }) { Text(tr("Phone info","Dispositivo")) } }
        Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween) { TextButton({ go(Screen.Update) }) { Text(tr("App updates","Actualizaciones")) }; TextButton({ go(Screen.Display) }) { Text(tr("Display test","Pantalla")) } }
        Heading(tr("Results","Resultados"))
        if (list?.isEmpty() == true) Note("No results yet.")
        list?.filter { it.first.id != broken?.id }?.forEach { (r, s) ->
            Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(Card).clickable { go(Screen.Result(r.id)) }.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) { Text(r.title, color = Ink); Note(DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(Date(r.wall)) + if (s.caveats.isEmpty()) "" else " · unranked") }
                Text(if (r.mode == Mode.RECHARGE) "${s.firstLevel}% to ${s.lastLevel}%" else s.score?.toString() ?: "No score", color = if (s.score != null) Ink else Dim, fontSize = if (s.score != null) 22.sp else 14.sp, fontWeight = FontWeight.SemiBold)
            }
        }
    }
    if (confirm) AlertDialog({ confirm = false }, { Button({ confirm = false; act.begin(Mode.DRAIN, config) }) { Text(tr("Start drain test","Iniciar descarga")) } }, dismissButton = { TextButton({ confirm = false }) { Text(tr("Cancel","Cancelar")) } },
        title = { Text(if(target > 0) "Stop at $target% battery" else "This will empty the battery") },
        text = { Text(if (target>0) "Keep the phone unplugged on a hard, open surface and stay nearby. This run pauses at ${config.pauseAt} °C and will not be ranked." else "The phone will get hot and switch itself off. Save your work, put it on a hard, open surface away from anything flammable, and stay nearby. The test pauses if the battery reaches ${config.pauseAt} °C.\n\nAfterwards, charge it, turn it on and unlock it. Your score arrives as a notification.\n\nFull drains wear the battery a little each time.") })
}

// ---------- while running ----------
@Composable private fun RunScreen(act: MainActivity, l: Live) {
    var ask by remember { mutableStateOf(false) }; var now by remember { mutableLongStateOf(android.os.SystemClock.elapsedRealtime()) }
    LaunchedEffect(Unit) { while (true) { delay(1000); now = android.os.SystemClock.elapsedRealtime() } }
    BackHandler { ask = true }
    // The panel drifts slowly so hours of the same text don't mark an OLED screen.
    val step = ((now / 60_000) % 8).toInt(); val dx = listOf(0, 6, 12, 18, 24, 18, 12, 6)[step]; val dy = listOf(0, 20, 40, 60, 80, 100, 60, 30)[step]
    Box(Modifier.fillMaxSize()) {
        AndroidView({ c -> StressSurface(c).also { act.surface = it } }, Modifier.fillMaxSize(), onRelease = { act.surface = null })
        when (Stage.propFor(l.phase)) {
            Stage.Prop.VIDEO -> AndroidView({ c -> VideoView(c) }, Modifier.align(Alignment.Center).fillMaxWidth().aspectRatio(16f / 9f), onRelease = { Stage.video = null })
            Stage.Prop.WEB -> AndroidView({ c -> BenchWeb(c) }, Modifier.fillMaxSize(), onRelease = { if (Stage.web === it) Stage.web = null; it.destroy() })
            Stage.Prop.NONE -> Unit
        }
        Column(Modifier.safeDrawingPadding().verticalScroll(rememberScrollState()).padding(start = (12 + dx).dp, top = (12 + dy).dp).clip(RoundedCornerShape(14.dp)).background(Color(0xCC101010)).padding(16.dp).width(250.dp), Arrangement.spacedBy(6.dp)) {
            val s = l.sample; val min = (now - l.startedEl) / 60000.0
            Text("${s.level}%", color = laser, fontSize = 49.sp, fontWeight = FontWeight.Bold, lineHeight = 52.sp)
            Text(if (s.cooling) "Paused to cool down" else l.phase?.label ?: "Starting", color = Amber, fontSize = 15.sp)
            Pair2("Running for", hm(min)); Pair2("Loop", if (l.mode == Mode.STRESS) "${l.loop} of ${l.config.repeats}" else "${l.loop}")
            Pair2("Battery", "${s.batC} °C"); Pair2("Power", if (s.ma > 0) "%.1f W".format(s.mv * s.ma / 1e6) else "Not reported")
            if (l.config.scienceOnly) {
                Note("${l.scienceUnits} complete  /  ${l.config.threads} CPU workers")
                ResearchTrace(l.phase==Phase.GRAVITY,l.scienceUnits)
            }
            if (l.config.startC == 0) LiveInstruments(l, now)
            else if (l.phase == null) Note("Resting until the phone is visible, thermal pressure is low and battery is at or below ${l.config.startC} C.")
            if (!l.config.sweep && l.loopScores.size > 1) Pair2("Speed vs first loop", "${(l.loopScores.last() / l.loopScores.first() * 100).roundToInt()}%")
            if (s.plugged && !l.config.scienceOnly) Text("Unplug the charger: this run is now unranked", color = Amber, fontSize = 13.sp)
            OutlinedButton({ ask = true }) { Text(tr("Stop test","Detener prueba")) }
        }
    }
    if (ask) AlertDialog({ ask = false }, { Button({ ask = false; RunService.stop() }) { Text(tr("Stop test","Detener prueba")) } }, dismissButton = { TextButton({ ask = false }) { Text("Keep running") } },
        title = { Text("Stop this test?") }, text = { Text(if (l.mode == Mode.DRAIN) "A drain test only gets a score if the battery runs out. What has been measured so far is kept." else "What has been measured so far is kept.") })
}

@Composable private fun RechargeScreen(l: Live) {
    var now by remember { mutableLongStateOf(android.os.SystemClock.elapsedRealtime()) }
    LaunchedEffect(Unit) { while (true) { delay(1000); now = android.os.SystemClock.elapsedRealtime() } }
    Page("Recharge log") {
        val s = l.sample
        Panel {
            Text("${s.level}%", color = Ink, fontSize = 56.sp, fontWeight = FontWeight.Bold)
            Text(if (s.plugged) "Charging" else "Connect the charger", color = Amber)
            Pair2("Recording for", hm((now - l.startedEl) / 60000.0)); Pair2("Into the battery", if (s.ma > 0) "%.1f W".format(s.mv * s.ma / 1e6) else "Not reported"); Pair2("Battery", "${s.batC} °C")
        }
        Note("You can turn the screen off or use other apps. For a clean result, leave the phone alone until it reaches 100%.")
        OutlinedButton({ RunService.stop() }) { Text("Stop recording") }
    }
}

// ---------- results ----------
@Composable private fun ResultScreen(act: MainActivity, store: Store, id: String, back: () -> Unit) {
    var data by remember(id) { mutableStateOf<Pair<RunData, Summary>?>(null) }; var others by remember { mutableStateOf(emptyList<Pair<RunData, Summary>>()) }
    var version by remember { mutableIntStateOf(0) }; var base by remember { mutableStateOf(Baseline.provisional(Profile.TORTURE)) }; var gone by remember { mutableStateOf(false) }
    LaunchedEffect(id, version) { withContext(Dispatchers.IO) { val x = store.load(id); if (x != null) base = store.baseline(x.profile); data = x?.let { it to store.summary(it) }; gone = data == null; others = store.all().filter { it.id != id && it.measures.isNotEmpty() && it.profile == x?.profile }.map { it to store.summary(it) } } }
    val d = data; if (d == null) { Page("Result", back) { if (gone) Note("This result could not be read.") }; return }
    val (r, s) = d; val ctx = LocalContext.current
    var cmp by remember { mutableStateOf<Pair<RunData, Summary>?>(null) }; var pick by remember { mutableStateOf(false) }; var table by remember { mutableStateOf(false) }; var del by remember { mutableStateOf(false) }
    val saveCsv = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/csv")) { u -> u?.let { ctx.contentResolver.openOutputStream(it)?.use { o -> o.write(store.csv(r).toByteArray()) } } }
    val saveJson = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { u -> u?.let { ctx.contentResolver.openOutputStream(it)?.use { o -> o.write(store.json(r, s).toByteArray()) } } }
    if (r.config.scienceOnly) {
        ScienceResult(r,s,back,{saveJson.launch("$id.json")},{store.delete(id);back()})
        return
    }
    if (r.mode == Mode.RECHARGE) { RechargeResult(store, r, back); return }
    Page(r.title, back) {
        if (r.config.sweep) Panel {
            Note("Resolution changes each loop. Speed differences include pixel count.")
            r.measures.filter { it.metric == Metric.GPU_SCENE }.forEach {
                Pair2("${sweepHeight(it.loop)}p","%.2f fps".format(it.value))
            }
        }
        if (r.config.startC > 0) PrecisionReport(r, base, store)
        if(r.config.startC == 0 && r.ended=="finished") CompletionStrip(id)
        Note("${device(r)} · ${r.header.optInt("storageGb")} GB · Android ${r.header.optString("android")}")
        Panel {
            Text(s.score?.let { "%,d".format(it) } ?: "No overall score", color = Ink, fontSize = if (s.score != null) 60.sp else 26.sp, fontWeight = FontWeight.Bold)
            Note(s.outcome.label + if (r.config.stopAt>0) ". Partial discharge to ${r.config.stopAt}%." else if (r.mode == Mode.DRAIN && s.score == null) ". A drain test is scored when the battery runs out." else "")
            if (r.mode == Mode.DRAIN && r.profile != Profile.TORTURE && s.outcome == Outcome.DRAINED) Text("${hm(s.runtimeMin)} of ${r.profile.label.lowercase()}", color = Ink, fontSize = 20.sp)
            if (s.errors > 0) Text("This phone got ${s.errors} calculations wrong. A healthy phone gets none wrong, however hot it is.", color = Color(0xFFFF6B5E), fontWeight = FontWeight.SemiBold)
            if (s.caveats.isNotEmpty()) Text("Unranked: " + s.caveats.joinToString(". "), color = Amber, fontSize = 14.sp)
            HorizontalDivider(color = Line)
            Pair2("Performance", s.performance?.let { "%,d".format(it) } ?: "–")
            if (r.mode == Mode.DRAIN) Pair2("Endurance", s.endurance?.let { "%,d".format(it) } ?: "–")
            Pair2("Stability", s.stability?.let { "%.0f%%".format(it * 100) } ?: "Needs 3 loops")
            if (!base.measured) Note("The built-in references are estimates. Compare runs made with the same settings and scoring version.")
            else Note("1,000 = ${base.name}")
        }
        Panel {
            Pair2("Time under load", hm(s.runtimeMin)); Pair2("Battery", "${s.firstLevel}% to ${s.lastLevel}%"); Pair2("Loops", "${s.loops}")
            Pair2("Energy used", if (s.energyWh > 0) "%.1f Wh".format(s.energyWh) else "Not reported"); Pair2("Hottest battery", "%.1f °C".format(s.peakBatC))
            if (s.coolingMin > 0) Pair2("Paused to cool down", hm(s.coolingMin))
        }
        DiagnosticPanel(r,s,base)
        val slow = remember(r, base) { Report.throttling(r, base) }
        if (r.mode != Mode.QUICK) { Heading("Slowdown"); Panel { slow.forEach { Text(it, color = Ink, fontSize = 15.sp, lineHeight = 21.sp) } } }
        if (s.checks > 0 || r.mode == Mode.DRAIN) { Heading(tr("Health","Estado")); Panel {
            if (s.checks > 0) { Pair2("Calculations checked", "%,d".format(s.checks)); Pair2("Wrong answers", "${s.errors}")
                r.checks.filter { it.errors + it.gpuErrors > 0 }.take(5).forEach { k -> Note("Loop ${k.loop}: " + listOfNotNull(if (k.errors > 0) "${k.errors} on the CPU" + (if (k.core >= 0) ", core ${k.core}" else "") else null, if (k.gpuErrors > 0) "${k.gpuErrors} on the GPU" else null).joinToString(", ")) } }
            if (r.mode == Mode.DRAIN) { val b = remember(r) { Report.battery(r) }
                Pair2("Battery capacity, roughly", b?.let { "%,.0f mAh".format(it.fullMah) + (it.percent?.let { p -> ", $p% of rated" } ?: "") } ?: "Not enough data")
                if (b != null) Note((if (b.fromGauge) "From the phone's own charge counter." else "From current readings taken every few seconds.") + " Expect it to be off by several percent. The trend across tests means more than one number.") }
        } }
        val t0 = r.samples.firstOrNull()?.el ?: 0; fun mins(el: Long) = (el - t0) / 60000.0
        val idx = remember(r, base) { Scoring.loopIndex(r, base) }
        if (idx.size > 1) Chart("Speed per loop", "pts", idx.map { (loop, v) -> mins(r.measures.last { it.loop == loop }.el) to v })
        val thin = remember(r) { val k = maxOf(1, r.samples.size / 400); r.samples.filterIndexed { i, _ -> i % k == 0 } }
        if (thin.size > 2) {
            Chart("Battery level", "%", thin.map { mins(it.el) to it.level.toDouble() }, 0.0, 100.0)
            Chart("Battery temperature", "°C", thin.map { mins(it.el) to it.batC })
            if (thin.any { it.ma > 0 }) Chart("Power draw", "W", thin.map { mins(it.el) to it.mv * it.ma / 1e6 }, 0.0)
            if (thin.any { it.mhz > 0 }) Chart("Fastest CPU core", "MHz", thin.map { mins(it.el) to it.mhz.toDouble() }, 0.0)
        }
        Heading(tr("Scores by part","Puntuaciones por componente")); Panel { s.groups.forEach { (g, v) -> Pair2(g, "%,d".format(v)) } }
        val gpuMetrics = r.config.expected.filter { it.group == "GPU" }
        if (!r.config.sweep && gpuMetrics.isNotEmpty()) {
            var showGpu by remember { mutableStateOf(false) }
            TextButton({ showGpu = !showGpu }) { Text(if (showGpu) "Hide GPU details" else "How was the GPU scored?") }
            if (showGpu) Panel {
                val h = r.config.renderHeight
                Note("Off-screen 3D scenes: ${r.config.renderWidth} × $h. The GPU score combines results relative to ${if (base.measured) "your saved" else "estimated"} references using a weighted geometric mean. A score of 1,000 matches the reference.")
                val weight = gpuMetrics.filter { it in s.means }.sumOf { it.weight }
                for (m in gpuMetrics) {
                    val value = s.means[m]
                    val reference = base.values.getValue(m)
                    Text(m.label, color = Ink)
                    if (value == null) Note("Missing · excluded from score")
                    else Note("${num(value)} / ${num(reference)} ${m.unit} · %.1f%% weight".format(100 * m.weight / weight))
                }
                if (Metric.VK_RAYS in s.means) Note("Ray tracing is reported separately and has no weight.")
                r.events.filter { it.kind == "gpu_error" }.map { it.detail }.distinct().forEach { Note(it) }
            }
        }
        Row(verticalAlignment = Alignment.CenterVertically) { Box(Modifier.weight(1f)) { Heading(tr("Averages","Promedios")) }; if (others.isNotEmpty()) TextButton({ pick = true }) { Text(if (cmp == null) "Compare" else "Change") } }
        cmp?.let { Note("Compared with ${device(it.first)}, ${DateFormat.getDateInstance(DateFormat.MEDIUM).format(Date(it.first.wall))}. Positive is better.") }
        Panel { Metric.entries.forEach { m -> s.means[m]?.let { v ->
            val delta = cmp?.second?.means?.get(m)?.let { o -> "  %+.0f%%".format((Scoring.ratio(m, v, o) - 1) * 100) } ?: ""
            Pair2(m.label, "${num(v)} ${m.unit}$delta") } } }
        TextButton({ table = !table }) { Text(if (table) "Hide every loop" else "Show every loop") }
        if (table) Panel { r.measures.groupBy { it.loop }.forEach { (loop, ms) -> Text("Loop $loop, minute ${mins(ms.last().el).roundToInt()}", color = Ink, fontSize = 14.sp, fontWeight = FontWeight.SemiBold); ms.forEach { Pair2(it.metric.label, "${num(it.value)} ${it.metric.unit}") } } }
        ReportFiles(r,s,base)
        Heading(tr("Use this result","Usar este resultado"))
        Button({ act.startActivity(ResultCard.share(act, r, s, base)) }, Modifier.fillMaxWidth()) { Text(tr("Share result card","Compartir resultado")) }
        if (Leaderboard.available && Leaderboard.eligible(r, s)) SubmitPanel(r, s)
        val mine = Scoring.baselineFrom(r, s, "${device(r)}, ${DateFormat.getDateInstance(DateFormat.MEDIUM).format(Date(r.wall))}")
        if (mine != null) {
            val pooled = remember(others,r) { Diagnostics.pooled(listOf(r)+others.map { it.first }) }
            if(pooled != null) OutlinedButton({store.setBaseline(r.profile,pooled); version++}) { Text("Calibrate · ${pooled.name}") }
        }
        if (mine != null) OutlinedButton({ store.setBaseline(r.profile, mine); version++ }, Modifier.fillMaxWidth()) { Text("Make this run the 1,000-point reference") }
        if (base.measured) TextButton({ store.setBaseline(r.profile, null); version++ }) { Text("Go back to estimated reference") }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) { OutlinedButton({ saveCsv.launch("$id.csv") }) { Text(tr("Save CSV","Guardar CSV")) }; OutlinedButton({ saveJson.launch("$id.json") }) { Text(tr("Save JSON","Guardar JSON")) } }
        TextButton({ del = true }) { Text(tr("Delete result","Borrar resultado")) }
    }
    if (pick) AlertDialog({ pick = false }, { TextButton({ pick = false }) { Text(tr("Close","Cerrar")) } }, title = { Text("Compare with") }, text = { Column(Modifier.verticalScroll(rememberScrollState())) { others.forEach { o ->
        Text("${o.first.title}, ${DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(Date(o.first.wall))}", Modifier.fillMaxWidth().clickable { cmp = o; pick = false }.padding(vertical = 14.dp)) } } })
    if (del) AlertDialog({ del = false }, { Button({ store.delete(id); back() }) { Text(tr("Delete result","Borrar resultado")) } }, dismissButton = { TextButton({ del = false }) { Text(tr("Cancel","Cancelar")) } }, title = { Text("Delete this result?") }, text = { Text("Its log and charts can't be recovered.") })
}

@Composable private fun SubmitPanel(r: RunData, s: Summary) {
    var share by remember(r) { mutableStateOf(false) }
    val prefs = Store(LocalContext.current).prefs
    var details by remember(r){mutableStateOf(PublicDetails())}
    var link by remember(r) { mutableStateOf(prefs.getString("link:"+r.id,null)) }
    var show by remember { mutableStateOf(false) }; var state by remember(r) { mutableStateOf<String?>(null) }; var busy by remember { mutableStateOf(false) }; val scope = rememberCoroutineScope()
    Panel {
        link?.let { PublicLink(it) }
        if (!busy && link == null) Toggle("Share a searchable result link",share){share=it}
        if (share && link==null && !busy) PublicOptions(prefs,details){details=it}
        if (share) Note("Anyone can see this score, model verification, chipset, RAM, storage, Android build, date and runtime. Public links are permanent.")
        Text("Public leaderboard", color = Ink, fontWeight = FontWeight.SemiBold)
        Note("Sends this result to ${Uri.parse(Leaderboard.url).host}: model, storage, Android build, date, measurements, and battery level, power and temperature over time. No name, account or serial number. Your phone's security chip signs it to prove it is real.")
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button({ busy = true; scope.launch { state = withContext(Dispatchers.IO) { runCatching { "Submitted. Score on the leaderboard: %,d".format(Leaderboard.submit(r, s,share,details).also {
                    if(share) {
                        val u="${Leaderboard.url}/result/${Leaderboard.payload(r,s).getString("run")}?profile=${r.profile.name}"
                        prefs.edit().putString("link:"+r.id,u).apply()
                        link=u
                    }
                }) }.getOrElse { "Not submitted: ${it.message}" } }; busy = false } }, enabled = !busy && state?.startsWith("Submitted") != true) { Text(if (busy) "Submitting" else "Submit result") }
            TextButton({ show = true }) { Text("See what is sent") }
        }
        state?.let { Note(it) }
    }
    if (show) AlertDialog({ show = false }, { TextButton({ show = false }) { Text(tr("Close","Cerrar")) } }, title = { Text("What is sent") }, text = { Text(remember { Leaderboard.payload(r, s,share,details).toString(1).take(20_000) }, Modifier.verticalScroll(rememberScrollState()), fontSize = 11.sp) })
}

@Composable private fun RechargeResult(store: Store, r: RunData, back: () -> Unit) {
    val c = remember(r) { Report.recharge(r) }; val ctx = LocalContext.current
    val saveCsv = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/csv")) { u -> u?.let { ctx.contentResolver.openOutputStream(it)?.use { o -> o.write(store.csv(r).toByteArray()) } } }
    Page("Recharge log", back) {
        ReportFiles(r,store.summary(r),store.baseline(r.profile))
        Note("${device(r)} · ${DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(Date(r.wall))}")
        if (c == null) Note("The charger was never connected, so there is nothing to show.") else {
            Panel {
                Text("${c.from}% to ${c.to}%", color = Ink, fontSize = 40.sp, fontWeight = FontWeight.Bold)
                listOf(20, 50, 80, 90, 100).forEach { m -> if (c.from < m) Pair2("Time to $m%", c.minutesTo[m]?.let { hm(it) } ?: "Not reached") }
                Pair2("Fastest charging", if (c.peakW > 0) "%.1f W".format(c.peakW) else "Not reported"); Pair2("Hottest battery", "%.1f °C".format(c.peakC))
                Note("Power is measured going into the battery, so it is lower than the charger's rating. An empty phone can only start recording once it has charged enough to turn on.")
            }
            val t0 = r.samples.first().el; val k = maxOf(1, r.samples.size / 400); val thin = r.samples.filterIndexed { i, _ -> i % k == 0 }; fun x(s: Sample) = (s.el - t0) / 60000.0
            if (thin.size > 2) { Chart("Battery level", "%", thin.map { x(it) to it.level.toDouble() }, 0.0, 100.0); if (thin.any { it.ma > 0 }) Chart("Charging power", "W", thin.map { x(it) to it.mv * it.ma / 1e6 }, 0.0); Chart("Battery temperature", "°C", thin.map { x(it) to it.batC }) }
        }
        OutlinedButton({ saveCsv.launch("${r.id}.csv") }) { Text(tr("Save CSV","Guardar CSV")) }
        TextButton({ store.delete(r.id); back() }) { Text(tr("Delete result","Borrar resultado")) }
    }
}

// ---------- history and leaderboard ----------
@Composable private fun HistoryScreen(act: MainActivity, store: Store, back: () -> Unit) {
    var profile by remember { mutableStateOf(Profile.TORTURE) }; var all by remember { mutableStateOf<List<Pair<RunData, Summary>>?>(null) }; var months by remember { mutableIntStateOf(store.prefs.getInt("remindMonths", 0)) }
    LaunchedEffect(Unit) { all = withContext(Dispatchers.IO) { store.all().filter { it.mode == Mode.DRAIN && it.header.optString("model") == Build.MODEL }.map { it to store.summary(it) }.filter { it.second.outcome == Outcome.DRAINED }.sortedBy { it.first.wall }.also { l -> l.lastOrNull()?.let { profile = it.first.profile } } } }
    Page(tr("History","Historial"), back) {
        Note("Every full drain on this phone, oldest first. Repeat the same profile every few months to see it age.")
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) { Profile.entries.forEach { p -> FilterChip(p == profile, { profile = p }, { Text(p.label) }) } }
        val runs = all?.filter { it.first.profile == profile }.orEmpty()
        if (all != null && runs.size < 2) Note(if (runs.isEmpty()) "No full drains with this profile yet." else "One full drain so far. Charts appear after the second.")
        if (runs.size >= 2) {
            // Software updates are the other thing that changes a phone, so mark where they happened.
            val updates = runs.zipWithNext().filter { (a, b) -> a.first.header.optString("build") != b.first.header.optString("build") }.map { it.second.first }
            val marks = updates.map { it.wall / 60000.0 }; val day: (Double) -> String = { DateFormat.getDateInstance(DateFormat.MEDIUM).format(Date((it * 60000).toLong())) }
            @Composable fun trend(title: String, unit: String, v: (Pair<RunData, Summary>) -> Double?) { val p = runs.mapNotNull { r -> v(r)?.let { r.first.wall / 60000.0 to it } }; if (p.size >= 2) Chart(title, unit, p, x = day, marks = marks) }
            trend("Score", "pts") { (r, s) -> s.score?.takeIf { r.header.optInt("scoreVersion", 1) == SCORE_VERSION }?.toDouble() }
            trend("Time to empty", "min") { it.second.runtimeMin }; trend("Battery capacity, roughly", "% of rated") { Report.battery(it.first)?.percent?.toDouble() }
            trend("Performance", "pts") { (r, s) -> s.performance?.takeIf { r.header.optInt("scoreVersion", 1) == SCORE_VERSION }?.toDouble() }; trend("Hottest battery", "°C") { it.second.peakBatC }
            if (updates.isNotEmpty()) { Heading("Software updates"); Panel { updates.forEach { Pair2("First test on ${it.header.optString("build")}", DateFormat.getDateInstance(DateFormat.MEDIUM).format(Date(it.wall))) } }; Note("Amber lines in the charts mark these.") }
        }
        Heading("Remind me to test again")
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) { listOf(0 to "Off", 1 to "Monthly", 3 to "Every 3 months", 6 to "Every 6 months").forEach { (m, t) -> FilterChip(m == months, { months = m; store.prefs.edit().putInt("remindMonths", m).apply(); Reminders.schedule(act) }, { Text(t) }) } }
    }
}

@Composable private fun BoardScreen(back: () -> Unit) {
    var profile by remember { mutableStateOf(Profile.TORTURE) }; var rows by remember { mutableStateOf<List<Leaderboard.Row>?>(null) }; var error by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(profile) { rows = null; error = null; if (Leaderboard.available) withContext(Dispatchers.IO) { runCatching { Leaderboard.models(profile) } }.onSuccess { rows = it }.onFailure { error = it.message ?: "No connection" } }
    Page(tr("Leaderboard","Clasificación"), back) {
        if (!Leaderboard.available) { Note("The leaderboard isn't online yet. Your results stay on this phone."); return@Page }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) { Profile.entries.forEach { p -> FilterChip(p == profile, { profile = p }, { Text(p.label) }) } }
        CommunityPanel(profile)
        error?.let { Note("Could not load the leaderboard: $it") }
        if (rows == null && error == null) Note("Loading")
        rows?.let { l ->
            if (l.isEmpty()) Note("No results for this profile yet.")
            var search by remember { mutableStateOf("") }
            OutlinedTextField(search,{search=it},label={Text("Find model or storage")})
            l.filter { "${it.model} ${Devices.find(it.model)?.name} ${it.storageGb}".contains(search,true) }.forEachIndexed { i, m -> Panel { Row(verticalAlignment = Alignment.CenterVertically) {
                Text("${i + 1}", color = Dim, modifier = Modifier.width(32.dp))
                Column(Modifier.weight(1f)) { Text(Devices.find(m.model)?.name ?: m.model, color = Ink, fontWeight = FontWeight.Medium); Note("${m.storageGb} GB · ${hm(m.runtimeMin)} · ${m.results} ${if (m.results == 1) "result" else "results"} · best %,d".format(m.best)) }
                Text("%,d".format(m.median), color = Ink, fontSize = 22.sp, fontWeight = FontWeight.SemiBold) } } }
            Note("Ranked by median score, which one unusual phone can't move much. To add yours, open a ranked drain result and submit it.")
        }
    }
}

/** One series, one axis. Touch or drag to read a value. */
@Composable internal fun Chart(title: String, unit: String, pts: List<Pair<Double, Double>>, min: Double? = null, max: Double? = null, x: (Double) -> String = ::hm, marks: List<Double> = emptyList()) {
    var at by remember(pts) { mutableStateOf<Int?>(null) }
    val lo0 = pts.minOf { it.second }; val hi0 = pts.maxOf { it.second }; val pad = maxOf((hi0 - lo0) * .1, hi0 * .01, .1)
    val lo = min ?: (lo0 - pad); val hi = max ?: (hi0 + pad); val x0 = pts.first().first; val x1 = maxOf(pts.last().first, x0 + .01)
    fun near(px: Float, w: Int): Int { val t = x0 + (x1 - x0) * (px / w).coerceIn(0f, 1f); return pts.indices.minBy { kotlin.math.abs(pts[it].first - t) } }
    Panel {
        Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween) { Text(title, color = Ink, fontSize = 15.sp, fontWeight = FontWeight.Medium); at?.let { Text("${num(pts[it].second)} $unit at ${x(pts[it].first)}", color = Ink, fontSize = 13.sp) } }
        Row {
            Column(Modifier.height(130.dp).width(52.dp), Arrangement.SpaceBetween) { Text(num(hi), color = Dim, fontSize = 11.sp); Text(num(lo), color = Dim, fontSize = 11.sp) }
            Canvas(Modifier.weight(1f).height(130.dp).semantics { contentDescription = "$title from ${num(pts.first().second)} to ${num(pts.last().second)} $unit" }
                .pointerInput(pts) { detectTapGestures { at = near(it.x, size.width) } }.pointerInput(pts) { detectHorizontalDragGestures { c, _ -> at = near(c.position.x, size.width) } }) {
                fun p(i: Int) = Offset(((pts[i].first - x0) / (x1 - x0) * size.width).toFloat(), ((1 - (pts[i].second - lo) / (hi - lo)) * size.height).toFloat())
                for (k in 0..2) drawLine(Line, Offset(0f, size.height * k / 2), Offset(size.width, size.height * k / 2), 1f)
                marks.forEach { val px = ((it - x0) / (x1 - x0) * size.width).toFloat(); drawLine(Amber, Offset(px, 0f), Offset(px, size.height), 1.5.dp.toPx()) }
                if (pts.size < 30) pts.indices.forEach { drawCircle(Series, 3.dp.toPx(), p(it)) }
                drawPath(Path().apply { pts.indices.forEach { i -> val o = p(i); if (i == 0) moveTo(o.x, o.y) else lineTo(o.x, o.y) } }, Series, style = Stroke(2.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
                at?.let { val o = p(it); drawLine(Dim, Offset(o.x, 0f), Offset(o.x, size.height), 1.dp.toPx()); drawCircle(Card, 6.dp.toPx(), o); drawCircle(Series, 4.dp.toPx(), o) }
            }
        }
        Row(Modifier.fillMaxWidth().padding(start = 52.dp), Arrangement.SpaceBetween) { Text(x(x0), color = Dim, fontSize = 11.sp); Text(x(x1), color = Dim, fontSize = 11.sp) }
    }
}

// ---------- settings, info, display ----------
@Composable private fun CustomScreen(store: Store, updates: () -> Unit, back: () -> Unit) {
    var c by remember { mutableStateOf(store.config) }; var auto by remember { mutableStateOf(store.prefs.getBoolean("automation", false)) }
    fun set(n: Config) { c = n; store.config = n }
    Page(tr("Settings","Ajustes"), back) {
        Appearance(store)
        OutlinedButton(updates, Modifier.fillMaxWidth()) { Text(tr("App updates","Actualizaciones")) }
        Note(if (c.isStandard) "Standard settings. Results are ranked." else "Custom settings. Results are saved but unranked.")
        Note("These apply to the torture profile, the stability loop and the quick benchmark. Other profiles always use their own settings.")
        Choice("Seconds per test", listOf(5, 10, 20, 40, 60), c.phaseSec) { set(c.copy(phaseSec = it)) }
        Choice("3D scene height", listOf(720, 1080, 1440, 2160), c.renderHeight) { set(c.copy(renderHeight = it, width = 0)) }
        Choice("Screen brightness %", listOf(1, 25, 50, 75, 100), c.brightnessPct) { set(c.copy(brightnessPct = it)) }
        Choice("CPU threads (0 = all cores)", listOf(0, 1, 2, 4, 8, 16), c.threads) { set(c.copy(threads = it)) }
        TestOptions(c, store, ::set)
        Heading(tr("Tests","Pruebas"))
        Panel { Phase.entries.filter { it in Profile.TORTURE.phases }.forEach { p -> Toggle(p.label, p in c.phases) { on -> val n = if (on) c.phases + p else c.phases - p; if (n.isNotEmpty()) set(c.copy(phases = n)) } } }
        if (!c.isStandard) OutlinedButton({ set(Config()) }) { Text(tr("Restore standard settings","Restablecer ajustes")) }
        Heading(tr("After a drain","Tras la descarga"))
        var re by remember { mutableStateOf(store.prefs.getBoolean("autoRecharge", true)) }
        Panel { Toggle("Record the recharge", re) { re = it; store.prefs.edit().putBoolean("autoRecharge", it).apply() }; Note("When the phone starts again after a drain test, logs charging speed and heat up to 100%.") }
        Heading(tr("Automation","Automatización"))
        Panel { Toggle("Allow adb automation", auto) { auto = it; store.prefs.edit().putBoolean("automation", it).apply() }; Note("Lets a connected computer, or another app on this phone, start and stop tests. Shares live readings in app-specific storage. Leave it off when you don't need it.") }
        val ctx = LocalContext.current
        TextButton({ ctx.startActivity(Intent(Intent.ACTION_VIEW,Uri.parse("https://github.com/Kabifff/Flatline/releases"))) }) { Text(tr("Release notes and update history","Historial de versiones")) }
        Heading(tr("About","Acerca de"))
        Panel { Pair2("Version", BuildConfig.VERSION_NAME); Note("Flatline is free software under the GNU General Public License, version 3. It comes with no warranty. You may share and change it under that license.\n\nSource code and licenses: github.com/Kabifff/Flatline") }
    }
}
@Composable internal fun Toggle(label: String, on: Boolean, set: (Boolean) -> Unit) = Row(Modifier.fillMaxWidth().toggleable(on, role = Role.Switch, onValueChange = set).padding(vertical = 4.dp), Arrangement.SpaceBetween, Alignment.CenterVertically) { Text(label, color = Ink, modifier=Modifier.weight(1f)); Switch(on, null) }
@Composable internal fun Choice(label: String, options: List<Int>, value: Int, set: (Int) -> Unit) = Column { Text(label, color = Ink, fontSize = 15.sp); Row(Modifier.horizontalScroll(rememberScrollState()), Arrangement.spacedBy(8.dp)) { options.forEach { FilterChip(it == value, { set(it) }, { Text("$it") }) } } }

@Composable private fun PhoneScreen(back: () -> Unit) {
    val ctx = LocalContext.current; val probe = remember { Probe(ctx) }; var s by remember { mutableStateOf(probe.sample(0, true, false)) }
    LaunchedEffect(Unit) { while (true) { delay(1500); s = probe.sample(0, true, false) } }
    val mem = remember { android.app.ActivityManager.MemoryInfo().also { ctx.getSystemService(android.app.ActivityManager::class.java).getMemoryInfo(it) } }
    var vk by remember { mutableStateOf("Checking") }; LaunchedEffect(Unit) { vk = withContext(Dispatchers.IO) { Native.vkInfo().let { if (it.startsWith("!")) "Unavailable: ${it.drop(1)}" else it } } }
    val dev = remember { Devices.find(Build.MODEL) }; val dm = ctx.resources.displayMetrics
    Page(tr("Phone info","Dispositivo"), back) {
        Panel { Pair2("Phone", dev?.name ?: "${Build.MANUFACTURER} ${Build.MODEL}"); Pair2("Model", Build.MODEL); Pair2("Chip", if (Build.VERSION.SDK_INT >= 31) "${Build.SOC_MANUFACTURER} ${Build.SOC_MODEL}" else Build.HARDWARE)
            Pair2("CPU cores", "${Runtime.getRuntime().availableProcessors()}"); if (Gpu.info.isNotEmpty()) Pair2("GPU", Gpu.info); Pair2("Vulkan", vk); Pair2("Memory", "%.1f GB".format(mem.totalMem / 1e9)); Pair2("Storage", "${Probe.storageGb(ctx)} GB")
            Pair2("Screen now", "${dm.widthPixels} × ${dm.heightPixels}, ${ctx.display.refreshRate.roundToInt()} Hz"); Pair2("Android", "${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})"); dev?.let { Pair2("Rated battery", "${it.batteryMah} mAh") } }
        Heading("Right now"); Panel { Pair2("Battery", "${s.level}%"); Pair2("Temperature", "${s.batC} °C"); Pair2("Voltage", "%.2f V".format(s.mv / 1000.0)); Pair2("Current", "%.0f mA".format(s.ma)); Pair2("Fastest core", if (s.mhz > 0) "${s.mhz} MHz" else "Not reported"); Pair2("Heat status", "${s.thermal} of 6") }
    }
}

@Composable private fun DisplayTest(back: () -> Unit) {
    val colors = listOf(Color.Red, Color.Green, Color.Blue, Color.White, Color.Black, Color(0xFF0D0D0D), Color(0xFF303030), Color.Gray, Color.Transparent); var i by remember { mutableIntStateOf(0) }; var touches by remember { mutableStateOf(emptyList<Offset>()) }; var most by remember { mutableIntStateOf(0) }
    BackHandler(onBack = back)
    var firstTouch by remember { mutableLongStateOf(0L) }
    var events by remember { mutableIntStateOf(0) }
    var hz by remember { mutableIntStateOf(0) }
    val touchPage = i == colors.size
    Box(Modifier.fillMaxSize().background(if (touchPage) Bg else colors[i]).pointerInput(touchPage) {
        if (!touchPage) detectTapGestures { i++ } else awaitEachGesture { events=0; do { val e = awaitPointerEvent()
            val stamp=e.changes.first().uptimeMillis
            if (firstTouch==0L || events==0) firstTouch=stamp
            events++
            if(stamp-firstTouch>=500) {
                hz=((events-1)*1000L/(stamp-firstTouch)).toInt()
                events=0
            }
            touches = e.changes.filter { it.pressed }.map { it.position }; most = maxOf(most, touches.size) } while (touches.isNotEmpty()) }
    }) {
        if (i == colors.lastIndex) Canvas(Modifier.fillMaxSize()) {
            drawRect(androidx.compose.ui.graphics.Brush.horizontalGradient(listOf(Color.Black,Color.White)))
        }
        if (touchPage) { Canvas(Modifier.fillMaxSize()) { touches.forEach { drawCircle(Amber, 36.dp.toPx(), it, style = Stroke(3.dp.toPx())) } }; Text("Put all your fingers on the screen. Most at once: $most. Move continuously for delivered event rate: $hz Hz.", color = Ink, modifier = Modifier.safeDrawingPadding().padding(24.dp)) }
        else if (i == 0) Text("Look for stuck or dead pixels. Tap for the next color.", color = Color.White, modifier = Modifier.safeDrawingPadding().padding(24.dp))
        if (touchPage) TextButton(back, Modifier.align(Alignment.BottomCenter).safeDrawingPadding().padding(24.dp)) { Text("Done") }
    }
}
