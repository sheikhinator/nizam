package com.sheikhinator.seal.ai

import org.json.JSONObject
import java.io.File

/** CLIP's byte-level BPE tokenizer, enough to turn a search phrase into token ids. */
class ClipTokenizer(vocabFile: File, mergesFile: File) {
    private val encoder = HashMap<String, Int>(60000)
    private val ranks = HashMap<String, Int>(60000)
    private val byteEnc = arrayOfNulls<String>(256)
    private val cache = HashMap<String, List<String>>()
    private val pat = Regex(
        """<\|startoftext\|>|<\|endoftext\|>|'s|'t|'re|'ve|'m|'ll|'d|[\p{L}]+|[\p{N}]|[^\s\p{L}\p{N}]+""",
        RegexOption.IGNORE_CASE,
    )

    init {
        val o = JSONObject(vocabFile.readText())
        val keys = o.keys()
        while (keys.hasNext()) {
            val k = keys.next()
            encoder[k] = o.getInt(k)
        }
        val lines = mergesFile.readLines()
        val count = 49152 - 256 - 2
        for (i in 1 until minOf(lines.size, count + 1)) {
            val l = lines[i].trim()
            if (l.isNotEmpty()) ranks[l] = i - 1
        }
        val bs = ArrayList<Int>()
        bs += ('!'.code..'~'.code)
        bs += ('¡'.code..'¬'.code)
        bs += ('®'.code..'ÿ'.code)
        val cs = ArrayList(bs)
        var n = 0
        for (b in 0 until 256) if (b !in bs) {
            bs += b
            cs += 256 + n
            n++
        }
        for (i in bs.indices) byteEnc[bs[i]] = String(Character.toChars(cs[i]))
    }

    private fun bpe(token: String): List<String> {
        cache[token]?.let { return it }
        val chars = token.codePoints().toArray().map { String(Character.toChars(it)) }
        var word = chars.dropLast(1) + (chars.last() + "</w>")
        while (word.size > 1) {
            var best = -1
            var bestRank = Int.MAX_VALUE
            for (i in 0 until word.size - 1) {
                val r = ranks[word[i] + " " + word[i + 1]] ?: continue
                if (r < bestRank) {
                    bestRank = r
                    best = i
                }
            }
            if (best < 0) break
            val a = word[best]
            val b = word[best + 1]
            val out = ArrayList<String>(word.size)
            var i = 0
            while (i < word.size) {
                if (i < word.size - 1 && word[i] == a && word[i + 1] == b) {
                    out += a + b
                    i += 2
                } else {
                    out += word[i]
                    i++
                }
            }
            word = out
        }
        cache[token] = word
        return word
    }

    fun encode(text: String): LongArray {
        val clean = text.trim().split(Regex("\\s+")).joinToString(" ").lowercase()
        val ids = ArrayList<Long>()
        ids += 49406L
        for (m in pat.findAll(clean)) {
            val t = m.value.toByteArray(Charsets.UTF_8).joinToString("") { byteEnc[it.toInt() and 0xff]!! }
            if (t.isEmpty()) continue
            for (piece in bpe(t)) encoder[piece]?.let { ids += it.toLong() }
            if (ids.size >= 76) break
        }
        val capped = ids.take(76).toMutableList()
        capped += 49407L
        return capped.toLongArray()
    }
}
