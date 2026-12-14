package com.nizam.app.feature.pc

import android.content.Context
import org.json.JSONObject

/** Atlas's own hands on its own PC: commands, status, and which PC to use, for the chat and Atlas's own time. */
object PcAccess {
    const val NO_PC = "My PC isn't set up yet. Open Atlas's PC and make one (Debian or Ubuntu with XFCE works well), then ask again. [open:nx/pc]"

    /** The PC Atlas uses: the running one, else the most recently used ready one. */
    fun pc(c: Context): JSONObject? {
        val all = PcEnv.all(c)
        return all.firstOrNull { it.optString("id") == PcEnv.running && it.optBoolean("ready") } ?: all.firstOrNull { it.optBoolean("ready") }
    }

    /** A shell command on Atlas's PC, as root. A PC still finishing setup can run commands too. */
    suspend fun run(c: Context, command: String, timeoutSec: Long = 180): Pair<Boolean, String> {
        val pc = pc(c) ?: PcEnv.all(c).firstOrNull() ?: return false to NO_PC
        if (!com.nizam.app.feature.linux.LinuxEnv.available(c)) return false to "This build of Atlas doesn't include the Linux runtime."
        val (code, out) = runCatching { PcEnv.shell(c, pc.optString("id"), "cd /root && $command", timeoutSec) }
            .getOrElse { return false to "Couldn't reach my PC: ${it.message}" }
        val tail = out.trimEnd().takeLast(3500).ifBlank { "(no output)" }
        return (code == 0) to "On my PC (${pc.optString("name")}): \$ ${command.take(200)} → exit $code" + (if (code == -1) " (timed out after ${timeoutSec}s)" else "") + "\n$tail"
    }

    suspend fun status(c: Context): String {
        val all = PcEnv.all(c)
        if (all.isEmpty()) return NO_PC
        val sb = StringBuilder()
        all.forEach { p ->
            val id = p.optString("id")
            sb.appendLine("- ${p.optString("name")}: ${p.optString("image")}, ${p.optString("desktop")} desktop, " +
                (if (p.optBoolean("ready")) "ready" else "setup not finished (open Atlas's PC and tap Finish setup)") +
                (if (PcEnv.running == id) ", running now" else ", off"))
        }
        pc(c)?.let { p ->
            val (_, out) = runCatching { PcEnv.shell(c, p.optString("id"),
                "for b in firefox-esr firefox falkon epiphany netsurf-gtk; do command -v \$b >/dev/null 2>&1 && { echo browser=\$b; break; }; done; " +
                "df -h / 2>/dev/null | tail -1 | awk '{print \"disk=\"\$3\" used of \"\$2}'; . /etc/os-release 2>/dev/null; echo os=\$PRETTY_NAME", 30) }.getOrDefault(-1 to "")
            val kv = out.lines().mapNotNull { l -> l.indexOf('=').takeIf { it > 0 }?.let { l.substring(0, it) to l.substring(it + 1) } }.toMap()
            sb.appendLine("Main PC: ${p.optString("name")} · ${kv["os"] ?: p.optString("image")} · browser: ${kv["browser"] ?: "none yet"} · disk: ${kv["disk"] ?: "?"}")
        }
        if (PcAgent.running) sb.appendLine("I'm working on it now: ${PcAgent.task} (${PcAgent.status})")
        return sb.toString().trim()
    }
}
