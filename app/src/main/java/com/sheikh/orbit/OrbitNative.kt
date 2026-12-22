package com.sheikh.orbit

/** The PSP itself, running in native code. */
object OrbitNative {
    init { System.loadLibrary("orbit") }

    /** Decrypts the update file. Returns "ok|version|files" or "error|message". */
    external fun unpack(pbpPath: String, outDir: String): String
    external fun boot(flash0Dir: String, model: Int): Boolean
    /** Runs one 1/60 s frame and copies the screen. 0 running, 1 stopped, 2 not started. */
    external fun frame(pixels: IntArray): Int
    external fun setInput(buttons: Int, analogX: Int, analogY: Int)
    external fun log(): String
    external fun stopReason(): String
    external fun inGame(): Boolean
    /** Leaves a note in [path] if native code crashes in this process. */
    external fun installCrashHandler(path: String)
    /** Every system log line is also written to this file at once. */
    external fun setLogFile(path: String)
    /** Automatic tests only. */
    external fun testCrash()
}

/** PSP button bits, as the hardware reports them. */
object Psp {
    const val SELECT = 0x1
    const val START = 0x8
    const val UP = 0x10
    const val RIGHT = 0x20
    const val DOWN = 0x40
    const val LEFT = 0x80
    const val L = 0x100
    const val R = 0x200
    const val TRIANGLE = 0x1000
    const val CIRCLE = 0x2000
    const val CROSS = 0x4000
    const val SQUARE = 0x8000
    const val HOME = 0x10000
}

/** Everything that presses PSP buttons ends up here; the PSP thread reads it every frame. */
object Input {
    @Volatile var touch = 0
    @Volatile var keys = 0
    @Volatile var analogX = 128
    @Volatile var analogY = 128
    /** True while a game (not the XMB) runs. Written by the PSP thread. */
    @Volatile var inGame = false

    private val queue = java.util.concurrent.ConcurrentLinkedQueue<Int>()
    // Only the PSP thread touches these.
    private var cur = 0
    private var curEnd = 0L
    private var gapEnd = 0L

    /** A short press, for touch gestures in the XMB. Presses queue up so fast swipes are not lost. */
    fun tap(bits: Int) { if (queue.size < 12) queue.add(bits) }

    /** Called by the PSP thread once a frame. */
    fun buttons(): Int {
        val now = System.nanoTime()
        if (cur != 0 && now >= curEnd) { cur = 0; gapEnd = now + 45_000_000L }
        if (cur == 0 && now >= gapEnd) {
            val n = queue.poll()
            if (n != null) { cur = n; curEnd = now + 80_000_000L }
        }
        return touch or keys or cur
    }
}
