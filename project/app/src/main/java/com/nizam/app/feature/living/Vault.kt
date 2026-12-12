package com.nizam.app.feature.living

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper

/**
 * The living brain's store: one hidden, linked vault under everything Atlas does.
 *
 * Every thing Atlas meets (a person, a place, a project, a day, a file, an app, something it learned)
 * is a node. Nodes are joined by links that get stronger each time two things turn up together.
 * Nothing is ever deleted: old, unused nodes fade (their weight drops) and stop coming up, but a
 * question that names them brings them straight back. Beliefs are claims Atlas holds about the
 * user's life, each with a confidence and a way to test it.
 */
class Vault private constructor(c: Context) : SQLiteOpenHelper(c.applicationContext, "living_brain.db", null, 3) {

    data class Node(val id: Long, val kind: String, val name: String, val body: String, val weight: Double, val made: Long, val touched: Long, val uses: Int)
    data class Belief(val id: Long, val claim: String, val confidence: Double, val test: String, val evidence: String, val made: Long, val tested: Long)

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL("CREATE TABLE IF NOT EXISTS nodes(id INTEGER PRIMARY KEY AUTOINCREMENT, kind TEXT NOT NULL, name TEXT NOT NULL, " +
            "body TEXT NOT NULL DEFAULT '', weight REAL NOT NULL DEFAULT 1, made INTEGER NOT NULL, touched INTEGER NOT NULL, uses INTEGER NOT NULL DEFAULT 0, " +
            "UNIQUE(kind, name))")
        db.execSQL("CREATE TABLE IF NOT EXISTS links(a INTEGER NOT NULL, b INTEGER NOT NULL, kind TEXT NOT NULL DEFAULT 'with', weight REAL NOT NULL DEFAULT 1, " +
            "touched INTEGER NOT NULL, PRIMARY KEY(a, b, kind))")
        db.execSQL("CREATE INDEX IF NOT EXISTS links_b ON links(b)")
        db.execSQL("CREATE VIRTUAL TABLE IF NOT EXISTS nodes_fts USING fts4(name, body)")
        db.execSQL("CREATE TABLE IF NOT EXISTS beliefs(id INTEGER PRIMARY KEY AUTOINCREMENT, claim TEXT NOT NULL UNIQUE, confidence REAL NOT NULL, " +
            "test TEXT NOT NULL DEFAULT '', evidence TEXT NOT NULL DEFAULT '', made INTEGER NOT NULL, tested INTEGER NOT NULL DEFAULT 0)")
        db.execSQL("CREATE TABLE IF NOT EXISTS log(id INTEGER PRIMARY KEY AUTOINCREMENT, kind TEXT NOT NULL, text TEXT NOT NULL, at INTEGER NOT NULL)")
        db.execSQL("CREATE TABLE IF NOT EXISTS kv(k TEXT PRIMARY KEY, v TEXT NOT NULL)")
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) { onCreate(db) }

    companion object {
        @Volatile private var one: Vault? = null
        fun of(c: Context): Vault = one ?: synchronized(this) { one ?: Vault(c).also { one = it } }
        val KINDS = listOf("person", "place", "project", "day", "topic", "file", "app", "learned", "said", "did", "pattern", "goal", "skill", "site", "watch", "advice", "strategy")
    }

    private fun now() = System.currentTimeMillis()

    /** The node for this thing, made if new. Touching it makes it stronger and fresher. */
    @Synchronized fun touch(kind: String, name: String, body: String = "", boost: Double = 0.3): Long {
        val n = name.trim().take(160)
        if (n.isBlank()) return -1
        val db = writableDatabase
        db.rawQuery("SELECT id, body FROM nodes WHERE kind=? AND name=? COLLATE NOCASE", arrayOf(kind, n)).use { cur ->
            if (cur.moveToFirst()) {
                val id = cur.getLong(0)
                val old = cur.getString(1)
                val merged = if (body.isBlank() || old.contains(body.take(80))) old else (old + "\n" + body).takeLast(4000).trim()
                db.execSQL("UPDATE nodes SET weight=MIN(weight+?, 50), touched=?, uses=uses+1, body=? WHERE id=?", arrayOf<Any>(boost, now(), merged, id))
                db.execSQL("DELETE FROM nodes_fts WHERE docid=?", arrayOf<Any>(id))
                db.execSQL("INSERT INTO nodes_fts(docid, name, body) VALUES(?,?,?)", arrayOf<Any>(id, n, merged))
                return id
            }
        }
        val id = db.insert("nodes", null, ContentValues().apply {
            put("kind", kind); put("name", n); put("body", body.take(4000)); put("weight", 1.0); put("made", now()); put("touched", now()); put("uses", 1)
        })
        if (id > 0) db.execSQL("INSERT INTO nodes_fts(docid, name, body) VALUES(?,?,?)", arrayOf<Any>(id, n, body.take(4000)))
        return id
    }

    @Synchronized fun link(a: Long, b: Long, kind: String = "with", boost: Double = 0.5) {
        if (a <= 0 || b <= 0 || a == b) return
        val (x, y) = if (a < b) a to b else b to a
        val db = writableDatabase
        val n = db.compileStatement("UPDATE links SET weight=MIN(weight+?, 50), touched=? WHERE a=? AND b=? AND kind=?").use { st ->
            st.bindDouble(1, boost); st.bindLong(2, now()); st.bindLong(3, x); st.bindLong(4, y); st.bindString(5, kind); st.executeUpdateDelete()
        }
        if (n == 0) db.insertWithOnConflict("links", null, ContentValues().apply { put("a", x); put("b", y); put("kind", kind); put("weight", 1.0); put("touched", now()) }, SQLiteDatabase.CONFLICT_IGNORE)
    }

    private fun node(cur: android.database.Cursor) = Node(cur.getLong(0), cur.getString(1), cur.getString(2), cur.getString(3), cur.getDouble(4), cur.getLong(5), cur.getLong(6), cur.getInt(7))
    private val COLS = "id, kind, name, body, weight, made, touched, uses"

    fun get(id: Long): Node? = readableDatabase.rawQuery("SELECT $COLS FROM nodes WHERE id=?", arrayOf(id.toString())).use { if (it.moveToFirst()) node(it) else null }
    fun find(kind: String, name: String): Node? = readableDatabase.rawQuery("SELECT $COLS FROM nodes WHERE kind=? AND name=? COLLATE NOCASE", arrayOf(kind, name)).use { if (it.moveToFirst()) node(it) else null }

    fun ofKind(kind: String, limit: Int = 50): List<Node> = readableDatabase.rawQuery("SELECT $COLS FROM nodes WHERE kind=? ORDER BY touched DESC LIMIT $limit", arrayOf(kind)).use { cur ->
        buildList { while (cur.moveToNext()) add(node(cur)) }
    }

    /** Full-text matches, strongest and freshest first. */
    fun search(words: String, limit: Int = 12): List<Node> {
        val terms = words.lowercase().split(Regex("[^\\p{L}\\p{N}]+")).filter { it.length > 2 && it !in STOP }.distinct().take(8)
        if (terms.isEmpty()) return emptyList()
        val q = terms.joinToString(" OR ") { "$it*" }
        return runCatching {
            readableDatabase.rawQuery("SELECT n.id, n.kind, n.name, n.body, n.weight, n.made, n.touched, n.uses FROM nodes_fts f JOIN nodes n ON n.id=f.docid " +
                "WHERE nodes_fts MATCH ? ORDER BY n.weight DESC, n.touched DESC LIMIT $limit", arrayOf(q)).use { cur -> buildList { while (cur.moveToNext()) add(node(cur)) } }
        }.getOrDefault(emptyList())
    }

    /** What a node is joined to, strongest first. */
    fun neighbours(id: Long, limit: Int = 8): List<Pair<Node, Double>> =
        readableDatabase.rawQuery("SELECT n.id, n.kind, n.name, n.body, n.weight, n.made, n.touched, n.uses, l.weight FROM links l JOIN nodes n ON n.id = CASE WHEN l.a=? THEN l.b ELSE l.a END " +
            "WHERE l.a=? OR l.b=? ORDER BY l.weight DESC LIMIT $limit", arrayOf(id.toString(), id.toString(), id.toString())).use { cur ->
            buildList { while (cur.moveToNext()) add(node(cur) to cur.getDouble(8)) }
        }

    /** Old things fade a little each night; nothing is deleted. */
    fun fade(factor: Double = 0.97) {
        val weekAgo = now() - 7L * 86_400_000
        writableDatabase.execSQL("UPDATE nodes SET weight=MAX(weight*?, 0.05) WHERE touched<?", arrayOf<Any>(factor, weekAgo))
        writableDatabase.execSQL("UPDATE links SET weight=MAX(weight*?, 0.05) WHERE touched<?", arrayOf<Any>(factor, weekAgo))
    }

    /** Two nodes that are the same thing under two spellings become one; the links move across. */
    @Synchronized fun merge(keep: Long, gone: Long) {
        if (keep == gone) return
        val db = writableDatabase
        val g = get(gone) ?: return
        db.beginTransaction()
        try {
            db.execSQL("UPDATE OR IGNORE links SET a=? WHERE a=?", arrayOf<Any>(keep, gone))
            db.execSQL("UPDATE OR IGNORE links SET b=? WHERE b=?", arrayOf<Any>(keep, gone))
            db.execSQL("DELETE FROM links WHERE a=? OR b=?", arrayOf<Any>(gone, gone))
            db.execSQL("UPDATE nodes SET body=substr(body || char(10) || ?, -4000), weight=weight+?, uses=uses+? WHERE id=?", arrayOf<Any>(g.body, g.weight, g.uses, keep))
            // the old name is kept as a faded alias so a search for it still finds the thing
            db.execSQL("UPDATE nodes SET kind='alias', body=?, weight=0.05 WHERE id=?", arrayOf<Any>("same as #$keep", gone))
            db.setTransactionSuccessful()
        } finally { db.endTransaction() }
    }

    @Synchronized fun belief(claim: String, confidence: Double, test: String, evidence: String = "") {
        val db = writableDatabase
        val c = claim.trim().take(300)
        val n = db.compileStatement("UPDATE beliefs SET confidence=(confidence+?)/2, evidence=substr(evidence || char(10) || ?, -2000) WHERE claim=?").use { st ->
            st.bindDouble(1, confidence); st.bindString(2, evidence.take(300)); st.bindString(3, c); st.executeUpdateDelete()
        }
        if (n == 0) db.insertWithOnConflict("beliefs", null, ContentValues().apply {
            put("claim", c); put("confidence", confidence); put("test", test.take(300)); put("evidence", evidence.take(600)); put("made", now()); put("tested", 0L)
        }, SQLiteDatabase.CONFLICT_IGNORE)
    }

    fun beliefs(limit: Int = 40): List<Belief> = readableDatabase.rawQuery("SELECT id, claim, confidence, test, evidence, made, tested FROM beliefs ORDER BY confidence DESC LIMIT $limit", null).use { cur ->
        buildList { while (cur.moveToNext()) add(Belief(cur.getLong(0), cur.getString(1), cur.getDouble(2), cur.getString(3), cur.getString(4), cur.getLong(5), cur.getLong(6))) }
    }

    fun tested(id: Long, confidence: Double, evidence: String) {
        writableDatabase.execSQL("UPDATE beliefs SET confidence=?, tested=?, evidence=substr(evidence || char(10) || ?, -2000) WHERE id=?", arrayOf<Any>(confidence.coerceIn(0.0, 1.0), now(), evidence.take(300), id))
    }

    fun log(kind: String, text: String) {
        writableDatabase.execSQL("INSERT INTO log(kind, text, at) VALUES(?,?,?)", arrayOf<Any>(kind, text.take(2000), now()))
    }

    fun logs(kind: String? = null, limit: Int = 30): List<Triple<String, String, Long>> =
        readableDatabase.rawQuery(if (kind == null) "SELECT kind, text, at FROM log ORDER BY at DESC LIMIT $limit" else "SELECT kind, text, at FROM log WHERE kind=? ORDER BY at DESC LIMIT $limit",
            if (kind == null) null else arrayOf(kind)).use { cur -> buildList { while (cur.moveToNext()) add(Triple(cur.getString(0), cur.getString(1), cur.getLong(2))) } }

    fun put(k: String, v: String) { writableDatabase.execSQL("INSERT OR REPLACE INTO kv(k, v) VALUES(?,?)", arrayOf<Any>(k, v)) }
    fun value(k: String): String? = readableDatabase.rawQuery("SELECT v FROM kv WHERE k=?", arrayOf(k)).use { if (it.moveToFirst()) it.getString(0) else null }

    fun count(table: String = "nodes"): Long = readableDatabase.rawQuery("SELECT COUNT(*) FROM $table", null).use { if (it.moveToFirst()) it.getLong(0) else 0 }

    /** Pairs of nodes of one kind whose names are near-identical, for the nightly merge. */
    fun nearDuplicates(kind: String, limit: Int = 300): List<Pair<Node, Node>> {
        val list = ofKind(kind, limit)
        val out = mutableListOf<Pair<Node, Node>>()
        for (i in list.indices) for (j in i + 1 until list.size) {
            val a = list[i].name.lowercase().replace(Regex("[^\\p{L}\\p{N}]"), "")
            val b = list[j].name.lowercase().replace(Regex("[^\\p{L}\\p{N}]"), "")
            if (a.length > 3 && (a == b || (a.length > 6 && (a.startsWith(b) || b.startsWith(a)) && kotlin.math.abs(a.length - b.length) <= 3))) out += list[i] to list[j]
        }
        return out
    }
}

internal val STOP = setOf("the", "and", "for", "you", "your", "with", "that", "this", "what", "from", "have", "are", "was", "but", "not", "can", "how",
    "why", "who", "when", "where", "will", "would", "could", "should", "about", "into", "just", "like", "get", "got", "please", "atlas", "make", "want",
    "need", "tell", "show", "give", "some", "any", "all", "there", "their", "them", "they", "then", "than", "also", "kya", "hai", "aur", "mujhe", "mera")
