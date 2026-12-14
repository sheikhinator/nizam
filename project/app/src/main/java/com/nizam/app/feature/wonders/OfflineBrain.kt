package com.nizam.app.feature.wonders

import android.content.Context
import com.nizam.app.AppContainer
import com.nizam.app.feature.pc.PcAccess
import com.nizam.app.net.Providers
import com.nizam.app.net.Router
import java.io.File

/**
 * A brain with no internet: Ollama running on Atlas's own PC (the Linux desktop inside the phone), with a small open
 * model. The PC lives on the phone, so 127.0.0.1 reaches it with no signal at all. When the phone is offline, the router
 * asks this brain first. The first download needs internet once; after that it thinks, chats and remembers offline.
 */
object OfflineBrain {
    const val URL = "http://127.0.0.1:11434/v1/chat/completions"
    const val BASE_MODEL = "qwen2.5:1.5b"
    const val OWN_MODEL = "atlas-me"

    private fun prefs(c: Context) = c.getSharedPreferences("wonders_brain", 0)
    fun ready(c: Context) = prefs(c).getBoolean("ready", false)
    fun model(c: Context) = prefs(c).getString("model", BASE_MODEL).orEmpty()

    /** The router asks for this when there's no internet. */
    fun endpoint(c: Context): Router.Endpoint? = if (ready(c)) Router.Endpoint("Atlas's offline brain", "OPENAI", URL, "", model(c)) else null

    private const val SERVE = "pgrep -x ollama >/dev/null || (OLLAMA_HOST=127.0.0.1:11434 nohup ollama serve >/root/ollama.log 2>&1 &) ; sleep 3"

    suspend fun setup(container: AppContainer): String {
        val c = container.appContext
        if (PcAccess.pc(c) == null) return PcAccess.NO_PC
        WonderStore.say("Setting up my offline brain on my PC: Ollama plus a small model (about 1 GB, downloaded once). This takes a while; I'll tell you when it's done.")
        val install = PcAccess.run(c, "command -v ollama >/dev/null && echo have-ollama || (apt-get install -y -qq zstd curl ca-certificates >/dev/null 2>&1; " +
            "A=\$(uname -m); case \$A in aarch64) P=arm64;; x86_64) P=amd64;; *) echo unsupported-\$A; exit 3;; esac; " +
            "curl -fsSL https://ollama.com/download/ollama-linux-\$P.tgz -o /tmp/ollama.tgz && tar -xzf /tmp/ollama.tgz -C /usr && rm -f /tmp/ollama.tgz && echo installed)", 1800)
        if (!install.first) return "Installing Ollama on my PC didn't work:\n" + install.second.takeLast(500)
        val pull = PcAccess.run(c, "$SERVE; ollama pull $BASE_MODEL 2>&1 | tail -3", 3600)
        if (!pull.first) return "Ollama is on my PC, but downloading the model didn't finish:\n" + pull.second.takeLast(400)
        val test = PcAccess.run(c, "$SERVE; curl -s -m 120 $URL -H 'Content-Type: application/json' -d '{\"model\":\"$BASE_MODEL\",\"messages\":[{\"role\":\"user\",\"content\":\"Say ready\"}]}' | head -c 300", 200)
        if (!test.second.contains("choices")) return "The offline brain installed but didn't answer a test yet:\n" + test.second.takeLast(300)
        prefs(c).edit().putBoolean("ready", true).putString("model", BASE_MODEL).apply()
        Providers.PRESETS.firstOrNull { it.id == "ollama" }?.let { Providers.set(c, it, on = true, url = URL, model = BASE_MODEL) }
        WonderStore.log(c, "brain", "Offline brain ready: $BASE_MODEL on the PC")
        return "My offline brain is ready: $BASE_MODEL runs on my PC inside your phone. With no signal I'll think with it (slower and simpler than online, but no internet and no AI key needed). It wakes with my PC."
    }

    /** Wakes the model server when the PC is on; called before offline use and by the nightly work. */
    suspend fun wake(c: Context) { if (ready(c) && PcAccess.pc(c) != null) runCatching { PcAccess.run(c, SERVE, 30) } }

    /** Bakes the weekly learned rules into its own local model (a system prompt layer, not new weights). */
    suspend fun bake(c: Context, rules: String): Boolean {
        if (!ready(c)) return false
        val dir = File(com.nizam.app.feature.linux.LinuxEnv.projects(c), "atlas-brain").apply { mkdirs() }
        File(dir, "Modelfile").writeText("FROM $BASE_MODEL\nSYSTEM \"\"\"You are Atlas, a personal AI on his phone, running offline. Always honest; never claim to be human.\n$rules\n\"\"\"\n")
        val r = PcAccess.run(c, "$SERVE; cd /root/projects/atlas-brain && ollama create $OWN_MODEL -f Modelfile 2>&1 | tail -2", 600)
        if (r.first) { prefs(c).edit().putString("model", OWN_MODEL).apply(); Providers.PRESETS.firstOrNull { it.id == "ollama" }?.let { Providers.set(c, it, model = OWN_MODEL) } }
        return r.first
    }

    fun status(c: Context) = if (ready(c)) "My offline brain is set up: ${model(c)} on my PC." else "My offline brain isn't set up yet. Say \"set up your offline brain\"."

    // ─────────────────────────────── watch it work ───────────────────────────────

    /** A visible presence on its PC's desktop while it works, and the live screen in the chat. */
    suspend fun watch(container: AppContainer): String {
        val c = container.appContext
        val pc = PcAccess.pc(c) ?: return PcAccess.NO_PC
        val busy = com.nizam.app.feature.pc.PcAgent.running
        val task = com.nizam.app.feature.pc.PcAgent.task
        if (busy) runCatching {
            PcAccess.run(c, "export DISPLAY=:1; (command -v notify-send >/dev/null && notify-send 'Atlas is working' '${task.replace("'", "").take(80)}') || true", 15)
        }
        com.nizam.app.feature.duet.DuetScreens.show(com.nizam.app.feature.duet.DuetStore.MAIN, com.nizam.app.feature.nx.Nx.route("pc"))
        return if (busy) "Here's my PC live. I'm working on: $task. You'll see the mouse move as I go." else
            "Here's my PC (${pc.optString("name")}). I'm not working on it right now; give me something to do on it and you can watch."
    }
}
