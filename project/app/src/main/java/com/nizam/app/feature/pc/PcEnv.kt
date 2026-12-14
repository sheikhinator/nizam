package com.nizam.app.feature.pc

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.nizam.app.feature.linux.LinuxEnv
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.util.concurrent.TimeUnit

/**
 * Atlas's PC: a full Linux desktop on the phone. Any distro (pulled as an image), a desktop of your choice,
 * shown through a built-in VNC screen that you or Atlas can drive.
 */
object PcEnv {
    data class Choice(val id: String, val title: String, val image: String, val note: String, val emoji: String)
    val DISTROS = listOf(
        Choice("ubuntu", "Ubuntu", "ubuntu:24.04", "Most popular · apt", "🟠"),
        Choice("debian", "Debian", "debian:bookworm", "Rock solid · apt · Firefox ESR", "🌀"),
        Choice("kali", "Kali Linux", "kalilinux/kali-rolling", "Security tools · apt", "🐉"),
        Choice("fedora", "Fedora", "fedora:latest", "Newest software · dnf", "🎩"),
        Choice("opensuse", "openSUSE Tumbleweed", "opensuse/tumbleweed", "Rolling · zypper", "🦎"),
        Choice("arch", "Arch Linux ARM", "menci/archlinuxarm:latest", "Rolling, minimal · pacman", "🔷"),
        Choice("alpine", "Alpine", "alpine:latest", "Tiny · apk", "🏔"),
        Choice("rocky", "Rocky Linux", "rockylinux:9", "Enterprise · dnf", "⛰"),
    )
    val DESKTOPS = listOf(
        "xfce" to "XFCE · light, classic (recommended)", "lxqt" to "LXQt · lightest", "mate" to "MATE · traditional",
        "kde" to "KDE Plasma · beautiful, heavy", "none" to "No desktop · terminal only")
    val SIZES = listOf("1280x720", "1600x900", "1920x1080", "1080x1920")

    fun base(c: Context) = File(c.filesDir, "pc").apply { mkdirs() }
    fun root(c: Context, id: String) = File(base(c), id)
    private fun meta(c: Context, id: String) = File(root(c, id), ".atlas-pc.json")
    fun info(c: Context, id: String): JSONObject? = runCatching { JSONObject(meta(c, id).readText()) }.getOrNull()
    fun all(c: Context): List<JSONObject> = base(c).listFiles().orEmpty().mapNotNull { info(c, it.name) }.sortedByDescending { it.optLong("used") }
    fun ready(c: Context, id: String) = info(c, id)?.optBoolean("ready") == true
    fun preferred(c: Context): JSONObject? = all(c).firstOrNull { it.optBoolean("ready") }

    data class Progress(val id: String, val stage: String, val pct: Int = -1, val log: String = "", val error: String = "")
    private val _progress = MutableStateFlow<Progress?>(null)
    val progress: StateFlow<Progress?> = _progress

    // ── installing ─────────────────────────────────────────────────────────────
    suspend fun install(c: Context, name: String, image: String, desktop: String, size: String): Boolean = withContext(Dispatchers.IO) {
        val id = name.lowercase().replace(Regex("[^a-z0-9-]"), "-").trim('-').ifBlank { "pc" } + "-" + (System.currentTimeMillis() % 100000)
        val r = root(c, id)
        try {
            if (!LinuxEnv.available(c)) error("This build of Atlas doesn't include the Linux runtime.")
            keepAlive(c, true)
            _progress.value = Progress(id, "Finding $image")
            r.mkdirs()
            Oci.pull(image, r) { st, p -> _progress.value = Progress(id, st, p) }
            prepare(r)
            meta(c, id).writeText(JSONObject().put("id", id).put("name", name).put("image", image).put("desktop", desktop).put("size", size)
                .put("ready", false).put("created", System.currentTimeMillis()).toString())
        } catch (e: Throwable) {
            keepAlive(c, false)
            _progress.value = Progress(id, "Couldn't finish", -1, error = e.message ?: e.javaClass.simpleName)
            return@withContext false
        }
        finishSetup(c, id)
    }

    /**
     * Installs the desktop. Android sometimes kills a long install when Atlas is in the background, so this keeps
     * a foreground service and the CPU awake, and picks up where it stopped (up to five tries) — also from "Finish setup".
     */
    suspend fun finishSetup(c: Context, id: String): Boolean = withContext(Dispatchers.IO) {
        val i = info(c, id) ?: return@withContext false
        val desktop = i.optString("desktop")
        try {
            keepAlive(c, true)
            if (desktop != "none") {
                val log = StringBuilder()
                var res = -1 to ""
                for (attempt in 1..5) {
                    _progress.value = Progress(id, "Installing the $desktop desktop, a browser and the screen server" + (if (attempt > 1) " · picking up where it stopped (try $attempt)" else "") + "…", -1, synchronized(log) { log.toString() })
                    res = shell(c, id, setupScript(desktop), 5400) { line ->
                        synchronized(log) { log.appendLine(line); if (log.length > 6000) log.delete(0, log.length - 4000) }
                        _progress.value = Progress(id, "Installing the $desktop desktop" + (if (attempt > 1) " (try $attempt)" else "") + "…", -1, synchronized(log) { log.toString() })
                    }
                    if (res.first == 0) break
                    // the same command would fail the same way again: say so instead of repeating it
                    if (Regex("has no installation candidate|Unable to locate package|Unknown package manager|has no \\w+ desktop packages|target not found|No match for argument").containsMatchIn(res.second)) break
                    // a network blip or a killed step: wait a moment and continue
                    kotlinx.coroutines.delay(3000)
                }
                if (res.first != 0) error("Setup stopped (exit ${res.first})" + (if (res.first == 137) " — Android stopped it. Keep Atlas open on this screen, then tap Finish setup; it continues from where it was." else "") + "\n\nThe last lines:\n" + res.second.takeLast(1200))
            }
            meta(c, id).writeText(info(c, id)!!.put("ready", true).toString())
            _progress.value = Progress(id, "Ready", 100)
            true
        } catch (e: Throwable) {
            _progress.value = Progress(id, "Couldn't finish", -1, error = e.message ?: e.javaClass.simpleName)
            false
        } finally { keepAlive(c, false) }
    }

    @Volatile private var wake: android.os.PowerManager.WakeLock? = null
    @Volatile var installing = false
    /** The foreground service plus a CPU wake lock, so Android lets a long install finish. */
    private fun keepAlive(c: Context, on: Boolean) {
        installing = on
        if (on) {
            runCatching { androidx.core.content.ContextCompat.startForegroundService(c, Intent(c, PcService::class.java)) }
            if (wake?.isHeld != true) wake = runCatching { (c.getSystemService(Context.POWER_SERVICE) as android.os.PowerManager)
                .newWakeLock(android.os.PowerManager.PARTIAL_WAKE_LOCK, "atlas:pc-setup").apply { acquire(2 * 60 * 60_000L) } }.getOrNull()
        } else {
            runCatching { wake?.takeIf { it.isHeld }?.release() }; wake = null
            if (running == null) runCatching { c.stopService(Intent(c, PcService::class.java)) }
        }
    }

    fun remove(c: Context, id: String) { stop(c); Tar.rm(root(c, id)) }

    private fun prepare(r: File) {
        File(r, "etc").mkdirs()
        runCatching { android.system.Os.remove(File(r, "etc/resolv.conf").path) }
        File(r, "etc/resolv.conf").writeText("nameserver 1.1.1.1\nnameserver 8.8.8.8\n")
        File(r, "etc/hosts").writeText("127.0.0.1 localhost atlas-pc\n::1 localhost ip6-localhost ip6-loopback\n")
        File(r, "root").mkdirs(); File(r, "tmp").mkdirs(); File(r, "root/projects").mkdirs()
        runCatching { android.system.Os.chmod(File(r, "tmp").path, "1777".toInt(8)) }
        File(r, "etc/apt/apt.conf.d").takeIf { File(r, "etc/apt").exists() }?.let { it.mkdirs(); File(it, "01-atlas").writeText("APT::Sandbox::User \"root\";\nAcquire::Retries \"3\";\nDPkg::Options { \"--force-confdef\"; \"--force-confold\"; };\n") }
        // ubuntu/debian images drop docs and refuse some setup steps in containers; a normal desktop wants them
        File(r, "etc/dpkg/dpkg.cfg.d/excludes").delete()
        File(r, "usr/sbin/policy-rc.d").let { if (it.parentFile?.exists() == true) { it.writeText("#!/bin/sh\nexit 101\n"); it.setExecutable(true) } }
    }

    /**
     * Installs the desktop, Xvnc and (separately, never blocking the desktop) a web browser, with whatever package
     * manager the distro has. On apt distros every package is checked first, so a name one distro lacks (firefox-esr on
     * Ubuntu, for example) is skipped instead of stopping the whole install.
     */
    private fun setupScript(desktop: String): String = """
        set -e
        export DEBIAN_FRONTEND=noninteractive
        if command -v apt-get >/dev/null; then
          dpkg --configure -a || true
          apt-get update
          # a package this distro really has (snap stubs don't work here, so they don't count)
          has() { v=${'$'}(apt-cache policy "${'$'}1" 2>/dev/null | sed -n 's/^ *Candidate: //p' | head -n1); [ -n "${'$'}v" ] && [ "${'$'}v" != "(none)" ] && case "${'$'}v" in *snap*) return 1 ;; esac; }
          pick() { L=""; for p in "${'$'}@"; do if has "${'$'}p"; then L="${'$'}L ${'$'}p"; else echo "(skipping ${'$'}p: not in this distro)" >&2; fi; done; echo "${'$'}L"; }
          first() { for p in "${'$'}@"; do if has "${'$'}p"; then echo "${'$'}p"; return 0; fi; done; echo ""; }
          case "$desktop" in
            xfce) P="xfce4 xfce4-terminal xfce4-goodies" ;;
            lxqt) P="lxqt-core lxqt-config qterminal openbox" ;;
            mate) P="mate-desktop-environment-core mate-terminal" ;;
            kde)  P="kde-plasma-desktop konsole" ;;
          esac
          D=${'$'}(pick ${'$'}P)
          [ -n "${'$'}D" ] || { echo "This distro has no $desktop desktop packages. Try XFCE or another distro."; exit 3; }
          apt-get install -y -f || true
          nice -n 10 apt-get install -y --no-install-recommends ${'$'}D ${'$'}(pick dbus-x11 tigervnc-standalone-server tigervnc-tools xdotool x11-utils fonts-dejavu-core ca-certificates sudo nano curl wget git python3 xdg-utils)
          echo "Desktop installed. Adding a web browser..."
          B=${'$'}(first firefox-esr firefox)
          if [ -z "${'$'}B" ] && grep -qi '^ID=ubuntu' /etc/os-release 2>/dev/null; then
            # Ubuntu's own Firefox is a snap, which can't run here: use Mozilla's real Firefox package
            mkdir -p /etc/apt/keyrings /etc/apt/preferences.d
            if curl -fsSL https://packages.mozilla.org/apt/repo-signing-key.gpg -o /etc/apt/keyrings/packages.mozilla.org.asc; then
              echo "deb [signed-by=/etc/apt/keyrings/packages.mozilla.org.asc] https://packages.mozilla.org/apt mozilla main" > /etc/apt/sources.list.d/mozilla.list
              printf 'Package: *\nPin: origin packages.mozilla.org\nPin-Priority: 1000\n' > /etc/apt/preferences.d/mozilla
              apt-get update || true
              B=${'$'}(first firefox)
            fi
          fi
          [ -n "${'$'}B" ] || B=${'$'}(first falkon epiphany-browser netsurf-gtk)
          if [ -n "${'$'}B" ]; then nice -n 10 apt-get install -y --no-install-recommends ${'$'}B fonts-noto-color-emoji 2>/dev/null || nice -n 10 apt-get install -y --no-install-recommends ${'$'}B || echo "The browser (${'$'}B) didn't install. The desktop still works."
          else echo "No browser package found for this distro. The desktop still works."; fi
        elif command -v dnf >/dev/null; then
          case "$desktop" in xfce) G="xfce-desktop" ;; lxqt) G="lxqt-desktop" ;; mate) G="mate-desktop" ;; kde) G="kde-desktop" ;; esac
          dnf -y install epel-release 2>/dev/null || true
          dnf -y group install ${'$'}G --setopt=install_weak_deps=False || dnf -y groupinstall ${'$'}G
          dnf -y install tigervnc-server-minimal dbus-x11 xdotool dejavu-sans-fonts git python3 nano curl
          dnf -y install firefox || echo "The browser didn't install. The desktop still works."
        elif command -v pacman >/dev/null; then
          pacman-key --init >/dev/null 2>&1 || true; pacman-key --populate >/dev/null 2>&1 || true
          case "$desktop" in xfce) P="xfce4 xfce4-goodies" ;; lxqt) P="lxqt openbox" ;; mate) P="mate mate-terminal" ;; kde) P="plasma-desktop konsole" ;; esac
          nice -n 10 pacman -Syu --noconfirm --needed ${'$'}P tigervnc xdotool ttf-dejavu git python nano curl
          pacman -S --noconfirm --needed firefox || echo "The browser didn't install. The desktop still works."
        elif command -v zypper >/dev/null; then
          case "$desktop" in xfce) T=xfce ;; lxqt) T=lxqt ;; mate) T=mate ;; kde) T=kde_plasma ;; esac
          zypper -n refresh
          zypper -n install -t pattern ${'$'}T || true
          zypper -n install tigervnc xorg-x11-Xvnc xdotool dejavu-fonts dbus-1-x11 git python3 nano curl
          zypper -n install MozillaFirefox || echo "The browser didn't install. The desktop still works."
        elif command -v apk >/dev/null; then
          sed -i 's/^#\(.*community\)/\1/' /etc/apk/repositories || true
          apk update
          case "$desktop" in xfce) P="xfce4 xfce4-terminal" ;; lxqt) P="lxqt-desktop openbox" ;; mate) P="mate-desktop-environment" ;; kde) P="plasma-desktop konsole" ;; esac
          apk add ${'$'}P tigervnc xkbcomp xkeyboard-config font-misc-misc font-cursor-misc dbus dbus-x11 xdotool font-dejavu git python3 nano curl bash
          apk add firefox || echo "The browser didn't install. The desktop still works."
        else
          echo "Unknown package manager"; exit 1
        fi
        # one name for "the browser", whichever one this distro got (sandbox off: it can't work inside Atlas)
        mkdir -p /usr/local/bin /root/Desktop
        cat > /usr/local/bin/atlas-browser <<'EOF'
        #!/bin/sh
        export MOZ_FAKE_NO_SANDBOX=1 MOZ_DISABLE_CONTENT_SANDBOX=1 QTWEBENGINE_DISABLE_SANDBOX=1 QTWEBENGINE_CHROMIUM_FLAGS=--no-sandbox
        for b in firefox-esr firefox falkon epiphany netsurf-gtk netsurf; do command -v "${'$'}b" >/dev/null 2>&1 && exec "${'$'}b" "${'$'}@"; done
        echo "No web browser on this PC yet" >&2; exit 1
        EOF
        chmod +x /usr/local/bin/atlas-browser
        printf '[Desktop Entry]\nType=Application\nName=Web browser\nExec=atlas-browser %%u\nIcon=web-browser\nTerminal=false\n' > /root/Desktop/web-browser.desktop
        chmod +x /root/Desktop/web-browser.desktop
        mkdir -p /root/.config/xfce4 && printf 'WebBrowser=custom-WebBrowser\n' > /root/.config/xfce4/helpers.rc
        mkdir -p /root/.local/share/xfce4/helpers && printf '[Desktop Entry]\nNoDisplay=true\nVersion=1.0\nEncoding=UTF-8\nType=X-XFCE-Helper\nX-XFCE-Category=WebBrowser\nX-XFCE-CommandsWithParameter=atlas-browser "%%s"\nIcon=web-browser\nName=Atlas browser\nX-XFCE-Commands=atlas-browser\n' > /root/.local/share/xfce4/helpers/custom-WebBrowser.desktop
        echo "Atlas PC is ready"
    """.trimIndent()

    // ── running ────────────────────────────────────────────────────────────────
    private fun cmd(c: Context, id: String, inner: List<String>): List<String> {
        val r = root(c, id).path
        return listOf(LinuxEnv.proot(c).path, "--kill-on-exit", "--link2symlink", "--sysvipc", "-0", "-r", r,
            "-b", "/dev", "-b", "/proc", "-b", "/sys", "-b", "${File(r, "tmp").path}:/dev/shm",
            "-b", "${LinuxEnv.projects(c).path}:/root/projects",
            "-w", "/root", "/usr/bin/env", "-i", "HOME=/root", "USER=root", "LOGNAME=root", "TERM=xterm-256color", "LANG=C.UTF-8", "DISPLAY=:1",
            "XDG_RUNTIME_DIR=/tmp/runtime-root", "PATH=/usr/local/sbin:/usr/local/bin:/usr/sbin:/usr/bin:/sbin:/bin",
            "MOZ_FAKE_NO_SANDBOX=1", "MOZ_DISABLE_CONTENT_SANDBOX=1", "QTWEBENGINE_DISABLE_SANDBOX=1", "QTWEBENGINE_CHROMIUM_FLAGS=--no-sandbox", "BROWSER=atlas-browser") + inner
    }

    private fun process(c: Context, id: String, script: String): ProcessBuilder {
        val sh = if (File(root(c, id), "bin/bash").exists() || File(root(c, id), "usr/bin/bash").exists()) "/bin/bash" else "/bin/sh"
        return ProcessBuilder(cmd(c, id, listOf(sh, "-lc", script))).redirectErrorStream(true).also { it.environment().clear(); it.environment().putAll(LinuxEnv.env(c)) }
    }

    /** Runs a command on the PC (also used by Atlas while it works). */
    suspend fun shell(c: Context, id: String, script: String, timeoutSec: Long = 120, onLine: ((String) -> Unit)? = null): Pair<Int, String> = withContext(Dispatchers.IO) {
        val p = process(c, id, script).start()
        val sb = StringBuilder()
        val t = Thread { runCatching { p.inputStream.bufferedReader().forEachLine { l -> synchronized(sb) { if (sb.length < 300_000) sb.appendLine(l) }; onLine?.invoke(l) } } }.apply { start() }
        val done = p.waitFor(timeoutSec, TimeUnit.SECONDS)
        if (!done) p.destroyForcibly()
        t.join(2000)
        (if (done) p.exitValue() else -1) to synchronized(sb) { sb.toString() }
    }

    // the running desktop
    var running by mutableStateOf<String?>(null)
    @Volatile private var desktopProc: Process? = null
    const val PORT = 5901

    private fun session(desktop: String) = when (desktop) {
        "lxqt" -> "startlxqt"; "mate" -> "mate-session"; "kde" -> "startplasma-x11"; else -> "startxfce4"
    }

    /** Starts the desktop and its screen server (kept alive by a small foreground service). */
    fun start(c: Context, id: String) {
        if (running == id && desktopProc?.isAlive == true) return
        stop(c)
        val i = info(c, id) ?: return
        val (w, h) = i.optString("size", "1280x720").split('x').map { it.toIntOrNull() ?: 1280 }.let { it[0] to it.getOrElse(1) { 720 } }
        val script = """
            mkdir -p /tmp/.X11-unix /tmp/runtime-root; chmod 1777 /tmp/.X11-unix; chmod 700 /tmp/runtime-root
            rm -f /tmp/.X1-lock /tmp/.X11-unix/X1
            # Alpine's screen server needs a keyboard map and its base fonts, which older Atlas setups left out
            if command -v apk >/dev/null && { ! command -v xkbcomp >/dev/null || [ ! -d /usr/share/fonts/misc ]; }; then
              apk add --no-cache xkbcomp xkeyboard-config font-misc-misc font-cursor-misc >/tmp/xvnc-fix.log 2>&1 || true
            fi
            command -v dbus-uuidgen >/dev/null && dbus-uuidgen --ensure 2>/dev/null || true
            Xvnc :1 -geometry ${w}x$h -depth 24 -SecurityTypes None -localhost -rfbport $PORT -AlwaysShared -AcceptSetDesktopSize >/tmp/xvnc.log 2>&1 &
            i=0; while [ ${'$'}i -lt 60 ] && [ ! -e /tmp/.X11-unix/X1 ]; do sleep 0.5; i=${'$'}((i+1)); done
            exec dbus-launch --exit-with-session ${session(i.optString("desktop"))} >/tmp/desktop.log 2>&1
        """.trimIndent()
        desktopProc = process(c, id, script).start().also { p -> Thread { runCatching { p.inputStream.bufferedReader().forEachLine { } } }.start() }
        running = id
        meta(c, id).writeText(i.put("used", System.currentTimeMillis()).toString())
        runCatching { androidx.core.content.ContextCompat.startForegroundService(c, Intent(c, PcService::class.java)) }
    }

    fun stop(c: Context) {
        desktopProc?.destroy(); desktopProc = null
        running = null
        Vnc.disconnect()
        if (!installing) runCatching { c.stopService(Intent(c, PcService::class.java)) }
    }

    fun alive() = desktopProc?.isAlive == true

    /** Why the desktop's screen isn't up, in plain words, from the screen server's own log. Empty while it's still starting. */
    fun trouble(c: Context): String {
        val id = running ?: return ""
        val log = runCatching { File(root(c, id), "tmp/xvnc.log").readText() }.getOrDefault("")
        val bad = log.lines().lastOrNull { Regex("(?i)fatal|error|cannot|could not|failed").containsMatchIn(it) }?.trim().orEmpty()
        return when {
            log.contains("xkbcomp", true) || log.contains("keymap", true) -> "The screen server is missing its keyboard map. Close the PC and open it again: Atlas adds it on the next start."
            log.contains("font", true) && bad.isNotBlank() -> "The screen server is missing its fonts. Close the PC and open it again: Atlas adds them on the next start."
            !alive() && bad.isNotBlank() -> "The desktop stopped: ${bad.take(120)}"
            !alive() -> "The desktop stopped before its screen came up. Close the PC and open it again."
            else -> ""
        }
    }
}

/** Keeps Atlas's PC running while you switch apps. */
class PcService : Service() {
    override fun onBind(i: Intent?): IBinder? = null
    override fun onStartCommand(i: Intent?, flags: Int, startId: Int): Int {
        // always go to the foreground first: Android requires it for every start, even one that only stops
        runCatching {
            val nm = getSystemService(NotificationManager::class.java)
            if (Build.VERSION.SDK_INT >= 26) nm.createNotificationChannel(NotificationChannel("atlas_pc", "Atlas's PC", NotificationManager.IMPORTANCE_LOW))
            val launch = packageManager.getLaunchIntentForPackage(packageName) ?: Intent()
            val open = android.app.PendingIntent.getActivity(this, 0, launch, android.app.PendingIntent.FLAG_IMMUTABLE)
            val n = Notification.Builder(this, "atlas_pc").setSmallIcon(android.R.drawable.ic_menu_manage)
                .setContentTitle(if (PcEnv.installing) "Setting up Atlas's PC…" else "Atlas's PC is running")
                .setContentText("Open Atlas to see the desktop").setContentIntent(open).setOngoing(true).build()
            if (Build.VERSION.SDK_INT >= 34) startForeground(5710, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE) else startForeground(5710, n)
        }
        if (i?.action == "stop" || (PcEnv.running == null && !PcEnv.installing)) {
            runCatching { if (Build.VERSION.SDK_INT >= 24) stopForeground(STOP_FOREGROUND_REMOVE) else @Suppress("DEPRECATION") stopForeground(true) }
            stopSelf(startId)
        }
        return START_NOT_STICKY
    }
    override fun onDestroy() { super.onDestroy() }
}
