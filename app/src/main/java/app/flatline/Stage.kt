package app.flatline

import android.annotation.SuppressLint
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.view.Surface
import android.view.SurfaceHolder
import android.view.SurfaceView
import android.webkit.JavascriptInterface
import android.webkit.WebView
import android.webkit.WebViewClient
import java.util.concurrent.TimeUnit

/** What some tests need on screen: a surface for video and camera, or a web page. The interface shows the one for the current phase. */
object Stage {
    enum class Prop { NONE, VIDEO, WEB }
    fun propFor(p: Phase?) = when (p) { Phase.PLAYBACK, Phase.CAMERA -> Prop.VIDEO; Phase.WEB, Phase.BROWSE, Phase.LIGHT, Phase.IDLE -> Prop.WEB; else -> Prop.NONE }

    @Volatile var video: Surface? = null
    @Volatile var web: BenchWeb? = null

    /** Waits for the view to appear. Null when the app is not on screen, allowing a moment for the screen to open at the start of a run. */
    fun <T> await(stop: () -> Boolean, get: () -> T?): T? {
        repeat(300) { i -> get()?.let { return it }; if (stop() || (i > 60 && Gpu.view == null)) return null; Thread.sleep(50) }
        return null
    }
}

class VideoView(ctx: Context) : SurfaceView(ctx), SurfaceHolder.Callback {
    init { setZOrderMediaOverlay(true); holder.setFixedSize(Video.W, Video.H); holder.addCallback(this) }
    override fun surfaceCreated(h: SurfaceHolder) = Unit
    override fun surfaceChanged(h: SurfaceHolder, f: Int, w: Int, hh: Int) { if (w == Video.W) Stage.video = h.surface }
    override fun surfaceDestroyed(h: SurfaceHolder) { Stage.video = null; Video.awaitRelease(); Camera.awaitRelease() }
}

/** A browser that only ever shows the test page inside the app. It cannot reach the network. */
@SuppressLint("SetJavaScriptEnabled", "ViewConstructor")
class BenchWeb(ctx: Context) : WebView(ctx) {
    private val main = Handler(Looper.getMainLooper()); private val results = java.util.concurrent.LinkedBlockingQueue<Pair<Int, Double>>(); private var run = 0
    init {
        settings.javaScriptEnabled = true; settings.blockNetworkLoads = true; settings.allowContentAccess = false
        webViewClient = object : WebViewClient() {
            override fun onPageFinished(v: WebView?, url: String?) { Stage.web = this@BenchWeb }
            override fun shouldOverrideUrlLoading(v: WebView?, r: android.webkit.WebResourceRequest?) = true
            override fun onRenderProcessGone(v: WebView?, d: android.webkit.RenderProcessGoneDetail?): Boolean { Stage.web = null; return true } // don't let a killed renderer end the run
        }
        addJavascriptInterface(object { @JavascriptInterface fun done(id: Int, v: Double) { results.offer(id to v) } }, "Host")
        setOnTouchListener { _, _ -> true }
        loadUrl("file:///android_asset/web/bench.html")
    }

    /** Shows a page and leaves it there. */
    fun still() { val id = ++run; main.post { runCatching { evaluateJavascript("still($id)", null) } } }

    /** Runs "bench" or "browse" and waits for its result, off the main thread. */
    fun measure(what: String, ms: Int, stop: () -> Boolean): Double? {
        val id = ++run; results.clear(); main.post { runCatching { evaluateJavascript("$what($id,$ms)", null) } }
        val end = System.nanoTime() + (ms + 10_000) * 1_000_000L
        while (System.nanoTime() < end && !stop() && Stage.web === this) results.poll(100, TimeUnit.MILLISECONDS)?.let { if (it.first == id) return it.second.takeIf { v -> v > 0 } }
        main.post { runCatching { evaluateJavascript("halt()", null) } }
        return null
    }
}
