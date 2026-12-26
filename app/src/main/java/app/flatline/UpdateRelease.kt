package app.flatline

import org.json.JSONObject
import java.io.File
import java.security.MessageDigest

internal data class UpdateRelease(val version: String, val bytes: Long, val sha256: String) {
    val url get() = "https://github.com/Kabifff/Flatline/releases/download/v$version/Flatline.apk"

    fun verify(file: File) {
        require(file.length() == bytes) { "Incomplete APK download" }
        val hash = MessageDigest.getInstance("SHA-256")
        file.inputStream().buffered().use { input ->
            val buffer = ByteArray(65536)
            while (true) {
                val n = input.read(buffer)
                if (n < 0) break
                hash.update(buffer, 0, n)
            }
        }
        require(hash.digest().joinToString("") { "%02x".format(it) } == sha256) { "APK checksum mismatch" }
    }

    companion object {
        private val stable = Regex("""(0|[1-9]\d*)\.(0|[1-9]\d*)\.(0|[1-9]\d*)""")
        fun parse(json: String, current: String): UpdateRelease? {
            val release = JSONObject(json)
            require(!release.getBoolean("draft") && !release.getBoolean("prerelease"))
            val tag = release.getString("tag_name")
            val version = tag.removePrefix("v")
            require(tag.startsWith("v") && stable.matches(version) && stable.matches(current))
            val installed = current.split('.').map { it.toInt() }
            val remote = version.split('.').map { it.toInt() }
            val diff = remote.indices.firstOrNull { remote[it] != installed[it] } ?: return null
            if (remote[diff] < installed[diff]) return null
            val assets = release.getJSONArray("assets")
            val apk = (0 until assets.length()).map { assets.getJSONObject(it) }.single { it.getString("name") == "Flatline.apk" }
            val size = apk.getLong("size")
            val digest = apk.getString("digest")
            require(size in 1L..134217728L && digest.matches(Regex("sha256:[0-9a-f]{64}")))
            return UpdateRelease(version, size, digest.substringAfter(':'))
        }
    }
}
