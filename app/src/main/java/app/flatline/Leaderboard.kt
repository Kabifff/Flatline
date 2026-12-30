package app.flatline

import android.os.Build
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.security.KeyPairGenerator
import java.security.KeyStore
import java.security.MessageDigest
import java.security.PrivateKey
import java.security.Signature
import java.security.spec.ECGenParameterSpec
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

/**
 * Talks to the server in /server, only when you ask it to. The phone's security chip signs each result, which lets the
 * server check that it came from this app on an unmodified phone. The server works out the score itself.
 */
object Leaderboard {
    data class Row(val model: String, val storageGb: Int, val results: Int, val median: Int, val best: Int, val runtimeMin: Double, val stability: Double)
    val url: String get() = BuildConfig.LEADERBOARD_URL
    val available get() = url.startsWith("https://")

    fun eligible(run: RunData, s: Summary) = !run.header.optBoolean("restored") && run.mode == Mode.DRAIN && s.outcome == Outcome.DRAINED && s.caveats.isEmpty() && s.score != null

    private fun sha(b: ByteArray) = MessageDigest.getInstance("SHA-256").digest(b)
    /** Everything that is sent, apart from the security chip's certificate. No name, serial number or GPS coordinates. Region is manually selected. */
    fun payload(run: RunData, s: Summary, publicSummary: Boolean = false, details: PublicDetails = PublicDetails()): JSONObject {
        val h = run.header; val t0 = run.samples.first().el; var next = 0L
        val samples = JSONArray(); run.samples.forEachIndexed { i, x -> val t = x.el - t0
            if (t >= next || i == run.samples.lastIndex) { samples.put(JSONArray().put(t / 1000).put(x.level).put((x.mv * x.ma / 1e6 * 100).toInt() / 100.0).put(x.batC)); next = t + 60_000 } }
        val m = JSONArray(); run.measures.forEach { m.put(JSONArray().put(it.loop).put(it.metric.key).put(it.value)) }
        return JSONObject().put("v", 1).put("scoreVersion", SCORE_VERSION).put("app", h.optString("app")).put("profile", run.profile.name)
            .put("run", sha((run.id + h.optString("build")).toByteArray()).joinToString("") { "%02x".format(it) }.take(32))
            .put("day", SimpleDateFormat("yyyy-MM-dd", Locale.US).apply { timeZone = TimeZone.getTimeZone("UTC") }.format(Date(run.wall)))
            .put("model", h.optString("model")).put("storageGb", h.optInt("storageGb")).put("android", h.optString("android")).put("build", h.optString("build"))
            .apply { if (publicSummary) put("publicSummary",true).put("soc",h.optString("soc").take(100)).put("ramMb",h.optInt("ramMb")) }
            .apply { if (publicSummary) {
                details.alias?.let { put("pilot",it) }
                details.region?.let { put("region",it) }
                if (details.hardware) {
                    put("maker",h.optString("maker").take(60))
                    if(s.energyWh>0 && s.runtimeMin>0) put("meanW",s.energyWh*60/s.runtimeMin)
                }
            } }
            .put("runtimeMin", s.runtimeMin).put("coolingMin", s.coolingMin).put("checks", s.checks).put("errors", s.errors).put("samples", samples).put("measures", m)
    }

    private fun http(path: String, body: JSONObject? = null): String {
        check(available) { "No leaderboard is set up in this build" }
        val c = URL(url + path).openConnection() as HttpURLConnection
        try {
            c.connectTimeout = 15_000; c.readTimeout = 30_000; c.setRequestProperty("User-Agent", "Flatline")
            if (body != null) { c.requestMethod = "POST"; c.doOutput = true; c.setRequestProperty("Content-Type", "application/json"); c.outputStream.use { it.write(body.toString().toByteArray()) } }
            val ok = c.responseCode in 200..299; val text = (if (ok) c.inputStream else c.errorStream)?.use { it.readBytes().decodeToString() }.orEmpty()
            if (!ok) throw IOException(runCatching { JSONObject(text).getString("error") }.getOrDefault("The server answered ${c.responseCode}"))
            return text
        } finally { c.disconnect() }
    }

    private const val ALIAS = "leaderboard"
    /** A single-use key whose certificate proves which app made it, on which model, and that the phone is locked. */
    private fun <T> withKey(challenge: ByteArray, use: (PrivateKey, List<ByteArray>) -> T): T {
        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        fun make(model: Boolean) = KeyPairGenerator.getInstance(KeyProperties.KEY_ALGORITHM_EC, "AndroidKeyStore").run {
            initialize(KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_SIGN).setAlgorithmParameterSpec(ECGenParameterSpec("secp256r1")).setDigests(KeyProperties.DIGEST_SHA256)
                .setAttestationChallenge(challenge).apply { if (model && Build.VERSION.SDK_INT >= 31) setDevicePropertiesAttestationIncluded(true) }.build()); generateKeyPair() }
        try {
            try { make(true) } catch (_: Exception) { make(false) } // some phones cannot attest their model; the server marks those
            return use(ks.getKey(ALIAS, null) as PrivateKey, ks.getCertificateChain(ALIAS).map { it.encoded })
        } finally { runCatching { ks.deleteEntry(ALIAS) } }
    }

    private fun b64(b: ByteArray) = Base64.encodeToString(b, Base64.NO_WRAP)
    /** Returns the score the server worked out. */
    fun submit(run: RunData, s: Summary, publicSummary: Boolean = false, details: PublicDetails = PublicDetails()): Int {
        check(eligible(run, s)) { "Only ranked drain results can be submitted" }
        if (publicSummary) check(JSONObject(http("/v1/community?profile=${run.profile.name}")).getInt("version")==SCORE_VERSION) { "Server does not support sharing yet" }
        val nonce = JSONObject(http("/v1/nonce", JSONObject())).getString("nonce"); val data = payload(run, s, publicSummary, details).toString().toByteArray()
        val body = withKey(sha(nonce.toByteArray())) { key, chain ->
            JSONObject().put("nonce", nonce).put("payload", b64(data)).put("signature", b64(Signature.getInstance("SHA256withECDSA").run { initSign(key); update(data); sign() })).put("chain", JSONArray(chain.map { b64(it) }))
        }
        return JSONObject(http("/v1/results", body)).getInt("score")
    }

    fun community(p: Profile): List<JSONObject> {
        val response = JSONObject(http("/v1/community?profile=${p.name}"))
        check(response.getInt("version") == SCORE_VERSION)
        val rows = response.getJSONArray("results")
        return List(rows.length()) { rows.getJSONObject(it) }
    }

    fun models(p: Profile): List<Row> {
        val a = JSONObject(http("/v1/models?profile=${p.name}")).getJSONArray("models")
        return List(a.length()) { a.getJSONObject(it).run { Row(getString("model"), getInt("storageGb"), getInt("results"), getInt("median"), getInt("best"), getDouble("runtimeMin"), getDouble("stability")) } }
    }
}
