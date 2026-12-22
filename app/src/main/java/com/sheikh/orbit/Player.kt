package com.sheikh.orbit

import android.view.Surface

/** The game player: PPSSPP's core, run by our own small native frontend (liborbitplay). */
object Player {
    init { System.loadLibrary("orbitplay") }

    external fun setLogFile(path: String)
    /** Starts the core on its own thread. [options] is "key=value" lines. [gameFd] is an already
     *  open game file (picked from a folder) that the core reads under the name [game], or -1. */
    external fun start(core: String, system: String, save: String, game: String, gameFd: Int, options: String, nickname: String): Boolean
    external fun setSurface(surface: Surface?)
    external fun setPaused(paused: Boolean)
    external fun setInput(bits: Int, x: Int, y: Int)
    external fun setStretch(stretch: Boolean)
    /** 1 = normal; 2 or 3 = fast forward (sound off while it's on). */
    external fun setSpeed(speed: Int)
    external fun setSharpen(on: Boolean)
    external fun setOption(key: String, value: String)
    /** "ok|" or "error|why". */
    external fun saveState(path: String): String
    external fun loadState(path: String): String
    /** "phase|frames|pictures|fps*10|why|note". Phase: 0 starting, 1 running, 2 failed, 3 the game shut down. */
    external fun status(): String
    external fun log(): String
    external fun addLog(line: String)

    class Status(val phase: Int, val frames: Long, val pictures: Long, val fps: Float, val why: String, val note: String)

    fun readStatus(): Status {
        val f = status().split('|')
        return Status(f.getOrNull(0)?.toIntOrNull() ?: 0, f.getOrNull(1)?.toLongOrNull() ?: 0,
            f.getOrNull(2)?.toLongOrNull() ?: 0, (f.getOrNull(3)?.toIntOrNull() ?: 0) / 10f,
            f.getOrNull(4) ?: "", f.getOrNull(5) ?: "")
    }
}
