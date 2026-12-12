package com.nizam.app.feature.living

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import com.nizam.app.feature.linux.LinuxEnv
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.net.InetSocketAddress
import java.net.Proxy
import java.net.Socket

/**
 * Atlas's privacy route, with nothing for the user to set up. Tor runs on Atlas's own Linux computer and
 * Atlas switches to it by itself: when the user says "use VPN", on a public Wi-Fi with a sign-in page, or for
 * research that should stay private. Browsing, downloads and research go through it; sign-ins go direct so
 * accounts don't get locked for "unusual location". Volunteer VPN servers (VPN Gate) need an OpenVPN client
 * that Android only allows as a system VPN, so Atlas uses Tor, with obfs4 bridges where Tor is blocked.
 */
object NetRoute {
    const val TOR_PORT = 9050
    @Volatile var torOn = false
        private set
    @Volatile private var tor: Process? = null
    private val direct = mutableSetOf("accounts.google.com", "login.live.com", "github.com", "appleid.apple.com", "facebook.com", "instagram.com")

    fun directHosts(): List<String> = synchronized(direct) { direct.toList() }

    fun proxy(): Proxy = if (torOn) Proxy(Proxy.Type.SOCKS, InetSocketAddress("127.0.0.1", TOR_PORT)) else Proxy.NO_PROXY

    private fun listening(): Boolean = runCatching { Socket().use { it.connect(InetSocketAddress("127.0.0.1", TOR_PORT), 500); true } }.getOrDefault(false)

    /** Turns Tor on. Returns a plain line on how it went. */
    suspend fun on(c: Context, bridges: Boolean = false): String = withContext(Dispatchers.IO) {
        if (torOn && listening()) return@withContext "Private route is already on."
        val e = Engines.find("tor") ?: return@withContext "Tor isn't available in Atlas yet."
        Engines.ensure(c, e)?.let { return@withContext it }
        val d = Engines.linux(c) ?: return@withContext "Atlas's Linux computer isn't available on this phone."
        val conf = buildString {
            append("SocksPort 127.0.0.1:$TOR_PORT\nDataDirectory /root/.tor-data\nLog notice stdout\n")
            if (bridges) append("UseBridges 1\nClientTransportPlugin obfs4 exec /usr/bin/obfs4proxy\n")
        }
        java.io.File(LinuxEnv.projects(c), ".torrc").writeText(conf)
        val pb = ProcessBuilder(LinuxEnv.command(c, d, listOf(d.shell, "-lc", "mkdir -p /root/.tor-data && exec tor -f /root/projects/.torrc"), "/root")).redirectErrorStream(true)
        pb.environment().clear(); pb.environment().putAll(LinuxEnv.env(c))
        val p = runCatching { pb.start() }.getOrElse { return@withContext "Tor couldn't start: ${it.message}" }
        tor = p
        Thread { runCatching { p.inputStream.bufferedReader().forEachLine { } } }.start()
        var ok = false
        for (i in 0 until 90) { if (listening()) { ok = true; break }; delay(1000) }
        if (!ok) { p.destroy(); tor = null; return@withContext "Tor didn't connect. The network may block it; say \"use VPN with bridges\" to try hidden bridges." }
        delay(4000)
        torOn = true
        Gecko.pushRoute()
        Vault.of(c).log("net", "Private route on")
        "Private route is on: Atlas's browsing, downloads and research now go through Tor. Sign-ins stay direct."
    }

    fun off(c: Context): String {
        torOn = false
        tor?.destroy(); tor = null
        Gecko.pushRoute()
        Vault.of(c).log("net", "Private route off")
        return "Private route is off."
    }

    /** Public Wi-Fi usually shows a sign-in page; that's the sign to go private by itself. */
    fun shouldAutoOn(c: Context): Boolean = runCatching {
        val cm = c.getSystemService(ConnectivityManager::class.java)
        val caps = cm.getNetworkCapabilities(cm.activeNetwork) ?: return false
        caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) && caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_CAPTIVE_PORTAL)
    }.getOrDefault(false)

    fun status(): String = if (torOn) "Private route (Tor) is on." else "Private route is off; Atlas goes direct."
}
