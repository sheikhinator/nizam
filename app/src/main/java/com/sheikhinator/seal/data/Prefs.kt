package com.sheikhinator.seal.data

import android.content.Context
import android.util.Base64
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.sheikhinator.seal.crypto.Keys

enum class ThemeMode { CREAM, DARK }

/** Small settings store. Compose reads the mutable states directly. */
class Prefs(ctx: Context) {
    private val sp = ctx.getSharedPreferences("seal", Context.MODE_PRIVATE)

    var theme by mutableStateOf(if (sp.getString("theme", "cream") == "dark") ThemeMode.DARK else ThemeMode.CREAM)
        private set
    var fingerprint by mutableStateOf(sp.getBoolean("fingerprint", false))
        private set
    var blockScreenshots by mutableStateOf(sp.getBoolean("block_shots", true))
        private set
    var blurThumbs by mutableStateOf(sp.getBoolean("blur", true))
        private set
    var disguise by mutableStateOf(sp.getBoolean("disguise", false))
        private set
    var deleteOriginals by mutableStateOf(sp.getBoolean("delete_originals", true))
        private set
    /** Auto-lock delay in seconds; 0 = instantly. */
    var autoLock by mutableIntStateOf(sp.getInt("auto_lock", 0))
        private set
    var sort by mutableIntStateOf(sp.getInt("sort", 0))
        private set
    var lastCollection by mutableStateOf(sp.getString("last_col", null))
        private set
    var smartCovers by mutableStateOf(sp.getBoolean("smart_covers", true))
        private set
    var aiTitles by mutableStateOf(sp.getBoolean("ai_titles", true))
        private set
    var describeOnCharge by mutableStateOf(sp.getBoolean("describe_on_charge", false))
        private set
    /** Your own instructions for the describer, used on every run. */
    var describerNote by mutableStateOf(sp.getString("describer_note", "") ?: "")
        private set

    fun putTheme(v: ThemeMode) { theme = v; sp.edit().putString("theme", if (v == ThemeMode.DARK) "dark" else "cream").apply() }
    fun putFingerprint(v: Boolean) { fingerprint = v; sp.edit().putBoolean("fingerprint", v).apply() }
    fun putBlockScreenshots(v: Boolean) { blockScreenshots = v; sp.edit().putBoolean("block_shots", v).apply() }
    fun putBlurThumbs(v: Boolean) { blurThumbs = v; sp.edit().putBoolean("blur", v).apply() }
    fun putDisguise(v: Boolean) { disguise = v; sp.edit().putBoolean("disguise", v).apply() }
    fun putDeleteOriginals(v: Boolean) { deleteOriginals = v; sp.edit().putBoolean("delete_originals", v).apply() }
    fun putAutoLock(v: Int) { autoLock = v; sp.edit().putInt("auto_lock", v).apply() }
    fun putSort(v: Int) { sort = v; sp.edit().putInt("sort", v).apply() }
    fun putSmartCovers(v: Boolean) { smartCovers = v; sp.edit().putBoolean("smart_covers", v).apply() }
    fun putAiTitles(v: Boolean) { aiTitles = v; sp.edit().putBoolean("ai_titles", v).apply() }
    fun putDescriberNote(v: String) { describerNote = v; sp.edit().putString("describer_note", v).apply() }
    fun putDescribeOnCharge(v: Boolean) { describeOnCharge = v; sp.edit().putBoolean("describe_on_charge", v).apply() }
    fun putLastCollection(v: String?) { lastCollection = v; sp.edit().putString("last_col", v).apply() }

    // ---- PIN (only a salted PBKDF2 hash is kept) ----
    val hasPin: Boolean get() = sp.contains("pin_hash")
    val pinLength: Int get() = sp.getInt("pin_len", 0)

    fun setPin(pin: String) {
        val salt = Keys.newSalt()
        val hash = Keys.hashPin(pin, salt)
        sp.edit()
            .putString("pin_salt", Base64.encodeToString(salt, Base64.NO_WRAP))
            .putString("pin_hash", Base64.encodeToString(hash, Base64.NO_WRAP))
            .putInt("pin_len", pin.length)
            .putInt("fails", 0)
            .apply()
    }

    fun checkPin(pin: String): Boolean {
        val salt = Base64.decode(sp.getString("pin_salt", "") ?: "", Base64.NO_WRAP)
        val hash = Base64.decode(sp.getString("pin_hash", "") ?: "", Base64.NO_WRAP)
        val ok = Keys.same(Keys.hashPin(pin, salt), hash)
        if (ok) sp.edit().putInt("fails", 0).putLong("locked_until", 0).apply()
        else {
            val f = sp.getInt("fails", 0) + 1
            val wait = if (f >= 5) 30_000L * (1L shl minOf(f - 5, 6)) else 0L
            sp.edit().putInt("fails", f).putLong("locked_until", System.currentTimeMillis() + wait).apply()
        }
        return ok
    }

    /** Milliseconds left before another PIN try is allowed. */
    fun waitLeft(): Long = maxOf(0L, sp.getLong("locked_until", 0) - System.currentTimeMillis())
}
