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
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.text.DateFormat
import java.util.Date
import kotlin.math.roundToInt

private val Bg = Color(0xFF101010); private val Card = Color(0xFF191919); private val Line = Color(0xFF383838)
private val Ink = Color(0xFFF4F3EF); private val Dim = Color(0xFFA9A8A2)
private val Amber = Color(0xFFFBB315); private val Series = Color(0xFF3987E5); private val Good = Color(0xFF0AAC23)

private sealed interface Screen { data object Home : Screen; data class Result(val id: String) : Screen; data object Custom : Screen; data object Phone : Screen; data object Display : Screen }

private fun hm(min: Double) = min.roundToInt().let { "${it / 60}h ${"%02d".format(it % 60)}m" }
private fun num(v: Double) = if (v == 0.0) "0" else if (v >= 100) "%,.0f".format(v) else if (v >= 10) "%.1f".format(v) else "%.2f".format(v)
private fun device(r: RunData) = r.header.optString("device")

@Composable fun App(act: MainActivity) {
    val store = remember { Store(act) }
    val live by RunService.live.collectAsState(); val finished by RunService.finished.collectAsState()
    var screen by remember { mutableStateOf<Screen>(Screen.Home) }
    LaunchedEffect(finished) { finished?.let { screen = Screen.Result(it); RunService.finished.value = null } }
    LaunchedEffect(act.openRun.value) { act.openRun.value?.let { screen = Screen.Result(it); act.openRun.value = null } }
    LaunchedEffect(live?.id) { act.holdScreen(live?.config) }
    MaterialTheme(darkColorScheme(primary = Amber, onPrimary = Color.Black, background = Bg, surface = Bg, onSurface = Ink, surfaceContainerHigh = Card, outline = Line, onSurfaceVariant = Dim)) {
        Surface(Modifier.fillMaxSize(), color = Bg) {
            val l = live
            if (l != null) RunScreen(act, l) else when (val s = screen) {
                Screen.Home -> Home(act, store) { screen = it }
                is Screen.Result -> ResultScreen(store, s.id) { screen = Screen.Home }
                Screen.Custom -> CustomScreen(store) { screen = Screen.Home }
                Screen.Phone -> PhoneScreen { screen = Screen.Home }
                Screen.Display -> DisplayTest { screen = Screen.Home }
            }
        }
    }
}

// ---------- building blocks ----------
@Composable private fun Page(title: String, back: (() -> Unit)? = null, content: @Composable ColumnScope.() -> Unit) {
    if (back != null) BackHandler(onBack = back)
    Column(Modifier.fillMaxSize().safeDrawingPadding().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp, vertical = 16.dp), Arrangement.spacedBy(14.dp)) {
        if (back != null) TextButton(back, contentPadding = PaddingValues(0.dp)) { Text("Back") }
        Text(title, fontSize = 28.sp, fontWeight = FontWeight.Bold, color = Ink)
        content(); Spacer(Modifier.height(24.dp))
    }
}
@Composable private fun Panel(content: @Composable ColumnScope.() -> Unit) = Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(Card).padding(16.dp), Arrangement.spacedBy(8.dp), content = content)
@Composable private fun Heading(t: String) = Text(t, fontSize = 17.sp, fontWeight = FontWeight.SemiBold, color = Ink, modifier = Modifier.padding(top = 8.dp))
@Composable private fun Note(t: String) = Text(t, color = Dim, fontSize = 14.sp, lineHeight = 20.sp)
@Composable private fun Pair2(k: String, v: String) = Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween) {
    Text(k, color = Dim, fontSize = 14.sp, modifier = Modifier.weight(1f)); Text(v, color = Ink, fontSize = 14.sp, modifier = Modifier.padding(start = 12.dp))
}

// ---------- home ----------
private data class Check(val ok: Boolean, val text: String, val fix: Intent? = null)
private fun checks(act: MainActivity): List<Check> {
    val s = Probe(act).sample(0, true, false)
    val notify = act.getSystemService(android.app.NotificationManager::class.java).areNotificationsEnabled()
    val exempt = act.getSystemService(android.os.PowerManager::class.java).isIgnoringBatteryOptimizations(act.packageName)
    val app = Uri.parse("package:${act.packageName}")
    return listOf(
        Check(s.level >= 99, if (s.level >= 99) "Battery is full" else "Battery is at ${s.level}%. Charge to 100% for a ranked score"),
        Check(!s.plugged, if (s.plugged) "Unplug the charger" else "Charger is unplugged"),
        Check(!s.saver, if (s.saver) "Turn off Power saving" else "Power saving is off", Intent(Settings.ACTION_BATTERY_SAVER_SETTINGS)),
        Check(s.batC < 35, "Battery is at ${s.batC} °C" + if (s.batC < 35) "" else ". Let it cool below 35 °C"),
        Check(notify, if (notify) "Notifications are on" else "Allow notifications to get your score after restart", Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, act.packageName)),
        Check(exempt, if (exempt) "Background battery use is unrestricted" else "Set battery use to Unrestricted, so One UI doesn't put the app to sleep", Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, app)),
    )
}

@Composable private fun Home(act: MainActivity, store: Store, go: (Screen) -> Unit) {
    var mode by remember { mutableStateOf(Mode.DRAIN) }
    var list by remember { mutableStateOf<List<Pair<RunData, Summary>>?>(null) }
    var broken by remember { mutableStateOf<RunData?>(null) }
    var checks by remember { mutableStateOf(checks(act)) }
    var confirm by remember { mutableStateOf(false) }
    val config = remember { store.config }
    LaunchedEffect(Unit) {
        withContext(Dispatchers.IO) { store.finishAfterBoot(); broken = store.interrupted(); list = store.all().map { it to store.summary(it) } }
        while (true) { delay(2000); checks = checks(act) }
    }
    Page("Flatline") {
        val gb = remember { Probe.storageGb(act) }
        Note("${Devices.find(Build.MODEL)?.name ?: Build.MODEL} · $gb GB" + if (Devices.isTarget(Build.MODEL, gb)) " · reference phone" else "")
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
                Row(Modifier.fillMaxWidth().selectable(m == mode, role = Role.RadioButton) { mode = m }.padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                    RadioButton(m == mode, null); Column(Modifier.padding(start = 12.dp)) { Text(m.label, color = Ink, fontWeight = FontWeight.Medium); Note(m.blurb) }
                }
            }
        }
        if (mode == Mode.DRAIN) Panel {
            Text("Before you start", color = Ink, fontWeight = FontWeight.SemiBold)
            checks.forEach { c ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(if (c.ok) "✓" else "!", color = if (c.ok) Good else Amber, fontWeight = FontWeight.Bold, modifier = Modifier.width(22.dp))
                    Text(c.text, color = if (c.ok) Dim else Ink, fontSize = 14.sp, modifier = Modifier.weight(1f))
                    if (!c.ok && c.fix != null) TextButton({ runCatching { act.startActivity(c.fix) } }) { Text("Fix") }
                }
            }
            Note("Airplane mode keeps calls and syncing out of the result.")
        }
        if (!config.isStandard) Note("Custom settings are on, so the result will be unranked.")
        Button({ if (mode == Mode.DRAIN) confirm = true else act.begin(mode, config) }, Modifier.fillMaxWidth().height(54.dp)) { Text(if (mode == Mode.DRAIN) "Start drain test" else "Start ${mode.label.lowercase()}", fontSize = 16.sp) }
        Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween) { TextButton({ go(Screen.Custom) }) { Text("Settings") }; TextButton({ go(Screen.Phone) }) { Text("Phone info") }; TextButton({ go(Screen.Display) }) { Text("Display test") } }
        Heading("Results")
        if (list?.isEmpty() == true) Note("No results yet.")
        list?.filter { it.first.id != broken?.id }?.forEach { (r, s) ->
            Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(Card).clickable { go(Screen.Result(r.id)) }.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) { Text(r.mode.label, color = Ink); Note(DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(Date(r.wall)) + if (s.caveats.isEmpty()) "" else " · unranked") }
                Text(s.score?.toString() ?: "No score", color = if (s.score != null) Ink else Dim, fontSize = if (s.score != null) 22.sp else 14.sp, fontWeight = FontWeight.SemiBold)
            }
        }
    }
    if (confirm) AlertDialog({ confirm = false }, { Button({ confirm = false; act.begin(Mode.DRAIN, config) }) { Text("Start drain test") } }, dismissButton = { TextButton({ confirm = false }) { Text("Cancel") } },
        title = { Text("This will empty the battery") },
        text = { Text("The phone will get hot and switch itself off. Save your work, put it on a hard, open surface away from anything flammable, and stay nearby. The test pauses if the battery reaches ${RunService.PAUSE_C.toInt()} °C.\n\nAfterwards, charge it, turn it on and unlock it. Your score arrives as a notification.\n\nFull drains wear the battery a little each time.") })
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
        Column(Modifier.safeDrawingPadding().padding(start = (12 + dx).dp, top = (12 + dy).dp).clip(RoundedCornerShape(14.dp)).background(Color(0xCC101010)).padding(16.dp).width(250.dp), Arrangement.spacedBy(6.dp)) {
            val s = l.sample; val min = (now - l.startedEl) / 60000.0
            Text("${s.level}%", color = Ink, fontSize = 56.sp, fontWeight = FontWeight.Bold, lineHeight = 58.sp)
            Text(if (s.cooling) "Paused to cool down" else l.phase?.label ?: "Starting", color = Amber, fontSize = 15.sp)
            Pair2("Running for", hm(min)); Pair2("Loop", if (l.mode == Mode.STRESS) "${l.loop} of ${RunService.STRESS_LOOPS}" else "${l.loop}")
            Pair2("Battery", "${s.batC} °C"); Pair2("Power", if (s.ma > 0) "%.1f W".format(s.mv * s.ma / 1e6) else "Not reported")
            if (l.loopScores.size > 1) Pair2("Speed vs first loop", "${(l.loopScores.last() / l.loopScores.first() * 100).roundToInt()}%")
            if (s.plugged) Text("Unplug the charger: this run is now unranked", color = Amber, fontSize = 13.sp)
            OutlinedButton({ ask = true }) { Text("Stop test") }
        }
    }
    if (ask) AlertDialog({ ask = false }, { Button({ ask = false; RunService.stop() }) { Text("Stop test") } }, dismissButton = { TextButton({ ask = false }) { Text("Keep running") } },
        title = { Text("Stop this test?") }, text = { Text(if (l.mode == Mode.DRAIN) "A drain test only gets a score if the battery runs out. What has been measured so far is kept." else "What has been measured so far is kept.") })
}

// ---------- results ----------
@Composable private fun ResultScreen(store: Store, id: String, back: () -> Unit) {
    var data by remember(id) { mutableStateOf<Pair<RunData, Summary>?>(null) }; var others by remember { mutableStateOf(emptyList<Pair<RunData, Summary>>()) }
    var version by remember { mutableIntStateOf(0) }; var base by remember { mutableStateOf(store.baseline()) }; var gone by remember { mutableStateOf(false) }
    LaunchedEffect(id, version) { withContext(Dispatchers.IO) { base = store.baseline(); data = store.load(id)?.let { it to store.summary(it) }; gone = data == null; others = store.all().filter { it.id != id && it.measures.isNotEmpty() }.map { it to store.summary(it) } } }
    val d = data; if (d == null) { Page("Result", back) { if (gone) Note("This result could not be read.") }; return }
    val (r, s) = d; val ctx = LocalContext.current
    var cmp by remember { mutableStateOf<Pair<RunData, Summary>?>(null) }; var pick by remember { mutableStateOf(false) }; var table by remember { mutableStateOf(false) }; var del by remember { mutableStateOf(false) }
    val saveCsv = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/csv")) { u -> u?.let { ctx.contentResolver.openOutputStream(it)?.use { o -> o.write(store.csv(r).toByteArray()) } } }
    val saveJson = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { u -> u?.let { ctx.contentResolver.openOutputStream(it)?.use { o -> o.write(store.json(r, s).toByteArray()) } } }
    Page(r.mode.label, back) {
        Note("${device(r)} · ${r.header.optInt("storageGb")} GB · Android ${r.header.optString("android")}")
        Panel {
            Text(s.score?.let { "%,d".format(it) } ?: "No overall score", color = Ink, fontSize = if (s.score != null) 60.sp else 26.sp, fontWeight = FontWeight.Bold)
            Note(s.outcome.label + if (r.mode == Mode.DRAIN && s.score == null) ". A drain test is scored when the battery runs out." else "")
            if (s.caveats.isNotEmpty()) Text("Unranked: " + s.caveats.joinToString(". "), color = Amber, fontSize = 14.sp)
            HorizontalDivider(color = Line)
            Pair2("Performance", s.performance?.let { "%,d".format(it) } ?: "–")
            if (r.mode == Mode.DRAIN) Pair2("Endurance", s.endurance?.let { "%,d".format(it) } ?: "–")
            Pair2("Stability", s.stability?.let { "%.0f%%".format(it * 100) } ?: "Needs 3 loops")
            if (!base.measured) Note("Scores use estimated reference values, because no S26 Ultra has been measured yet. Compare runs with each other, not with 1,000.")
            else Note("1,000 = ${base.name}")
        }
        Panel {
            Pair2("Time under load", hm(s.runtimeMin)); Pair2("Battery", "${s.firstLevel}% to ${s.lastLevel}%"); Pair2("Loops", "${s.loops}")
            Pair2("Energy used", if (s.energyWh > 0) "%.1f Wh".format(s.energyWh) else "Not reported"); Pair2("Hottest battery", "%.1f °C".format(s.peakBatC))
            if (s.coolingMin > 0) Pair2("Paused to cool down", hm(s.coolingMin))
        }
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
        Heading("Scores by part"); Panel { s.groups.forEach { (g, v) -> Pair2(g, "%,d".format(v)) } }
        Row(verticalAlignment = Alignment.CenterVertically) { Box(Modifier.weight(1f)) { Heading("Averages") }; if (others.isNotEmpty()) TextButton({ pick = true }) { Text(if (cmp == null) "Compare" else "Change") } }
        cmp?.let { Note("Compared with ${device(it.first)}, ${DateFormat.getDateInstance(DateFormat.MEDIUM).format(Date(it.first.wall))}. Positive is better.") }
        Panel { Metric.entries.forEach { m -> s.means[m]?.let { v ->
            val delta = cmp?.second?.means?.get(m)?.let { o -> "  %+.0f%%".format((Scoring.ratio(m, v, o) - 1) * 100) } ?: ""
            Pair2(m.label, "${num(v)} ${m.unit}$delta") } } }
        TextButton({ table = !table }) { Text(if (table) "Hide every loop" else "Show every loop") }
        if (table) Panel { r.measures.groupBy { it.loop }.forEach { (loop, ms) -> Text("Loop $loop, minute ${mins(ms.last().el).roundToInt()}", color = Ink, fontSize = 14.sp, fontWeight = FontWeight.SemiBold); ms.forEach { Pair2(it.metric.label, "${num(it.value)} ${it.metric.unit}") } } }
        Heading("Use this result")
        val mine = Scoring.baselineFrom(r, s, "${device(r)}, ${DateFormat.getDateInstance(DateFormat.MEDIUM).format(Date(r.wall))}")
        if (mine != null) OutlinedButton({ store.setBaseline(mine); version++ }, Modifier.fillMaxWidth()) { Text("Make this run the 1,000-point reference") }
        if (base.measured) TextButton({ store.setBaseline(null); version++ }) { Text("Go back to estimated reference") }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) { OutlinedButton({ saveCsv.launch("$id.csv") }) { Text("Save CSV") }; OutlinedButton({ saveJson.launch("$id.json") }) { Text("Save JSON") } }
        TextButton({ del = true }) { Text("Delete result") }
    }
    if (pick) AlertDialog({ pick = false }, { TextButton({ pick = false }) { Text("Close") } }, title = { Text("Compare with") }, text = { Column(Modifier.verticalScroll(rememberScrollState())) { others.forEach { o ->
        Text("${o.first.mode.label}, ${DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(Date(o.first.wall))}", Modifier.fillMaxWidth().clickable { cmp = o; pick = false }.padding(vertical = 14.dp)) } } })
    if (del) AlertDialog({ del = false }, { Button({ store.delete(id); back() }) { Text("Delete result") } }, dismissButton = { TextButton({ del = false }) { Text("Cancel") } }, title = { Text("Delete this result?") }, text = { Text("Its log and charts can't be recovered.") })
}

/** One series, one axis. Touch or drag to read a value. */
@Composable private fun Chart(title: String, unit: String, pts: List<Pair<Double, Double>>, min: Double? = null, max: Double? = null) {
    var at by remember(pts) { mutableStateOf<Int?>(null) }
    val lo0 = pts.minOf { it.second }; val hi0 = pts.maxOf { it.second }; val pad = maxOf((hi0 - lo0) * .1, hi0 * .01, .1)
    val lo = min ?: (lo0 - pad); val hi = max ?: (hi0 + pad); val x0 = pts.first().first; val x1 = maxOf(pts.last().first, x0 + .01)
    fun near(px: Float, w: Int): Int { val x = x0 + (x1 - x0) * (px / w).coerceIn(0f, 1f); return pts.indices.minBy { kotlin.math.abs(pts[it].first - x) } }
    Panel {
        Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween) { Text(title, color = Ink, fontSize = 15.sp, fontWeight = FontWeight.Medium); at?.let { Text("${num(pts[it].second)} $unit at ${hm(pts[it].first)}", color = Ink, fontSize = 13.sp) } }
        Row {
            Column(Modifier.height(130.dp).width(52.dp), Arrangement.SpaceBetween) { Text(num(hi), color = Dim, fontSize = 11.sp); Text(num(lo), color = Dim, fontSize = 11.sp) }
            Canvas(Modifier.weight(1f).height(130.dp).semantics { contentDescription = "$title from ${num(pts.first().second)} to ${num(pts.last().second)} $unit" }
                .pointerInput(pts) { detectTapGestures { at = near(it.x, size.width) } }.pointerInput(pts) { detectHorizontalDragGestures { c, _ -> at = near(c.position.x, size.width) } }) {
                fun p(i: Int) = Offset(((pts[i].first - x0) / (x1 - x0) * size.width).toFloat(), ((1 - (pts[i].second - lo) / (hi - lo)) * size.height).toFloat())
                for (k in 0..2) drawLine(Line, Offset(0f, size.height * k / 2), Offset(size.width, size.height * k / 2), 1f)
                drawPath(Path().apply { pts.indices.forEach { i -> val o = p(i); if (i == 0) moveTo(o.x, o.y) else lineTo(o.x, o.y) } }, Series, style = Stroke(2.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
                at?.let { val o = p(it); drawLine(Dim, Offset(o.x, 0f), Offset(o.x, size.height), 1.dp.toPx()); drawCircle(Card, 6.dp.toPx(), o); drawCircle(Series, 4.dp.toPx(), o) }
            }
        }
        Row(Modifier.fillMaxWidth().padding(start = 52.dp), Arrangement.SpaceBetween) { Text(hm(x0), color = Dim, fontSize = 11.sp); Text(hm(x1), color = Dim, fontSize = 11.sp) }
    }
}

// ---------- settings, info, display ----------
@Composable private fun CustomScreen(store: Store, back: () -> Unit) {
    var c by remember { mutableStateOf(store.config) }; var auto by remember { mutableStateOf(store.prefs.getBoolean("automation", false)) }
    fun set(n: Config) { c = n; store.config = n }
    Page("Settings", back) {
        Note(if (c.isStandard) "Standard settings. Results are ranked." else "Custom settings. Results are saved but unranked.")
        Choice("Seconds per test", listOf(5, 10, 20, 40, 60), c.phaseSec) { set(c.copy(phaseSec = it)) }
        Choice("3D scene height", listOf(720, 1080, 1440, 2160), c.renderHeight) { set(c.copy(renderHeight = it)) }
        Choice("Screen brightness %", listOf(1, 25, 50, 75, 100), c.brightnessPct) { set(c.copy(brightnessPct = it)) }
        Choice("CPU threads (0 = all cores)", listOf(0, 1, 2, 4, 8, 16), c.threads) { set(c.copy(threads = it)) }
        Heading("Tests")
        Panel { Phase.entries.forEach { p -> Toggle(p.label, p in c.phases) { on -> val n = if (on) c.phases + p else c.phases - p; if (n.isNotEmpty()) set(c.copy(phases = n)) } } }
        if (!c.isStandard) OutlinedButton({ set(Config()) }) { Text("Restore standard settings") }
        Heading("Automation")
        Panel { Toggle("Allow adb automation", auto) { auto = it; store.prefs.edit().putBoolean("automation", it).apply() }; Note("Lets a connected computer, or another app on this phone, start tests. Leave it off when you don't need it.") }
    }
}
@Composable private fun Toggle(label: String, on: Boolean, set: (Boolean) -> Unit) = Row(Modifier.fillMaxWidth().toggleable(on, role = Role.Switch, onValueChange = set).padding(vertical = 4.dp), Arrangement.SpaceBetween, Alignment.CenterVertically) { Text(label, color = Ink); Switch(on, null) }
@Composable private fun Choice(label: String, options: List<Int>, value: Int, set: (Int) -> Unit) = Column { Text(label, color = Ink, fontSize = 15.sp); Row(Modifier.horizontalScroll(rememberScrollState()), Arrangement.spacedBy(8.dp)) { options.forEach { FilterChip(it == value, { set(it) }, { Text("$it") }) } } }

@Composable private fun PhoneScreen(back: () -> Unit) {
    val ctx = LocalContext.current; val probe = remember { Probe(ctx) }; var s by remember { mutableStateOf(probe.sample(0, true, false)) }
    LaunchedEffect(Unit) { while (true) { delay(1500); s = probe.sample(0, true, false) } }
    val mem = remember { android.app.ActivityManager.MemoryInfo().also { ctx.getSystemService(android.app.ActivityManager::class.java).getMemoryInfo(it) } }
    val dev = remember { Devices.find(Build.MODEL) }; val dm = ctx.resources.displayMetrics
    Page("Phone info", back) {
        Panel { Pair2("Phone", dev?.name ?: "${Build.MANUFACTURER} ${Build.MODEL}"); Pair2("Model", Build.MODEL); Pair2("Chip", if (Build.VERSION.SDK_INT >= 31) "${Build.SOC_MANUFACTURER} ${Build.SOC_MODEL}" else Build.HARDWARE)
            Pair2("CPU cores", "${Runtime.getRuntime().availableProcessors()}"); if (Gpu.info.isNotEmpty()) Pair2("GPU", Gpu.info); Pair2("Memory", "%.1f GB".format(mem.totalMem / 1e9)); Pair2("Storage", "${Probe.storageGb(ctx)} GB")
            Pair2("Screen now", "${dm.widthPixels} × ${dm.heightPixels}, ${ctx.display.refreshRate.roundToInt()} Hz"); Pair2("Android", "${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})"); dev?.let { Pair2("Rated battery", "${it.batteryMah} mAh") } }
        Heading("Right now"); Panel { Pair2("Battery", "${s.level}%"); Pair2("Temperature", "${s.batC} °C"); Pair2("Voltage", "%.2f V".format(s.mv / 1000.0)); Pair2("Current", "%.0f mA".format(s.ma)); Pair2("Fastest core", if (s.mhz > 0) "${s.mhz} MHz" else "Not reported"); Pair2("Heat status", "${s.thermal} of 6") }
    }
}

@Composable private fun DisplayTest(back: () -> Unit) {
    val colors = listOf(Color.Red, Color.Green, Color.Blue, Color.White, Color.Black); var i by remember { mutableIntStateOf(0) }; var touches by remember { mutableStateOf(emptyList<Offset>()) }; var most by remember { mutableIntStateOf(0) }
    BackHandler(onBack = back)
    val touchPage = i == colors.size
    Box(Modifier.fillMaxSize().background(if (touchPage) Bg else colors[i]).pointerInput(touchPage) {
        if (!touchPage) detectTapGestures { i++ } else awaitEachGesture { do { val e = awaitPointerEvent(); touches = e.changes.filter { it.pressed }.map { it.position }; most = maxOf(most, touches.size) } while (touches.isNotEmpty()) }
    }) {
        if (touchPage) { Canvas(Modifier.fillMaxSize()) { touches.forEach { drawCircle(Amber, 36.dp.toPx(), it, style = Stroke(3.dp.toPx())) } }; Text("Put all your fingers on the screen. Most at once: $most", color = Ink, modifier = Modifier.safeDrawingPadding().padding(24.dp)) }
        else if (i == 0) Text("Look for stuck or dead pixels. Tap for the next color.", color = Color.White, modifier = Modifier.safeDrawingPadding().padding(24.dp))
        if (touchPage) TextButton(back, Modifier.align(Alignment.BottomCenter).safeDrawingPadding().padding(24.dp)) { Text("Done") }
    }
}
