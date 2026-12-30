package app.flatline

import android.Manifest
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.mutableStateOf
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import org.json.JSONObject

class MainActivity : ComponentActivity() {
    val floating = mutableStateOf(false)
    override fun onPictureInPictureModeChanged(isInPictureInPictureMode:Boolean, newConfig:android.content.res.Configuration) {
        super.onPictureInPictureModeChanged(isInPictureInPictureMode, newConfig)
        floating.value=isInPictureInPictureMode
    }

    val openUpdates = mutableStateOf(false)
    val openRun = mutableStateOf<String?>(null)
    var surface: StressSurface? = null
        set(v) { field = v; if (resumed || v == null) Gpu.view = v }
    private var resumed = false
    private var pending: Pair<Mode, Config>? = null
    private val askCamera = registerForActivityResult(ActivityResultContracts.RequestPermission()) { ok -> pending?.let { (m, c) -> if (ok) launch(m, c) else cameraRefused.value = true }; pending = null }
    val cameraRefused = mutableStateOf(false)
    private var autoRun: Pair<Mode, Config>? = null
    private val askNotify = registerForActivityResult(ActivityResultContracts.RequestPermission()) {}

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(
            statusBarStyle = androidx.activity.SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
            navigationBarStyle = androidx.activity.SystemBarStyle.dark(android.graphics.Color.BLACK)
        )
        handle(intent)
        // Ask before a test, not during one: the dialog would cover the GPU tests.
        if (savedInstanceState == null && autoRun == null) requestNotifications()
        val prefs = Store(this).prefs
        themeMode = prefs.getString("theme","Neon") ?: "Neon"
        spanish = prefs.getBoolean("spanish", java.util.Locale.getDefault().language == "es")
        setContent { App(this) }
    }
    override fun onNewIntent(intent: Intent) { super.onNewIntent(intent); setIntent(intent); handle(intent) }

    private fun handle(i: Intent) {
        if (i.action == Updates.OPEN) openUpdates.value = true
        i.getStringExtra("open")?.takeIf { it.matches(Regex("run-[0-9]{1,16}")) }?.let { openRun.value = it }
        if (i.action == "app.flatline.STOP" && Store(this).prefs.getBoolean("automation",false)) {
            autoRun = null
            if (RunService.live.value != null) RunService.stop()
        }
        if (i.action == "app.flatline.RUN" && Store(this).prefs.getBoolean("automation", false)) {
            val mode = Mode.entries.find { it.name.equals(i.getStringExtra("mode"), true) } ?: Mode.QUICK
            val d = Config.standard(Profile.entries.find { it.name.equals(i.getStringExtra("profile"), true) } ?: Profile.TORTURE)
            autoRun = mode to Config.fromJson(JSONObject().put("profile", d.profile.name).put("phaseSec", i.getIntExtra("phaseSec", d.phaseSec)).put("renderHeight", i.getIntExtra("renderHeight", d.renderHeight))
                .put("pauseAt", i.getIntExtra("pauseAt", 50)).put("stopAt", i.getIntExtra("stopAt", 0)).put("repeats", i.getIntExtra("repeats", 20))
                .put("startC", if(mode==Mode.STRESS) i.getIntExtra("startC",0) else 0)
                .put("restSec", i.getIntExtra("restSec",60)).put("shuffle",i.getBooleanExtra("shuffle",false))
                .put("scene", i.getIntExtra("scene",0)).put("cap", i.getIntExtra("cap",60))
                .put("width", i.getIntExtra("width",0)).put("neon", i.getBooleanExtra("neon", false)).put("brightnessPct", i.getIntExtra("brightnessPct", d.brightnessPct)).put("threads", i.getIntExtra("threads", d.threads)).put("phases", i.getStringExtra("phases") ?: ""))
        }
        i.action = Intent.ACTION_MAIN // never repeat an automated start when the activity is recreated
    }

    fun begin(mode: Mode, config: Config) {
        if (Phase.CAMERA in config.phases && mode != Mode.RECHARGE && !Camera.allowed(this)) { pending = mode to config; askCamera.launch(Manifest.permission.CAMERA) } else launch(mode, config)
    }
    private fun launch(mode: Mode, config: Config) { RunService.finished.value = null; RunService.start(this, mode, config) }
    private fun requestNotifications() { if (Build.VERSION.SDK_INT >= 33) askNotify.launch(Manifest.permission.POST_NOTIFICATIONS) }

    /** The test owns the screen while it runs: always on, at a fixed brightness. */
    fun holdScreen(config: Config?) {
        val a = window.attributes; a.screenBrightness = config?.let { it.brightnessPct / 100f } ?: WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE; window.attributes = a
        if (config != null) window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON) else window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        // Hidden bars avoid stray taps and hours of static icons on an OLED screen.
        WindowCompat.getInsetsController(window, window.decorView).run {
            systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            if (config != null) hide(WindowInsetsCompat.Type.systemBars()) else show(WindowInsetsCompat.Type.systemBars())
        }
    }

    override fun onResume() {
        super.onResume(); resumed = true; surface?.onResume(); Gpu.view = surface
        autoRun?.let { (m, c) -> autoRun = null; if (RunService.live.value == null) { RunService.finished.value = null; RunService.start(this, m, c) } }
    }
    override fun onPause() { resumed = false; Gpu.view = null; surface?.onPause(); super.onPause() }
}
