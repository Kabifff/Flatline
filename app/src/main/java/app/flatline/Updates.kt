package app.flatline

import android.app.Notification
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.Settings
import androidx.core.content.FileProvider
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.File
import java.net.URL
import javax.net.ssl.HttpsURLConnection

internal object Updates {
    const val AUTO = "automaticUpdates"
    const val OPEN = "app.flatline.UPDATES"
    private const val ID = 309
    private const val API = "https://api.github.com/repos/Kabifff/Flatline/releases/latest"
    private val lock = Mutex()
    private fun directory(ctx: Context) = File(ctx.cacheDir, "updates")
    private fun apk(ctx: Context, release: UpdateRelease) = File(directory(ctx), "Flatline-${release.version}.apk")
    fun enabled(ctx: Context) = Store(ctx).prefs.getBoolean(AUTO, false)
    fun cached(ctx: Context) = Store(ctx).prefs.getString("latestRelease", null)?.let {
        runCatching { UpdateRelease.parse(it, BuildConfig.VERSION_NAME) }.getOrNull()
    }
    fun ready(ctx: Context, release: UpdateRelease) = apk(ctx, release).isFile

    fun configure(ctx: Context, on: Boolean): Boolean {
        val scheduler = ctx.getSystemService(JobScheduler::class.java)
        val prefs = Store(ctx).prefs
        if (on) {
            val job = JobInfo.Builder(ID, ComponentName(ctx, UpdateJob::class.java))
                .setRequiredNetworkType(JobInfo.NETWORK_TYPE_UNMETERED)
                .setRequiresBatteryNotLow(true).setPersisted(true).setPeriodic(86_400_000L).build()
            if (runCatching { scheduler.schedule(job) }.getOrNull() != JobScheduler.RESULT_SUCCESS) return false
        }
        prefs.edit().putBoolean(AUTO, on).apply()
        if (!on) {
            scheduler.cancel(ID)
            ctx.getSystemService(NotificationManager::class.java).cancel(ID)
        }
        return true
    }

    private suspend fun guard() {
        currentCoroutineContext().ensureActive()
        check(RunService.live.value == null) { "Update paused during a benchmark" }
    }

    private suspend fun fetch(url: String, limit: Long, output: java.io.OutputStream) {
        guard()
        val connection = URL(url).openConnection() as HttpsURLConnection
        try {
            connection.connectTimeout = 15000
            connection.readTimeout = 20000
            connection.useCaches = false
            connection.setRequestProperty("User-Agent", "Flatline-Android")
            check(connection.responseCode == 200) { "GitHub returned ${connection.responseCode}" }
            connection.inputStream.use { input ->
                val buffer = ByteArray(65536)
                var total = 0L
                while (true) {
                    guard()
                    val n = input.read(buffer)
                    if (n < 0) break
                    total += n
                    check(total <= limit) { "Download too large" }
                    output.write(buffer, 0, n)
                }
            }
        } finally { connection.disconnect() }
    }

    suspend fun checkLatest(ctx: Context): UpdateRelease? = lock.withLock {
        val data = java.io.ByteArrayOutputStream()
        fetch(API, 1048576, data)
        guard()
        val json = data.toString("UTF-8")
        val release = UpdateRelease.parse(json, BuildConfig.VERSION_NAME)
        // Store only the fields needed to revalidate a cached APK.
        val metadata = release?.let {
            org.json.JSONObject().put("tag_name", "v${it.version}").put("draft", false).put("prerelease", false)
                .put("assets", org.json.JSONArray().put(org.json.JSONObject().put("name", "Flatline.apk")
                    .put("size", it.bytes).put("digest", "sha256:${it.sha256}"))).toString()
        }
        Store(ctx).prefs.edit().putString("latestRelease", metadata)
            .putLong("updateChecked", System.currentTimeMillis()).apply()
        release
    }

    @Suppress("DEPRECATION")
    private fun validate(ctx: Context, file: File, release: UpdateRelease) {
        release.verify(file)
        val pm = ctx.packageManager
        val candidate = requireNotNull(pm.getPackageArchiveInfo(file.path, PackageManager.GET_SIGNING_CERTIFICATES))
        val installed = pm.getPackageInfo(ctx.packageName, PackageManager.GET_SIGNING_CERTIFICATES)
        require(candidate.packageName == ctx.packageName && candidate.versionName == release.version &&
            candidate.longVersionCode > installed.longVersionCode) { "Wrong package or version" }
        val signers = requireNotNull(candidate.signingInfo).apkContentsSigners
        require(signers.isNotEmpty() && signers.toSet() == requireNotNull(installed.signingInfo).apkContentsSigners.toSet()) {
            "The update was signed with a different key"
        }
    }

    suspend fun prepare(ctx: Context, release: UpdateRelease): File = lock.withLock {
        guard()
        val target = apk(ctx, release)
        val dir = directory(ctx).apply { mkdirs() }
        if (target.exists()) {
            try { validate(ctx, target, release); return@withLock target }
            catch (e: Exception) { target.delete(); throw e }
        }
        val temp = File.createTempFile("incoming", ".apk", dir)
        try {
            temp.outputStream().buffered().use { fetch(release.url, release.bytes, it) }
            guard()
            validate(ctx, temp, release)
            guard()
            check(temp.renameTo(target))
            dir.listFiles()?.filter { it != target }?.forEach { it.delete() }
            target
        } finally { temp.delete() }
    }

    fun install(ctx: Context, file: File) {
        check(RunService.live.value == null)
        if (!ctx.packageManager.canRequestPackageInstalls()) {
            ctx.startActivity(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${ctx.packageName}")))
            return
        }
        val uri = FileProvider.getUriForFile(ctx, "${ctx.packageName}.files", file)
        ctx.startActivity(Intent(Intent.ACTION_VIEW).setDataAndType(uri, "application/vnd.android.package-archive")
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION))
    }

    fun notifyReady(ctx: Context, version: String) {
        val manager = ctx.getSystemService(NotificationManager::class.java)
        val prefs = Store(ctx).prefs
        if (!enabled(ctx) || !manager.areNotificationsEnabled() || prefs.getString("updateNotified", "") == version) return
        RunService.channel(ctx, "updates", "App updates", NotificationManager.IMPORTANCE_DEFAULT)
        val open = PendingIntent.getActivity(ctx, ID, Intent(ctx, MainActivity::class.java).setAction(OPEN), PendingIntent.FLAG_IMMUTABLE)
        manager.notify(ID, Notification.Builder(ctx, "updates").setSmallIcon(R.drawable.ic_stat)
            .setContentTitle("Flatline $version is ready").setContentText("Tap to review and install the verified update.")
            .setContentIntent(open).setAutoCancel(true).build())
        prefs.edit().putString("updateNotified", version).apply()
    }
}

class UpdateJob : JobService() {
    private var task: Job? = null
    override fun onStartJob(params: JobParameters): Boolean {
        if (!Updates.enabled(this)) return false
        task = CoroutineScope(Dispatchers.Main).launch {
            var retry = false
            try {
                val release = withContext(Dispatchers.IO) {
                    Updates.checkLatest(applicationContext)?.also { Updates.prepare(applicationContext, it) }
                }
                if (release != null) Updates.notifyReady(applicationContext, release.version)
            } catch (e: CancellationException) { throw e }
            catch (_: java.io.IOException) { retry = true }
            catch (_: IllegalStateException) { retry = true }
            catch (_: Exception) { /* Invalid release: leave it for the next daily check. */ }
            jobFinished(params, retry)
        }
        return true
    }

    override fun onStopJob(params: JobParameters): Boolean {
        task?.cancel()
        return Updates.enabled(this)
    }
}
