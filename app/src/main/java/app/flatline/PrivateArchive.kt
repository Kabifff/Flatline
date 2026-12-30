package app.flatline

import java.io.*
import java.security.SecureRandom
import javax.crypto.*
import javax.crypto.spec.*

/** Versioned, authenticated snapshots. Authenticate the entire ZIP before passing any bytes to restore. */
internal object PrivateArchive {
    private const val MAX = 8 * 1024 * 1024
    private val magic = "FLATZIP1".toByteArray()
    private val random = SecureRandom()

    private fun cipher(mode:Int, password:String, salt:ByteArray, iv:ByteArray): Cipher {
        val spec = PBEKeySpec(password.toCharArray(),salt,600000,256)
        val key = try { SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded }
            finally { spec.clearPassword() }
        return try {
            Cipher.getInstance("AES/GCM/NoPadding").apply {
                init(mode,SecretKeySpec(key,"AES"),GCMParameterSpec(128,iv))
                updateAAD(magic)
            }
        } finally { key.fill(0) }
    }

    private class Limited: ByteArrayOutputStream() {
        override fun write(b: Int) { require(count < MAX); super.write(b) }
        override fun write(b: ByteArray, off: Int, len: Int) {
            require(len <= MAX-count)
            super.write(b,off,len)
        }
        fun finish(c: Cipher): ByteArray = try { c.doFinal(buf,0,count) } finally { buf.fill(0) }
    }

    fun seal(password:String, write:(OutputStream)->Unit):ByteArray {
        require(password.length>=12)
        val salt=ByteArray(16).also(random::nextBytes)
        val iv=ByteArray(12).also(random::nextBytes)
        val plain=Limited()
        write(plain)
        require(plain.size() <= MAX-16)
        val payload=plain.finish(cipher(Cipher.ENCRYPT_MODE,password,salt,iv))
        return magic + salt + iv + payload
    }

    fun open(password:String,input:InputStream):InputStream {
        val stream=DataInputStream(input)
        fun bytes(size:Int)=ByteArray(size).also { stream.readFully(it) }
        require(bytes(magic.size).contentEquals(magic))
        val salt=bytes(16)
        val iv=bytes(12)
        val payload=Limited()
        stream.copyTo(payload)
        return payload.finish(cipher(Cipher.DECRYPT_MODE,password,salt,iv)).inputStream()
    }
}
