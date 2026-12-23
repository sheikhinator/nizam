package com.sheikh.orbit

import android.content.Context
import android.content.SharedPreferences
import java.io.File

/** Settings, kept in one place so the menu and the game screen read the same values. */
class Settings(ctx: Context) {
    val p: SharedPreferences = ctx.getSharedPreferences("orbit", Context.MODE_PRIVATE)

    var resolution: Int get() = p.getInt("res", 2); set(v) { p.edit().putInt("res", v).apply() }
    var frameskip: Int get() = p.getInt("frameskip", 0); set(v) { p.edit().putInt("frameskip", v).apply() }
    var autoFrameskip: Boolean get() = p.getBoolean("autoFs", false); set(v) { p.edit().putBoolean("autoFs", v).apply() }
    var confirmCircle: Boolean get() = p.getBoolean("confirmCircle", false); set(v) { p.edit().putBoolean("confirmCircle", v).apply() }
    var model1000: Boolean get() = p.getBoolean("model1000", false); set(v) { p.edit().putBoolean("model1000", v).apply() }
    var language: String get() = p.getString("lang", "Automatic")!!; set(v) { p.edit().putString("lang", v).apply() }
    var nickname: String get() = p.getString("nick", "Sheikh")!!; set(v) { p.edit().putString("nick", v).apply() }
    var stretch: Boolean get() = p.getBoolean("stretch", false); set(v) { p.edit().putBoolean("stretch", v).apply() }
    var smooth: Boolean get() = p.getBoolean("smooth", true); set(v) { p.edit().putBoolean("smooth", v).apply() }
    var buttonMode: Int get() = p.getInt("buttonMode", 0); set(v) { p.edit().putInt("buttonMode", v).apply() }
    var adhoc: Boolean get() = p.getBoolean("adhoc", false); set(v) { p.edit().putBoolean("adhoc", v).apply() }
    var sounds: Boolean get() = p.getBoolean("menuSounds", true); set(v) { p.edit().putBoolean("menuSounds", v).apply() }
    var layout: String? get() = p.getString("layout_default", null); set(v) { p.edit().putString("layout_default", v).apply() }
    var gamesFolder: String? get() = p.getString("gamesFolder", null); set(v) { p.edit().putString("gamesFolder", v).apply() }
    var sharpFilter: Boolean get() = p.getBoolean("sharpFilter", false); set(v) { p.edit().putBoolean("sharpFilter", v).apply() }
    /** 0 off, 1 smooth (MMPX), 2 strong (4xBRZ). Done by the graphics chip. */
    var textureUpscale: Int get() = p.getInt("texUp", 0); set(v) { p.edit().putInt("texUp", v).apply() }
    /** Remaster: AI-upscaled textures plus the lighting and colour pass. */
    /** 0 off, 1 light, 2 normal, 3 strong. */
    var remasterLevel: Int get() = p.getInt("remasterLevel", 0); set(v) { p.edit().putInt("remasterLevel", v).apply() }
    var remaster: Boolean get() = remasterLevel > 0; set(v) { remasterLevel = if (v) 2 else 0 }
    var lastCategory: Int get() = p.getInt("lastCat", 1); set(v) { p.edit().putInt("lastCat", v).apply() }

    companion object {
        /** Internal picture sizes, 1x (the PSP's own) up to 8x (about 4K). */
        val RESOLUTIONS = listOf("480x272", "960x544", "1440x816", "1920x1088", "2400x1360", "2880x1632", "3360x1904", "3840x2176")
    }

    /** The core's options, as "key=value" lines. */
    fun coreOptions(): String {
        val res = RESOLUTIONS[(resolution - 1).coerceIn(0, RESOLUTIONS.size - 1)]
        val o = linkedMapOf(
            "ppsspp_backend" to "opengl",
            "ppsspp_cpu_core" to "JIT",
            "ppsspp_internal_resolution" to res,
            "ppsspp_frameskip" to (if (frameskip == 0) "disabled" else frameskip.toString()),
            "ppsspp_auto_frameskip" to (if (autoFrameskip) "enabled" else "disabled"),
            "ppsspp_button_preference" to (if (confirmCircle) "Circle" else "Cross"),
            "ppsspp_psp_model" to (if (model1000) "psp_1000" else "psp_2000_3000"),
            "ppsspp_language" to language,
            "ppsspp_texture_filtering" to "Auto",
            "ppsspp_texture_shader" to listOf("disabled", "MMPX", "4xBRZ")[textureUpscale.coerceIn(0, 2)],
            "ppsspp_texture_anisotropic_filtering" to (if (resolution >= 4) "16x" else "4x"),
            "ppsspp_enable_wlan" to (if (adhoc) "enabled" else "disabled"),
            "ppsspp_detect_vsync_swap_interval" to "disabled",
            "ppsspp_frame_duplication" to "disabled",
            "ppsspp_fast_memory" to "enabled",
            "orbit_sharpen" to (if (sharpFilter) "on" else "off"),
            // Remaster: the core saves textures for upscaling and uses upscaled ones.
            "ppsspp_texture_dumping" to (if (remaster) "enabled" else "disabled"),
            "ppsspp_texture_replacement" to (if (remaster) "enabled" else "disabled"),
            "ppsspp_texture_reload" to "0",
            "orbit_remaster" to when (remasterLevel) { 1 -> "0.6"; 2 -> "1.0"; 3 -> "1.6"; else -> "0" },
        )
        return o.entries.joinToString("\n") { "${it.key}=${it.value}" }
    }
}

/** Puts the core's own data files where it looks for them, once per app version. */
object CoreFiles {
    fun system(ctx: Context) = File(ctx.filesDir, "system")
    fun saves(ctx: Context) = File(ctx.filesDir, "saves")
    fun corePath(ctx: Context) = File(ctx.applicationInfo.nativeLibraryDir, "libppsspp_core.so").absolutePath
    fun states(ctx: Context) = File(ctx.filesDir, "states").also { it.mkdirs() }

    fun prepare(ctx: Context) {
        val dir = File(system(ctx), "PPSSPP")
        val stamp = File(dir, ".version")
        val ver = try { ctx.packageManager.getPackageInfo(ctx.packageName, 0).let { "${it.versionName}-${it.lastUpdateTime}" } } catch (e: Exception) { "?" }
        if (!stamp.exists() || stamp.readText() != ver) {
            copyAssets(ctx, "ppsspp", dir)
            stamp.writeText(ver)
        }
        // Real PSP system fonts, only if he set up his own update file.
        val fonts = File(Files(ctx).flash0, "font")
        val dest = File(dir, "flash0/font")
        if (fonts.isDirectory && (dest.list()?.isEmpty() != false)) {
            dest.mkdirs()
            fonts.listFiles()?.forEach { it.copyTo(File(dest, it.name), overwrite = true) }
        }
        val ms = saves(ctx)
        for (d in listOf("PSP/GAME", "PSP/SAVEDATA", "PSP/PPSSPP_STATE", "PSP/SYSTEM", "ISO")) File(ms, d).mkdirs()
    }

    private fun copyAssets(ctx: Context, path: String, to: File) {
        val list = ctx.assets.list(path) ?: return
        if (list.isEmpty()) {
            to.parentFile?.mkdirs()
            ctx.assets.open(path).use { i -> to.outputStream().use { i.copyTo(it) } }
            return
        }
        to.mkdirs()
        for (n in list) copyAssets(ctx, "$path/$n", File(to, n))
    }

    /** The memory stick's own apps folder (homebrew), the "My apps" list. */
    fun myApps(ctx: Context) = File(saves(ctx), "PSP/GAME")
}
