package com.sheikh.orbit

import java.io.ByteArrayOutputStream
import java.util.zip.Inflater

/** Random access to a game file, wherever it is (a file, or a picked document). */
interface Reader : AutoCloseable {
    val size: Long
    /** Reads up to [len] bytes at [pos] into [buf]; returns how many it got. */
    fun read(pos: Long, buf: ByteArray, off: Int, len: Int): Int
}

class ChannelReader(private val ch: java.nio.channels.FileChannel, private val closer: AutoCloseable) : Reader {
    override val size: Long get() = ch.size()
    override fun read(pos: Long, buf: ByteArray, off: Int, len: Int): Int {
        var got = 0
        val bb = java.nio.ByteBuffer.wrap(buf, off, len)
        while (got < len) {
            val n = ch.read(bb, pos + got)
            if (n <= 0) break
            got += n
        }
        return got
    }
    override fun close() { try { ch.close() } catch (_: Exception) {}; try { closer.close() } catch (_: Exception) {} }
}

/** Title and picture of a PSP game, read from its PARAM.SFO and ICON0.PNG. */
class GameInfo(val title: String?, val id: String?, val icon: ByteArray?) {
    companion object {
        private const val SECTOR = 2048

        fun read(r: Reader, name: String): GameInfo? = try {
            val n = name.lowercase()
            when {
                n.endsWith(".pbp") -> fromPbp(r)
                n.endsWith(".cso") -> fromIso(CsoSectors(r))
                n.endsWith(".iso") -> fromIso(IsoSectors(r))
                else -> null
            }
        } catch (e: Exception) { null }

        private fun u32(b: ByteArray, o: Int) =
            (b[o].toLong() and 0xff) or ((b[o + 1].toLong() and 0xff) shl 8) or
            ((b[o + 2].toLong() and 0xff) shl 16) or ((b[o + 3].toLong() and 0xff) shl 24)
        private fun u16(b: ByteArray, o: Int) = (b[o].toInt() and 0xff) or ((b[o + 1].toInt() and 0xff) shl 8)

        fun fromPbp(r: Reader): GameInfo? {
            val h = ByteArray(40)
            if (r.read(0, h, 0, 40) < 40 || h[1] != 'P'.code.toByte() || h[2] != 'B'.code.toByte()) return null
            val off = LongArray(8) { u32(h, 8 + it * 4) }
            val sfoLen = (off[1] - off[0]).toInt()
            val iconLen = (off[2] - off[1]).toInt()
            val sfo = if (sfoLen in 20..65536) ByteArray(sfoLen).also { r.read(off[0], it, 0, sfoLen) } else null
            val icon = if (iconLen in 8..1_000_000) ByteArray(iconLen).also { r.read(off[1], it, 0, iconLen) } else null
            val p = sfo?.let { sfo(it) } ?: emptyMap()
            return GameInfo(p["TITLE"], p["DISC_ID"], icon?.takeIf { isPng(it) })
        }

        fun isPng(b: ByteArray) = b.size > 8 && b[1] == 'P'.code.toByte() && b[2] == 'N'.code.toByte()

        /** PARAM.SFO: a small key/value table. */
        fun sfo(b: ByteArray): Map<String, String> {
            if (b.size < 20 || b[1] != 'P'.code.toByte() || b[2] != 'S'.code.toByte()) return emptyMap()
            val keys = u32(b, 8).toInt(); val data = u32(b, 12).toInt(); val count = u32(b, 16).toInt()
            val out = HashMap<String, String>()
            for (i in 0 until count.coerceAtMost(64)) {
                val e = 20 + i * 16
                if (e + 16 > b.size) break
                val ko = keys + u16(b, e); val fmt = u16(b, e + 2); val len = u32(b, e + 4).toInt(); val dofs = data + u32(b, e + 12).toInt()
                var ke = ko; while (ke < b.size && b[ke] != 0.toByte()) ke++
                if (ko >= b.size) continue
                val key = String(b, ko, ke - ko, Charsets.US_ASCII)
                if (fmt == 0x0204 || fmt == 0x0004) {
                    var l = len.coerceAtMost(b.size - dofs).coerceAtLeast(0)
                    while (l > 0 && b[dofs + l - 1] == 0.toByte()) l--
                    out[key] = String(b, dofs, l, Charsets.UTF_8).trim()
                }
            }
            return out
        }

        fun fromIso(s: Sectors): GameInfo? {
            val pvd = s.sector(16) ?: return null
            if (String(pvd, 1, 5, Charsets.US_ASCII) != "CD001") return null
            val rootLba = u32(pvd, 156 + 2); val rootSize = u32(pvd, 156 + 10)
            val game = find(s, rootLba, rootSize, "PSP_GAME") ?: return null
            val sfoE = find(s, game.first, game.second, "PARAM.SFO")
            val iconE = find(s, game.first, game.second, "ICON0.PNG")
            val p = sfoE?.let { sfo(readExtent(s, it.first, it.second, 65536)) } ?: emptyMap()
            val icon = iconE?.let { readExtent(s, it.first, it.second, 1_000_000) }
            return GameInfo(p["TITLE"], p["DISC_ID"], icon?.takeIf { isPng(it) })
        }

        private fun readExtent(s: Sectors, lba: Long, size: Long, max: Int): ByteArray {
            val n = size.coerceAtMost(max.toLong()).toInt()
            val out = ByteArrayOutputStream(n)
            var left = n; var sec = lba
            while (left > 0) {
                val d = s.sector(sec) ?: break
                val k = minOf(left, SECTOR); out.write(d, 0, k); left -= k; sec++
            }
            return out.toByteArray()
        }

        /** Finds [want] in an ISO 9660 directory; returns its (sector, size). */
        private fun find(s: Sectors, lba: Long, size: Long, want: String): Pair<Long, Long>? {
            val sectors = ((size + SECTOR - 1) / SECTOR).coerceAtMost(64)
            for (k in 0 until sectors) {
                val d = s.sector(lba + k) ?: return null
                var o = 0
                while (o < SECTOR) {
                    val len = d[o].toInt() and 0xff
                    if (len == 0) break
                    val nameLen = d[o + 32].toInt() and 0xff
                    if (o + 33 + nameLen > SECTOR) break
                    val name = String(d, o + 33, nameLen, Charsets.US_ASCII).substringBefore(';')
                    if (name.equals(want, ignoreCase = true)) return Pair(u32(d, o + 2), u32(d, o + 10))
                    o += len
                }
            }
            return null
        }
    }
}

/** 2048-byte sectors of a disc image. */
interface Sectors { fun sector(n: Long): ByteArray? }

class IsoSectors(private val r: Reader) : Sectors {
    override fun sector(n: Long): ByteArray? {
        val b = ByteArray(2048)
        return if (r.read(n * 2048, b, 0, 2048) == 2048) b else null
    }
}

/** CSO: a disc image squeezed block by block with deflate. */
class CsoSectors(private val r: Reader) : Sectors {
    private val blockSize: Int
    private val align: Int
    private val total: Long
    init {
        val h = ByteArray(24)
        r.read(0, h, 0, 24)
        require(String(h, 0, 4, Charsets.US_ASCII) == "CISO")
        total = (h[8].toLong() and 0xff) or ((h[9].toLong() and 0xff) shl 8) or ((h[10].toLong() and 0xff) shl 16) or
            ((h[11].toLong() and 0xff) shl 24) or ((h[12].toLong() and 0xff) shl 32)
        blockSize = (h[16].toInt() and 0xff) or ((h[17].toInt() and 0xff) shl 8) or ((h[18].toInt() and 0xff) shl 16)
        align = h[21].toInt() and 0xff
        require(blockSize == 2048)
    }
    private fun idx(n: Long): Long {
        val b = ByteArray(4); r.read(24 + n * 4, b, 0, 4)
        return (b[0].toLong() and 0xff) or ((b[1].toLong() and 0xff) shl 8) or ((b[2].toLong() and 0xff) shl 16) or ((b[3].toLong() and 0xff) shl 24)
    }
    override fun sector(n: Long): ByteArray? {
        if (n * 2048 >= total) return null
        val a = idx(n); val b = idx(n + 1)
        val plain = (a and 0x80000000L) != 0L
        val start = (a and 0x7fffffffL) shl align
        val end = (b and 0x7fffffffL) shl align
        val len = (end - start).toInt().coerceIn(0, 4096)
        val raw = ByteArray(len); r.read(start, raw, 0, len)
        if (plain) return raw.copyOf(2048)
        val inf = Inflater(true)
        return try {
            inf.setInput(raw); val out = ByteArray(2048); inf.inflate(out); out
        } catch (e: Exception) { null } finally { inf.end() }
    }
}
