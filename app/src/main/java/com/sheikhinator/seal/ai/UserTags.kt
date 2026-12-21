package com.sheikhinator.seal.ai

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import com.sheikhinator.seal.SealApp
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream

/** Tags you add yourself, and AI tags you removed. Kept encrypted with the vault key. */
class UserTags(private val app: SealApp) {
    private val added = HashMap<String, MutableList<String>>()
    private val hidden = HashMap<String, MutableSet<String>>()
    private var loaded = false

    var rev by mutableIntStateOf(0)
        private set

    @Synchronized
    private fun ensure() {
        if (loaded) return
        runCatching {
            val b = app.vault.loadSecret("tags") ?: return@runCatching
            DataInputStream(ByteArrayInputStream(b)).use { d ->
                if (d.readInt() != 1) return@runCatching
                repeat(d.readInt()) { val id = d.readUTF(); added[id] = MutableList(d.readInt()) { d.readUTF() } }
                repeat(d.readInt()) { val id = d.readUTF(); hidden[id] = MutableList(d.readInt()) { d.readUTF() }.toMutableSet() }
            }
        }
        loaded = true
    }

    @Synchronized
    private fun persist() {
        val bos = ByteArrayOutputStream()
        DataOutputStream(bos).use { d ->
            d.writeInt(1)
            d.writeInt(added.size)
            added.forEach { (id, l) -> d.writeUTF(id); d.writeInt(l.size); l.forEach { d.writeUTF(it) } }
            d.writeInt(hidden.size)
            hidden.forEach { (id, s) -> d.writeUTF(id); d.writeInt(s.size); s.forEach { d.writeUTF(it) } }
        }
        app.vault.saveSecret("tags", bos.toByteArray())
        rev++
    }

    @Synchronized fun addedTo(id: String): List<String> { ensure(); return added[id]?.toList() ?: emptyList() }

    @Synchronized fun hiddenOn(id: String): Set<String> { ensure(); return hidden[id]?.toSet() ?: emptySet() }

    /** Adds [tag] to [id]. False if it can't be used. */
    @Synchronized
    fun add(id: String, tag: String): Boolean {
        ensure()
        val t = Describer.cleanTag(tag) ?: return false
        hidden[id]?.removeAll { it.equals(t, true) }
        val l = added.getOrPut(id) { mutableListOf() }
        if (l.none { it.equals(t, true) }) l += t
        persist()
        return true
    }

    /** Removes [tag] from [id] for good, whether you or the AI added it. */
    @Synchronized
    fun remove(id: String, tag: String) {
        ensure()
        added[id]?.removeAll { it.equals(tag, true) }
        hidden.getOrPut(id) { mutableSetOf() } += tag.lowercase()
        persist()
    }

    @Synchronized
    fun forget(ids: Collection<String>) {
        ensure()
        var ch = false
        ids.forEach { if (added.remove(it) != null) ch = true; if (hidden.remove(it) != null) ch = true }
        if (ch) persist()
    }
}
