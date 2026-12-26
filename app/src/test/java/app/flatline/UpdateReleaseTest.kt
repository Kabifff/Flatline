package app.flatline

import java.io.File
import org.junit.Assert.*
import org.junit.Test

class UpdateReleaseTest {
    private val digest = "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad"
    private val json = """{"tag_name":"v0.10.0","prerelease":false,"draft":false,
        "assets":[{"name":"SHA256SUMS.txt"},{"name":"Flatline.apk","size":3,"digest":"sha256:$digest"}]}"""

    @Test fun onlyUpgradesWithNumericVersionComparison() {
        val release = UpdateRelease.parse(json, "0.9.99")!!
        assertEquals("https://github.com/Kabifff/Flatline/releases/download/v0.10.0/Flatline.apk", release.url)
        assertNull(UpdateRelease.parse(json, "0.10.0"))
        assertNull(UpdateRelease.parse(json, "0.10.1"))
        assertNull(UpdateRelease.parse(json, "1.0.0"))
    }

    @Test fun rejectUnsafeOrIncompleteMetadata() {
        for (bad in listOf(json.replace("false", "true"), json.replace("v0.10.0", "v0.10.0-beta"),
            json.replace("v0.10.0", "../test"), json.replace("Flatline.apk", "other.apk"),
            json.replace(digest, "wrong"), json.replace(":3,", ":999999999,"))) {
            assertThrows(Exception::class.java) { UpdateRelease.parse(bad, "0.3.0") }
        }
    }

    @Test fun verifyBytesBeforeInstalling() {
        val apk = File.createTempFile("flatline", ".apk")
        try {
            val release = UpdateRelease.parse(json, "0.3.0")!!
            apk.writeText("abc")
            release.verify(apk)
            apk.writeText("ab")
            assertThrows(IllegalArgumentException::class.java) { release.verify(apk) }
            apk.writeText("abd")
            assertThrows(IllegalArgumentException::class.java) { release.verify(apk) }
        } finally { apk.delete() }
    }
}
