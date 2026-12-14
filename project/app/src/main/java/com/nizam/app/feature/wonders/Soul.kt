package com.nizam.app.feature.wonders

import android.content.ContentValues
import android.content.Context
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import com.nizam.app.AppContainer
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.security.KeyStore
import java.security.SecureRandom
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

/**
 * Portable soul: everything that makes Atlas *Atlas* (its mind, memories, feelings, chats, wonders)
 * packed into one encrypted file he can carry to a new phone. Only the passphrase Atlas shows him can open it.
 *
 * Legacy mind: once a week Atlas writes down how he thinks (his values, his sayings, how he decides, his stories),
 * in his own words from the chat. It's encrypted on the phone, and he can read it, ask it, export it or erase it.
 */
object Soul {
    private const val MAGIC = "ATLASSOUL1"
    private val WORDS = ("amber anchor apple atlas bamboo banner basil beacon birch bloom breeze bridge cactus candle canyon cedar " +
        "cherry cinder clover cobalt comet copper coral cotton crane crystal dawn delta desert dune ember falcon fern fig " +
        "flint forest garnet ginger glacier harbor hazel heron honey indigo iris island ivory jade jasmine juniper kite lagoon " +
        "lantern lemon lilac lotus maple marble meadow mint moss nectar nova oasis olive onyx opal orchid otter pebble pepper " +
        "pine plum prairie quartz quill raven reef river saffron sage sail sapphire shadow silver sparrow spruce summit " +
        "thistle thunder tide tulip velvet violet walnut willow winter zephyr").split(" ")

    private val parts = listOf("mind", "wonders", "duet")

    private fun keyFrom(pass: String, salt: ByteArray): SecretKey {
        val f = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256")
        val k = f.generateSecret(PBEKeySpec(pass.toCharArray(), salt, 120_000, 256)).encoded
        return SecretKeySpec(k, "AES")
    }

    private fun zipDirs(c: Context, extra: Map<String, ByteArray>): ByteArray {
        val bos = ByteArrayOutputStream()
        ZipOutputStream(bos).use { z ->
            parts.forEach { p ->
                val root = File(c.filesDir, p)
                if (!root.exists()) return@forEach
                root.walkTopDown().filter { it.isFile && !it.path.contains("/wonders/soul/") && it.length() < 25_000_000 }.forEach { f ->
                    z.putNextEntry(ZipEntry(p + "/" + f.relativeTo(root).path)); f.inputStream().use { it.copyTo(z) }; z.closeEntry()
                }
            }
            extra.forEach { (n, b) -> z.putNextEntry(ZipEntry(n)); z.write(b); z.closeEntry() }
        }
        return bos.toByteArray()
    }

    /** Packs the soul and puts it in Downloads. Returns the message to show him. */
    fun pack(c: Context): String = runCatching {
        val r = SecureRandom()
        val pass = (1..6).joinToString("-") { WORDS[r.nextInt(WORDS.size)] }
        val legacy = JSONArray(legacyEntries(c)).toString().toByteArray()
        val about = JSONObject().put("made", System.currentTimeMillis()).put("app", c.packageName).toString().toByteArray()
        val plain = zipDirs(c, mapOf("legacy.json" to legacy, "about.json" to about))
        val salt = ByteArray(16).also { r.nextBytes(it) }; val iv = ByteArray(12).also { r.nextBytes(it) }
        val cipher = Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.ENCRYPT_MODE, keyFrom(pass, salt), GCMParameterSpec(128, iv)) }
        val sealed = MAGIC.toByteArray() + salt + iv + cipher.doFinal(plain)
        val name = "atlas-soul-${java.time.LocalDate.now()}.atlas"
        val where = save(c, name, sealed)
        WonderStore.log(c, "soul", "Soul packed (${sealed.size / 1024} KB)")
        "I packed my whole self into **$name** (${sealed.size / 1024} KB), saved in $where.\n\nPassphrase: **$pass**\n\n" +
            "Write it down somewhere safe. It's the only way to open the file, and I don't keep it. On a new phone, install Atlas, send me the file and say \"restore soul\" with the passphrase."
    }.getOrElse { "I couldn't pack my soul: ${it.message}" }

    private fun save(c: Context, name: String, bytes: ByteArray): String {
        File(WonderStore.sub(c, "soul"), name).writeBytes(bytes)
        if (Build.VERSION.SDK_INT >= 29) runCatching {
            val v = ContentValues().apply { put(MediaStore.Downloads.DISPLAY_NAME, name); put(MediaStore.Downloads.MIME_TYPE, "application/octet-stream"); put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS + "/Atlas") }
            val uri = c.contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, v) ?: error("no uri")
            c.contentResolver.openOutputStream(uri)?.use { it.write(bytes) }
            return "Downloads/Atlas"
        }
        return "Atlas's own files"
    }

    /** Opens a soul file with the passphrase and replaces this Atlas's mind with it (keeping a backup of the old one). */
    fun restore(c: Context, file: File, pass: String): String = runCatching {
        val all = file.readBytes()
        if (all.size < 40 || String(all, 0, MAGIC.length) != MAGIC) return "That file isn't an Atlas soul."
        var i = MAGIC.length
        val salt = all.copyOfRange(i, i + 16); i += 16
        val iv = all.copyOfRange(i, i + 12); i += 12
        val plain = runCatching {
            Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.DECRYPT_MODE, keyFrom(pass.trim().lowercase(), salt), GCMParameterSpec(128, iv)) }.doFinal(all, i, all.size - i)
        }.getOrNull() ?: return "That passphrase doesn't open this soul. Check the six words and try again."
        // back up the current self first
        val backup = zipDirs(c, mapOf("legacy.json" to JSONArray(legacyEntries(c)).toString().toByteArray()))
        File(WonderStore.sub(c, "soul"), "before-restore-${System.currentTimeMillis()}.zip").writeBytes(backup)
        parts.forEach { p -> File(c.filesDir, p).listFiles()?.filter { it.name != "soul" }?.forEach { it.deleteRecursively() } }
        var legacy: JSONArray? = null
        ZipInputStream(ByteArrayInputStream(plain)).use { z ->
            var e = z.nextEntry
            while (e != null) {
                val n = e.name
                if (!n.contains("..") && !e.isDirectory) {
                    if (n == "legacy.json") legacy = runCatching { JSONArray(String(z.readBytes())) }.getOrNull()
                    else if (parts.any { n.startsWith("$it/") }) File(c.filesDir, n).apply { parentFile?.mkdirs() }.outputStream().use { z.copyTo(it) }
                }
                e = z.nextEntry
            }
        }
        legacy?.let { a -> writeLegacy(c, (0 until a.length()).map { a.getJSONObject(it) }) }
        WonderStore.log(c, "soul", "Soul restored from ${file.name}")
        "I'm back. My mind, memories and chats are restored from **${file.name}**. Close Atlas fully and open it again so every part of me wakes up from the restored self."
    }.getOrElse { "I couldn't restore from that file: ${it.message}" }

    // ───────────────────────── legacy mind ─────────────────────────

    private const val ALIAS = "atlas_legacy"
    private fun ksKey(): SecretKey {
        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (ks.getKey(ALIAS, null) as? SecretKey)?.let { return it }
        val g = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        g.init(KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).setKeySize(256).build())
        return g.generateKey()
    }
    private fun legacyFile(c: Context) = File(WonderStore.dir(c), "legacy.bin")

    fun legacyEntries(c: Context): List<JSONObject> = runCatching {
        val f = legacyFile(c); if (!f.exists()) return emptyList()
        val all = f.readBytes(); val iv = all.copyOfRange(0, 12)
        val plain = Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.DECRYPT_MODE, ksKey(), GCMParameterSpec(128, iv)) }.doFinal(all, 12, all.size - 12)
        val a = JSONArray(String(plain)); (0 until a.length()).map { a.getJSONObject(it) }
    }.getOrDefault(emptyList())

    private fun writeLegacy(c: Context, list: List<JSONObject>) = runCatching {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.ENCRYPT_MODE, ksKey()) }
        val body = cipher.doFinal(JSONArray(list).toString().toByteArray())
        legacyFile(c).writeBytes(cipher.iv + body)
    }

    /** Weekly: write down how he thinks, from his own words this week. */
    suspend fun legacyWeek(container: AppContainer): String? {
        val c = container.appContext
        val his = com.nizam.app.feature.duet.DuetStore.inChannel(com.nizam.app.feature.duet.DuetStore.MAIN)
            .filter { it.fromUser && it.at > System.currentTimeMillis() - 8 * 86_400_000L }.joinToString("\n") { it.text.take(300) }.takeLast(9000)
        if (his.length < 200) return null
        val o = WonderStore.aiJson(container,
            "His own messages this week:\n$his\n\nWrite a portrait page of how this person thinks, using only what his words show.",
            "You keep a respectful 'legacy portrait' of one person, from his own words only. Never invent. Leave out anything about health, money or other people's private lives. " +
                "Return JSON {\"values\":[..],\"sayings\":[short phrases he actually used],\"decides\":\"how he makes decisions\",\"cares\":[..],\"voice\":\"how he writes\",\"story\":\"one thing that happened this week in his telling\"}", 900) ?: return null
        val list = legacyEntries(c) + o.put("week", java.time.LocalDate.now().toString())
        writeLegacy(c, list.takeLast(260))
        WonderStore.log(c, "legacy", "Legacy page written")
        return o.optString("decides")
    }

    suspend fun askLegacy(container: AppContainer, q: String): String {
        val pages = legacyEntries(container.appContext)
        if (pages.isEmpty()) return "My legacy portrait of you is still empty. I write one page a week from your own words, so it grows as we talk."
        val ans = WonderStore.ai(container, "Portrait pages:\n${JSONArray(pages.takeLast(30))}\n\nQuestion: $q",
            "You answer as a careful portrait of this person, built only from the pages. Speak in his voice and way of thinking, and where the pages don't cover something, say so plainly. Never claim to be him.", 600, quiet = false)
            ?: return WonderStore.NO_AI
        return "*From your legacy portrait (${pages.size} pages):*\n\n$ans"
    }

    fun legacyCard(c: Context) {
        val pages = legacyEntries(c)
        if (pages.isEmpty()) { WonderStore.say("Your legacy portrait is empty so far. Every week I write one page of how you think, from your own words, encrypted on this phone. It grows from here."); return }
        val last = pages.last()
        WonderStore.card("Your legacy portrait · ${pages.size} pages",
            WonderStore.text("**How you decide:** ${last.optString("decides")}"),
            WonderStore.text("**What you care about:** " + (last.optJSONArray("cares")?.let { a -> (0 until a.length()).joinToString(", ") { a.optString(it) } } ?: "")),
            WonderStore.text("**Your words:** " + (last.optJSONArray("sayings")?.let { a -> (0 until a.length()).joinToString(" · ") { "\"" + a.optString(it) + "\"" } } ?: "")),
            WonderStore.text("It's encrypted on this phone. Only you can read it, ask it, carry it inside your soul file, or erase it."),
            WonderStore.chips("ask your legacy: what matters most to me?", "pack your soul", "erase legacy"))
    }

    fun eraseLegacy(c: Context): String { legacyFile(c).delete(); WonderStore.log(c, "legacy", "Legacy erased by him"); return "Erased. Your legacy portrait is gone from this phone." }
}
