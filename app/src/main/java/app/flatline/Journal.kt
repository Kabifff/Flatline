package app.flatline

import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.util.zip.CRC32

/**
 * Append-only run log. Every line is `crc32 json` and is fsynced, so when the phone loses power the
 * file is intact up to the last line, and a half-written last line is detected and dropped.
 */
class Journal(file: File) : AutoCloseable {
    private val out = FileOutputStream(file, true)

    init {
        // Isolate a line torn by an earlier crash so it cannot corrupt the next record.
        if (file.length() > 0) out.write('\n'.code)
    }

    @Synchronized fun write(o: JSONObject) {
        out.write((encode(o) + "\n").toByteArray())
        out.fd.sync()
    }

    @Synchronized override fun close() = out.close()

    companion object {
        fun encode(o: JSONObject): String { val s = o.toString(); return "${crc(s)} $s" }

        fun read(file: File): List<JSONObject> = file.readLines().mapNotNull(::decode)

        fun decode(line: String): JSONObject? {
            if (line.length < 10 || line[8] != ' ') return null
            val body = line.substring(9)
            if (crc(body) != line.substring(0, 8)) return null
            return runCatching { JSONObject(body) }.getOrNull()
        }

        private fun crc(s: String) = "%08x".format(CRC32().apply { update(s.toByteArray()) }.value)
    }
}
