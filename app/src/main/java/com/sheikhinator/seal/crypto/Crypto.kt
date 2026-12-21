package com.sheikhinator.seal.crypto

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import java.io.File
import java.io.InputStream
import java.io.RandomAccessFile
import java.security.KeyStore
import java.security.MessageDigest
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

/**
 * Keys.
 * - A random 256-bit data key encrypts every file (AES-256-GCM).
 * - That data key is stored only wrapped by a non-exportable Android Keystore key.
 * - The PIN is never stored: only a salted PBKDF2-SHA256 hash of it.
 */
object Keys {
    private const val WRAP_ALIAS = "seal_wrap_key_v1"
    private val rnd = SecureRandom()

    private fun wrapKey(): SecretKey {
        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (ks.getKey(WRAP_ALIAS, null) as? SecretKey)?.let { return it }
        val kg = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        kg.init(
            KeyGenParameterSpec.Builder(
                WRAP_ALIAS,
                KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
            )
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build()
        )
        return kg.generateKey()
    }

    /** Loads the data key, creating it on first run. */
    fun dataKey(ctx: Context): SecretKey {
        val f = File(ctx.filesDir, "vault/key.bin")
        f.parentFile?.mkdirs()
        if (f.exists()) {
            val all = f.readBytes()
            val iv = all.copyOfRange(0, 12)
            val c = Cipher.getInstance("AES/GCM/NoPadding")
            c.init(Cipher.DECRYPT_MODE, wrapKey(), GCMParameterSpec(128, iv))
            val raw = c.doFinal(all.copyOfRange(12, all.size))
            return SecretKeySpec(raw, "AES")
        }
        val raw = ByteArray(32).also { rnd.nextBytes(it) }
        val c = Cipher.getInstance("AES/GCM/NoPadding")
        c.init(Cipher.ENCRYPT_MODE, wrapKey())
        val out = c.iv + c.doFinal(raw)
        val tmp = File(f.parentFile, "key.tmp")
        tmp.writeBytes(out)
        tmp.renameTo(f)
        return SecretKeySpec(raw, "AES")
    }

    fun newSalt(): ByteArray = ByteArray(16).also { rnd.nextBytes(it) }

    fun hashPin(pin: String, salt: ByteArray): ByteArray {
        val spec = PBEKeySpec(pin.toCharArray(), salt, 150_000, 256)
        return SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded
    }

    fun same(a: ByteArray, b: ByteArray) = MessageDigest.isEqual(a, b)

    fun randomId(): String {
        val b = ByteArray(12).also { rnd.nextBytes(it) }
        return b.joinToString("") { "%02x".format(it) }
    }
}

/**
 * File format: 16-byte header (magic, chunk size, plain length), then chunks.
 * Each chunk = 12-byte random nonce + AES-GCM ciphertext + 16-byte tag.
 * The file id and chunk number are bound in as associated data, so chunks
 * can't be swapped or moved between files. Chunks allow seeking in videos.
 */
object Chunked {
    const val MAGIC = 0x5345414C // "SEAL"
    const val CHUNK = 256 * 1024
    private const val HEADER = 16
    private const val NONCE = 12
    private const val TAG = 16
    private val rnd = SecureRandom()

    private fun aad(id: String, i: Long) = "$id:$i".toByteArray()

    fun encrypt(input: InputStream, out: File, key: SecretKey, id: String, onBytes: (Long) -> Unit = {}, digest: MessageDigest? = null): Long {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        val buf = ByteArray(CHUNK)
        val nonce = ByteArray(NONCE)
        var total = 0L
        var index = 0L
        RandomAccessFile(out, "rw").use { raf ->
            raf.setLength(0)
            raf.writeInt(MAGIC); raf.writeInt(CHUNK); raf.writeLong(0L)
            while (true) {
                var n = 0
                while (n < CHUNK) {
                    val r = input.read(buf, n, CHUNK - n)
                    if (r < 0) break
                    n += r
                }
                if (n == 0) break
                digest?.update(buf, 0, n)
                rnd.nextBytes(nonce)
                cipher.init(Cipher.ENCRYPT_MODE, key, GCMParameterSpec(128, nonce))
                cipher.updateAAD(aad(id, index))
                val ct = cipher.doFinal(buf, 0, n)
                raf.write(nonce); raf.write(ct)
                total += n; index++
                onBytes(total)
                if (n < CHUNK) break
            }
            raf.seek(8); raf.writeLong(total)
        }
        java.util.Arrays.fill(buf, 0)
        return total
    }

    fun encryptBytes(data: ByteArray, out: File, key: SecretKey, id: String) =
        encrypt(data.inputStream(), out, key, id)

    class Reader(file: File, private val key: SecretKey, private val id: String) : AutoCloseable {
        private val raf = RandomAccessFile(file, "r")
        val length: Long
        private val chunk: Int
        private val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        private var cachedIndex = -1L
        private var cached = ByteArray(0)

        init {
            require(raf.readInt() == MAGIC) { "Not a Seal file" }
            chunk = raf.readInt()
            length = raf.readLong()
        }

        private fun load(i: Long): ByteArray {
            if (i == cachedIndex) return cached
            val plainLen = minOf(chunk.toLong(), length - i * chunk).toInt()
            val stored = NONCE + plainLen + TAG
            raf.seek(HEADER + i * (NONCE + chunk + TAG))
            val block = ByteArray(stored)
            raf.readFully(block)
            cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, block, 0, NONCE))
            cipher.updateAAD(aad(id, i))
            cached = cipher.doFinal(block, NONCE, stored - NONCE)
            cachedIndex = i
            return cached
        }

        fun readAt(pos: Long, dst: ByteArray, off: Int, len: Int): Int {
            if (pos >= length || len <= 0) return -1
            val i = pos / chunk
            val inChunk = (pos - i * chunk).toInt()
            val plain = load(i)
            val n = minOf(len, plain.size - inChunk)
            System.arraycopy(plain, inChunk, dst, off, n)
            return n
        }

        fun readAll(): ByteArray {
            require(length < Int.MAX_VALUE)
            val out = ByteArray(length.toInt())
            var p = 0L
            while (p < length) {
                val n = readAt(p, out, p.toInt(), (length - p).toInt())
                if (n <= 0) break
                p += n
            }
            return out
        }

        /** Streams the whole plain file to [sink]. */
        fun copyTo(sink: java.io.OutputStream) {
            var p = 0L
            val buf = ByteArray(chunk)
            while (p < length) {
                val n = readAt(p, buf, 0, buf.size)
                if (n <= 0) break
                sink.write(buf, 0, n)
                p += n
            }
        }

        override fun close() = raf.close()
    }
}
