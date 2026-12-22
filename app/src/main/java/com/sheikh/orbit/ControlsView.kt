package com.sheikh.orbit

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.os.SystemClock
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.hypot

/**
 * Everything you touch. In the XMB the whole screen takes gestures; in a game it shows
 * thin outline buttons that fade when you stop touching them.
 */
class ControlsView(context: Context) : View(context) {

    enum class Kind { DPAD, BUTTON, STICK, PILL, SHOULDER }

    /** One on-screen control. x and y are fractions of the screen; r is a fraction of its height. */
    class Ctl(val id: String, val kind: Kind, val bits: Int, val label: String,
              var x: Float, var y: Float, var r: Float)

    enum class ButtonMode { AUTO, ALWAYS, NEVER }

    private val dp = resources.displayMetrics.density
    val controls = mutableListOf<Ctl>()
    var buttonMode = ButtonMode.AUTO
    var editMode = false
        set(v) { field = v; selected = null; invalidate() }
    var onPanel: (() -> Unit)? = null
    var onEditDone: (() -> Unit)? = null
    /** On the game screen hidden buttons mean touch does nothing (a gamepad or the triggers play). */
    var inGameScreen = false

    private val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 1.6f * dp }
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val label = Paint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.CENTER; textSize = 11f * dp }
    private val path = Path()
    private val rect = RectF()

    // Touch state.
    private val owner = HashMap<Int, Ctl>()        // pointer id -> control it holds
    private val pressedBits = HashMap<Int, Int>()  // pointer id -> bits it presses
    private var stickId = -1
    private var stickOx = 0f; private var stickOy = 0f; private var stickKx = 0f; private var stickKy = 0f
    private var lastTouch = 0L
    private var selected: Ctl? = null
    private var dragDx = 0f; private var dragDy = 0f

    // XMB gestures.
    private var gDownX = 0f; private var gDownY = 0f; private var gStepX = 0f; private var gStepY = 0f
    private var gMoved = false; private var gLong = false; private var gEdge = false; private var gSteps = 0
    private var gActive = false
    private val longPress = Runnable {
        if (gActive && !gMoved) { gLong = true; Input.tap(Psp.TRIANGLE); haptic() }
    }

    // Three fingers held for 2 seconds opens the hidden panel.
    private var threeDown = false
    private val openPanel = Runnable { if (threeDown) { haptic(); onPanel?.invoke() } }

    init { resetLayout() }

    fun resetLayout() {
        controls.clear()
        controls += Ctl("dpad", Kind.DPAD, 0, "", 0.13f, 0.60f, 0.16f)
        controls += Ctl("stick", Kind.STICK, 0, "", 0.27f, 0.82f, 0.11f)
        controls += Ctl("triangle", Kind.BUTTON, Psp.TRIANGLE, "", 0.875f, 0.44f, 0.068f)
        controls += Ctl("circle", Kind.BUTTON, Psp.CIRCLE, "", 0.935f, 0.60f, 0.068f)
        controls += Ctl("cross", Kind.BUTTON, Psp.CROSS, "", 0.875f, 0.76f, 0.068f)
        controls += Ctl("square", Kind.BUTTON, Psp.SQUARE, "", 0.815f, 0.60f, 0.068f)
        controls += Ctl("select", Kind.PILL, Psp.SELECT, "SELECT", 0.44f, 0.93f, 0.04f)
        controls += Ctl("start", Kind.PILL, Psp.START, "START", 0.56f, 0.93f, 0.04f)
        controls += Ctl("l", Kind.SHOULDER, Psp.L, "L", 0.07f, 0.09f, 0.06f)
        controls += Ctl("r", Kind.SHOULDER, Psp.R, "R", 0.93f, 0.09f, 0.06f)
        invalidate()
    }

    fun save(): String = controls.joinToString(";") { "${it.id}:${it.x}:${it.y}:${it.r}" }

    fun load(s: String?) {
        if (s.isNullOrEmpty()) return
        for (part in s.split(';')) {
            val f = part.split(':')
            if (f.size != 4) continue
            val c = controls.firstOrNull { it.id == f[0] } ?: continue
            c.x = f[1].toFloatOrNull() ?: c.x
            c.y = f[2].toFloatOrNull() ?: c.y
            c.r = f[3].toFloatOrNull() ?: c.r
        }
        invalidate()
    }

    private fun showButtons(): Boolean = editMode || when (buttonMode) {
        ButtonMode.ALWAYS -> true
        ButtonMode.NEVER -> false
        ButtonMode.AUTO -> Input.inGame
    }

    private fun haptic() { performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP) }

    private fun cx(c: Ctl) = c.x * width
    private fun cy(c: Ctl) = c.y * height
    private fun rad(c: Ctl) = c.r * height

    private fun hit(x: Float, y: Float): Ctl? {
        var best: Ctl? = null; var bestD = Float.MAX_VALUE
        for (c in controls) {
            val d = hypot(x - cx(c), y - cy(c))
            val reach = rad(c) * if (c.kind == Kind.PILL) 2.6f else 1.25f
            if (d < reach && d < bestD) { best = c; bestD = d }
        }
        return best
    }

    private fun dpadBits(c: Ctl, x: Float, y: Float): Int {
        val dx = x - cx(c); val dy = y - cy(c)
        if (hypot(dx, dy) < rad(c) * 0.18f) return 0
        val a = Math.toDegrees(atan2(-dy.toDouble(), dx.toDouble())).let { if (it < 0) it + 360 else it }
        // Eight slices, so diagonals press two directions like a real d-pad rocks.
        return when {
            a < 22.5 || a >= 337.5 -> Psp.RIGHT
            a < 67.5 -> Psp.RIGHT or Psp.UP
            a < 112.5 -> Psp.UP
            a < 157.5 -> Psp.UP or Psp.LEFT
            a < 202.5 -> Psp.LEFT
            a < 247.5 -> Psp.LEFT or Psp.DOWN
            a < 292.5 -> Psp.DOWN
            else -> Psp.DOWN or Psp.RIGHT
        }
    }

    private fun publish() {
        var b = 0
        for (v in pressedBits.values) b = b or v
        val newly = b and Input.touch.inv()
        Input.touch = b
        if (newly != 0) haptic()
    }

    // ---- edit toolbar (only in edit mode) ----
    private val tbMinus = RectF(); private val tbPlus = RectF(); private val tbDone = RectF(); private val tbReset = RectF()

    private fun layoutToolbar() {
        val w = 64 * dp; val h = 34 * dp; val top = 10 * dp; val mid = width / 2f
        tbReset.set(mid - 2 * w - 12 * dp, top, mid - w - 12 * dp, top + h)
        tbMinus.set(mid - w - 4 * dp, top, mid - 4 * dp, top + h)
        tbPlus.set(mid + 4 * dp, top, mid + w + 4 * dp, top + h)
        tbDone.set(mid + w + 12 * dp, top, mid + 2 * w + 12 * dp, top + h)
    }

    override fun onTouchEvent(e: MotionEvent): Boolean {
        lastTouch = SystemClock.uptimeMillis()
        // Three-finger hold.
        if (e.pointerCount >= 3 && !threeDown && !editMode) {
            threeDown = true
            postDelayed(openPanel, 2000)
            releaseAll()
            return true
        }
        if (threeDown) {
            if (e.actionMasked == MotionEvent.ACTION_UP || e.actionMasked == MotionEvent.ACTION_CANCEL ||
                (e.actionMasked == MotionEvent.ACTION_POINTER_UP && e.pointerCount <= 3)) {
                threeDown = false
                removeCallbacks(openPanel)
            }
            return true
        }
        if (editMode) return editTouch(e)
        if (showButtons()) gameTouch(e) else if (!inGameScreen) xmbTouch(e)
        invalidate()
        return true
    }

    private fun releaseAll() {
        owner.clear(); pressedBits.clear(); stickId = -1
        Input.touch = 0; Input.analogX = 128; Input.analogY = 128
        gActive = false; removeCallbacks(longPress)
        invalidate()
    }

    // ---- in game: the buttons ----
    private fun gameTouch(e: MotionEvent) {
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN, MotionEvent.ACTION_POINTER_DOWN -> {
                val i = e.actionIndex; val id = e.getPointerId(i); val x = e.getX(i); val y = e.getY(i)
                var c = hit(x, y)
                // Anywhere in the lower left that isn't the d-pad starts the floating stick.
                if (c == null && x < width * 0.45f && y > height * 0.35f && stickId == -1) c = controls.first { it.id == "stick" }
                if (c != null) {
                    owner[id] = c
                    if (c.kind == Kind.STICK) {
                        stickId = id; stickOx = x; stickOy = y; stickKx = x; stickKy = y
                    }
                    pointerMoved(id, c, x, y)
                }
            }
            MotionEvent.ACTION_MOVE -> {
                for (i in 0 until e.pointerCount) {
                    val id = e.getPointerId(i); val c = owner[id] ?: continue
                    val x = e.getX(i); val y = e.getY(i)
                    // Fingers can slide between face buttons, like rolling a thumb on a real PSP.
                    if (c.kind == Kind.BUTTON) {
                        val n = hit(x, y)
                        if (n != null && n.kind == Kind.BUTTON && n !== c) owner[id] = n
                    }
                    pointerMoved(id, owner[id]!!, x, y)
                }
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_POINTER_UP, MotionEvent.ACTION_CANCEL -> {
                val id = e.getPointerId(e.actionIndex)
                if (e.actionMasked == MotionEvent.ACTION_CANCEL) { releaseAll(); return }
                owner.remove(id); pressedBits.remove(id)
                if (id == stickId) { stickId = -1; Input.analogX = 128; Input.analogY = 128 }
                publish()
            }
        }
    }

    private fun pointerMoved(id: Int, c: Ctl, x: Float, y: Float) {
        when (c.kind) {
            Kind.DPAD -> pressedBits[id] = dpadBits(c, x, y)
            Kind.STICK -> {
                val r = rad(c)
                var dx = x - stickOx; var dy = y - stickOy
                val d = hypot(dx, dy)
                if (d > r) { dx *= r / d; dy *= r / d }
                stickKx = stickOx + dx; stickKy = stickOy + dy
                Input.analogX = (128 + dx / r * 127).toInt().coerceIn(0, 255)
                Input.analogY = (128 + dy / r * 127).toInt().coerceIn(0, 255)
            }
            else -> pressedBits[id] = c.bits
        }
        publish()
    }

    // ---- in the XMB: gestures ----
    private fun xmbTouch(e: MotionEvent) {
        val step = 64 * dp
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                // The shoulder areas still work as L and R in the XMB.
                val c = hit(e.x, e.y)
                if (c != null && c.kind == Kind.SHOULDER) {
                    owner[e.getPointerId(0)] = c; pressedBits[e.getPointerId(0)] = c.bits; publish(); return
                }
                gActive = true; gMoved = false; gLong = false; gSteps = 0
                gDownX = e.x; gDownY = e.y; gStepX = e.x; gStepY = e.y
                gEdge = e.x < 28 * dp
                postDelayed(longPress, 480)
            }
            MotionEvent.ACTION_MOVE -> {
                if (!gActive) return
                if (hypot(e.x - gDownX, e.y - gDownY) > 14 * dp) { gMoved = true; removeCallbacks(longPress) }
                if (gEdge || gLong) return
                // Content follows your finger: drag left to move right along the XMB, drag up to go down.
                val dx = e.x - gStepX; val dy = e.y - gStepY
                if (abs(dx) >= step && abs(dx) > abs(dy)) {
                    Input.tap(if (dx < 0) Psp.RIGHT else Psp.LEFT); gStepX = e.x; gStepY = e.y; gSteps++
                } else if (abs(dy) >= step * 0.75f && abs(dy) >= abs(dx)) {
                    Input.tap(if (dy < 0) Psp.DOWN else Psp.UP); gStepX = e.x; gStepY = e.y; gSteps++
                }
            }
            MotionEvent.ACTION_UP -> {
                if (owner.isNotEmpty()) { owner.clear(); pressedBits.clear(); publish(); return }
                if (!gActive) return
                gActive = false; removeCallbacks(longPress)
                val dx = e.x - gDownX; val dy = e.y - gDownY
                when {
                    gLong -> {}
                    !gMoved -> { Input.tap(Psp.CROSS); haptic() }
                    gEdge && dx > 56 * dp && abs(dx) > abs(dy) -> { Input.tap(Psp.CIRCLE); haptic() }
                    gSteps == 0 && abs(dx) > 30 * dp && abs(dx) > abs(dy) -> Input.tap(if (dx < 0) Psp.RIGHT else Psp.LEFT)
                    gSteps == 0 && abs(dy) > 30 * dp -> Input.tap(if (dy < 0) Psp.DOWN else Psp.UP)
                }
            }
            MotionEvent.ACTION_CANCEL -> releaseAll()
        }
    }

    // ---- button editor ----
    private fun editTouch(e: MotionEvent): Boolean {
        layoutToolbar()
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                val x = e.x; val y = e.y
                when {
                    tbDone.contains(x, y) -> { editMode = false; onEditDone?.invoke(); return true }
                    tbReset.contains(x, y) -> { resetLayout(); return true }
                    tbMinus.contains(x, y) -> { selected?.let { it.r = (it.r * 0.88f).coerceAtLeast(0.03f) }; invalidate(); return true }
                    tbPlus.contains(x, y) -> { selected?.let { it.r = (it.r * 1.12f).coerceAtMost(0.3f) }; invalidate(); return true }
                }
                selected = hit(x, y)
                selected?.let { dragDx = cx(it) - x; dragDy = cy(it) - y }
            }
            MotionEvent.ACTION_MOVE -> selected?.let {
                it.x = ((e.x + dragDx) / width).coerceIn(0.02f, 0.98f)
                it.y = ((e.y + dragDy) / height).coerceIn(0.02f, 0.98f)
            }
        }
        invalidate()
        return true
    }

    // ---- drawing ----
    override fun onDraw(canvas: Canvas) {
        if (!showButtons()) { return }
        val idle = SystemClock.uptimeMillis() - lastTouch
        val alpha = when {
            editMode -> 1f
            idle < 3000 -> 1f
            idle < 3400 -> 1f - (idle - 3000) / 400f * 0.88f
            else -> 0.12f
        }
        if (!editMode && idle in 3000..3400) postInvalidateOnAnimation()
        else if (!editMode && idle < 3000) postInvalidateDelayed(3000 - idle)

        val held = Input.touch
        for (c in controls) {
            val x = cx(c); val y = cy(c); val r = rad(c)
            val sel = editMode && c === selected
            val a = (alpha * 255).toInt()
            stroke.color = if (sel) Color.argb(255, 120, 190, 255) else Color.argb((a * 0.85f).toInt(), 255, 255, 255)
            when (c.kind) {
                Kind.DPAD -> drawDpad(canvas, x, y, r, held, a)
                Kind.STICK -> {
                    val active = stickId != -1
                    val ox = if (active) stickOx else x; val oy = if (active) stickOy else y
                    stroke.color = Color.argb(if (active) 200 else (a * 0.5f).toInt(), 255, 255, 255)
                    canvas.drawCircle(ox, oy, r, stroke)
                    fill.color = Color.argb(if (active) 90 else (a * 0.25f).toInt(), 255, 255, 255)
                    canvas.drawCircle(if (active) stickKx else ox, if (active) stickKy else oy, r * 0.42f, fill)
                }
                Kind.BUTTON -> {
                    val on = held and c.bits != 0
                    if (on) { fill.color = Color.argb(60, 255, 255, 255); canvas.drawCircle(x, y, r, fill) }
                    canvas.drawCircle(x, y, r, stroke)
                    drawSymbol(canvas, c.bits, x, y, r * 0.45f, a)
                }
                Kind.PILL, Kind.SHOULDER -> {
                    val on = held and c.bits != 0
                    val hw = if (c.kind == Kind.PILL) r * 2.2f else r * 1.6f
                    val hh = if (c.kind == Kind.PILL) r * 0.75f else r * 0.8f
                    rect.set(x - hw, y - hh, x + hw, y + hh)
                    if (on) { fill.color = Color.argb(60, 255, 255, 255); canvas.drawRoundRect(rect, hh, hh, fill) }
                    canvas.drawRoundRect(rect, hh, hh, stroke)
                    label.color = Color.argb((a * 0.85f).toInt(), 255, 255, 255)
                    label.textSize = if (c.kind == Kind.PILL) hh * 0.95f else hh * 1.1f
                    canvas.drawText(c.label, x, y + label.textSize * 0.36f, label)
                }
            }
        }
        if (editMode) drawToolbar(canvas)
    }

    private fun drawDpad(canvas: Canvas, x: Float, y: Float, r: Float, held: Int, a: Int) {
        val arm = r * 0.36f
        // A plus shape outline, like the real d-pad.
        path.reset()
        path.moveTo(x - arm, y - r); path.lineTo(x + arm, y - r); path.lineTo(x + arm, y - arm)
        path.lineTo(x + r, y - arm); path.lineTo(x + r, y + arm); path.lineTo(x + arm, y + arm)
        path.lineTo(x + arm, y + r); path.lineTo(x - arm, y + r); path.lineTo(x - arm, y + arm)
        path.lineTo(x - r, y + arm); path.lineTo(x - r, y - arm); path.lineTo(x - arm, y - arm); path.close()
        canvas.drawPath(path, stroke)
        val dirs = listOf(Psp.UP to (0f to -1f), Psp.DOWN to (0f to 1f), Psp.LEFT to (-1f to 0f), Psp.RIGHT to (1f to 0f))
        for ((bit, v) in dirs) {
            val px = x + v.first * r * 0.66f; val py = y + v.second * r * 0.66f
            fill.color = if (held and bit != 0) Color.argb(220, 255, 255, 255) else Color.argb((a * 0.55f).toInt(), 255, 255, 255)
            val s = r * 0.14f
            path.reset()
            // Small arrow pointing outward.
            path.moveTo(px + v.first * s, py + v.second * s)
            path.lineTo(px - v.first * s + v.second * s, py - v.second * s + v.first * s)
            path.lineTo(px - v.first * s - v.second * s, py - v.second * s - v.first * s)
            path.close()
            canvas.drawPath(path, fill)
        }
    }

    private fun drawSymbol(canvas: Canvas, bits: Int, x: Float, y: Float, s: Float, a: Int) {
        val p = Paint(stroke).apply { strokeWidth = 2f * dp }
        when (bits) {
            Psp.TRIANGLE -> {
                p.color = Color.argb(a, 64, 224, 168)
                path.reset(); path.moveTo(x, y - s); path.lineTo(x + s * 0.95f, y + s * 0.7f); path.lineTo(x - s * 0.95f, y + s * 0.7f); path.close()
                canvas.drawPath(path, p)
            }
            Psp.CIRCLE -> { p.color = Color.argb(a, 255, 102, 102); canvas.drawCircle(x, y, s * 0.85f, p) }
            Psp.CROSS -> {
                p.color = Color.argb(a, 128, 170, 255)
                canvas.drawLine(x - s * 0.8f, y - s * 0.8f, x + s * 0.8f, y + s * 0.8f, p)
                canvas.drawLine(x + s * 0.8f, y - s * 0.8f, x - s * 0.8f, y + s * 0.8f, p)
            }
            Psp.SQUARE -> { p.color = Color.argb(a, 255, 140, 210); canvas.drawRect(x - s * 0.72f, y - s * 0.72f, x + s * 0.72f, y + s * 0.72f, p) }
        }
    }

    private fun drawToolbar(canvas: Canvas) {
        layoutToolbar()
        fill.color = Color.argb(150, 0, 0, 0)
        canvas.drawRect(0f, 0f, width.toFloat(), tbDone.bottom + 10 * dp, fill)
        label.textSize = 13f * dp
        for ((r, t) in listOf(tbReset to "Reset", tbMinus to "Smaller", tbPlus to "Bigger", tbDone to "Done")) {
            stroke.color = Color.argb(220, 255, 255, 255)
            canvas.drawRoundRect(r, 17 * dp, 17 * dp, stroke)
            label.color = Color.WHITE
            canvas.drawText(t, r.centerX(), r.centerY() + 4.5f * dp, label)
        }
        label.textSize = 12f * dp
        label.color = Color.argb(200, 255, 255, 255)
        canvas.drawText("Drag a button to move it. Tap one, then Smaller or Bigger.", width / 2f, height - 14 * dp, label)
    }

    /** Hardware buttons and triggers come through the activity; keep the buttons awake when they're used. */
    fun poke() { lastTouch = SystemClock.uptimeMillis(); invalidate() }

}
