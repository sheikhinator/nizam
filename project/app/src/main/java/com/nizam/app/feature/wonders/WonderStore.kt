package com.nizam.app.feature.wonders

import android.content.Context
import com.nizam.app.AppContainer
import com.nizam.app.feature.duet.DuetStore
import com.nizam.app.feature.sentience.MindStore
import org.json.JSONObject
import java.io.File

/**
 * The 27 wonders share one small store: a JSON state file and one JSON line per entry in named lists,
 * all under files/wonders. Nothing here has a screen of its own; everything is reached by talking to Atlas.
 */
object WonderStore {
    private var cache: JSONObject? = null

    fun dir(c: Context) = File(c.filesDir, "wonders").apply { mkdirs() }
    fun sub(c: Context, name: String) = File(dir(c), name).apply { mkdirs() }
    private fun stateFile(c: Context) = File(dir(c), "state.json")

    @Synchronized fun st(c: Context): JSONObject {
        cache?.let { return it }
        return runCatching { JSONObject(stateFile(c).readText()) }.getOrDefault(JSONObject()).also { cache = it }
    }
    @Synchronized fun save(c: Context) { cache?.let { j -> runCatching { stateFile(c).writeText(j.toString()) } } }
    fun obj(c: Context, key: String): JSONObject = st(c).optJSONObject(key) ?: JSONObject().also { st(c).put(key, it) }

    fun lines(c: Context, name: String, last: Int = 200): List<JSONObject> = runCatching {
        File(dir(c), "$name.jsonl").readLines().takeLast(last).mapNotNull { runCatching { JSONObject(it) }.getOrNull() }
    }.getOrDefault(emptyList())

    @Synchronized fun add(c: Context, name: String, o: JSONObject, keep: Int = 400) = runCatching {
        val f = File(dir(c), "$name.jsonl")
        f.appendText(o.put("t", o.optLong("t", System.currentTimeMillis())).toString() + "\n")
        if (f.length() > 300_000) f.writeText(f.readLines().takeLast(keep).joinToString("\n", postfix = "\n"))
    }

    @Synchronized fun rewrite(c: Context, name: String, all: List<JSONObject>) = runCatching {
        File(dir(c), "$name.jsonl").writeText(all.joinToString("") { it.toString() + "\n" })
    }

    /** Everything a wonder does in the background goes to the same tucked-away log as the mind. */
    fun log(c: Context, kind: String, text: String) = MindStore.log(c, "w-$kind", text)

    fun say(text: String, channel: String = DuetStore.MAIN, chips: List<String> = emptyList()) { DuetStore.post(channel, text, chips = chips) }

    /** Once a day (or week) per key, so the nightly work never repeats itself. */
    fun due(c: Context, key: String, hours: Int): Boolean {
        val at = obj(c, "last").optLong(key, 0)
        return System.currentTimeMillis() - at > hours * 3_600_000L - 600_000L
    }
    fun mark(c: Context, key: String) { obj(c, "last").put(key, System.currentTimeMillis()); save(c) }

    /** A quiet AI call for background work; null when there's no AI to ask. */
    suspend fun ai(container: AppContainer, prompt: String, system: String, max: Int = 900, quiet: Boolean = true): String? = runCatching {
        val run: suspend () -> String = { com.nizam.app.net.Ai.generate(container.settingsRepository, prompt, system, max) }
        if (quiet) com.nizam.app.feature.living.Growth.quietly { run() } else run()
    }.getOrNull()?.takeIf { it.isNotBlank() }

    suspend fun aiJson(container: AppContainer, prompt: String, system: String, max: Int = 900, quiet: Boolean = true): JSONObject? {
        val raw = ai(container, prompt, "$system Output JSON only.", max, quiet) ?: return null
        val a = raw.indexOf('{'); val b = raw.lastIndexOf('}')
        if (a < 0 || b <= a) return null
        return runCatching { JSONObject(raw.substring(a, b + 1)) }.getOrNull()
    }

    fun recentChat(n: Int = 20, hours: Int = 26): String = DuetStore.inChannel(DuetStore.MAIN)
        .filter { System.currentTimeMillis() - it.at < hours * 3_600_000L }.takeLast(n)
        .joinToString("\n") { (if (it.fromUser) "Him: " else "Atlas: ") + it.text.take(160) }

    /** A small screen in the chat: blocks as GenUi draws them (text, image, audio, chips, and "wonder" blocks drawn by WonderUi). */
    fun card(title: String, vararg blocks: JSONObject, channel: String = DuetStore.MAIN) {
        val arr = org.json.JSONArray(); blocks.forEach { arr.put(it) }
        DuetStore.post(channel, title, kind = "genui", payload = JSONObject().put("title", title).put("blocks", arr).toString())
    }
    fun text(v: String) = JSONObject().put("t", "text").put("v", v)
    fun image(f: File) = JSONObject().put("t", "image").put("url", "file://" + f.absolutePath)
    fun audio(f: File, label: String) = JSONObject().put("t", "audio").put("url", "file://" + f.absolutePath).put("label", label)
    fun chips(vararg say: String) = JSONObject().put("t", "chips").put("items", org.json.JSONArray(say.toList()))
    fun wonder(kind: String, extra: JSONObject = JSONObject()) = extra.put("t", "wonder").put("v", kind)

    fun slug(s: String) = s.lowercase().replace(Regex("[^a-z0-9]+"), "-").trim('-').take(36).ifBlank { "item" }

    /** No AI key, or no internet: the wonder says so plainly instead of failing quietly. */
    const val NO_AI = "I need an AI to think this through, and none answered just now. Check your AI key or internet, then ask again."
}
