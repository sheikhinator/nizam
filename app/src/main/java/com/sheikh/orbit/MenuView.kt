package com.sheikh.orbit

import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.os.BatteryManager
import android.os.SystemClock
import android.view.HapticFeedbackConstants
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.roundToInt
import kotlin.math.sin

/** One line in a category. With [options] it opens a small chooser; otherwise [action] runs. */
class Item(var title: String, var sub: String = "", val entry: Entry? = null, val glyph: String = "",
           val options: List<String>? = null, var choice: Int = 0, val action: (Item) -> Unit = {})

class Category(val name: String, val glyph: Int, var items: List<Item> = emptyList()) { var sel = 0 }

/**
 * The Orbit menu: our own design. Categories run across the screen, their items down it,
 * over slowly turning rings of light whose colour follows the time of day.
 */
class MenuView(context: Context) : View(context) {

    val cats = ArrayList<Category>()
    var cat = 0
        private set
    var sounds: Sounds? = null
    /** Called when the selected item changes, so the activity can load pictures lazily. */
    var onChoose: ((Item) -> Unit)? = null

    private val dp = resources.displayMetrics.density
    private var catPos = 0f
    private var itemPos = 0f
    private var optOpen: Item? = null
    private var optSel = 0
    private var optAnim = 0f

    private val bg = Paint()
    private val ring = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val dot = Paint(Paint.ANTI_ALIAS_FLAG)
    private val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND }
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val text = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE; typeface = Typeface.create("sans-serif-light", Typeface.NORMAL) }
    private val bold = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE; typeface = Typeface.create("sans-serif", Typeface.NORMAL) }
    private val path = Path()
    private val rect = RectF()
    private val clock = SimpleDateFormat("EEE d MMM  HH:mm", Locale.getDefault())
    private val start = SystemClock.uptimeMillis()

    fun setCategory(i: Int, sound: Boolean = true) {
        val n = i.coerceIn(0, cats.size - 1)
        if (n != cat && sound) sounds?.side()
        cat = n; itemPos = cats[cat].sel.toFloat(); optOpen = null; chosen(); invalidate()
    }

    fun current(): Item? = cats.getOrNull(cat)?.let { it.items.getOrNull(it.sel) }

    fun refresh() { cats.forEach { it.sel = it.sel.coerceIn(0, (it.items.size - 1).coerceAtLeast(0)) }; invalidate() }

    private fun chosen() { current()?.let { onChoose?.invoke(it) } }

    // ---------------- moving around ----------------

    fun left() { if (optOpen != null) { closeOptions(false); return }; if (cat > 0) setCategory(cat - 1) }
    fun right() { if (optOpen != null) return; if (cat < cats.size - 1) setCategory(cat + 1) }
    fun up() {
        optOpen?.let { if (optSel > 0) { optSel--; sounds?.move(); invalidate() }; return }
        val c = cats[cat]; if (c.sel > 0) { c.sel--; sounds?.move(); chosen(); invalidate() }
    }
    fun down() {
        optOpen?.let { if (optSel < it.options!!.size - 1) { optSel++; sounds?.move(); invalidate() }; return }
        val c = cats[cat]; if (c.sel < c.items.size - 1) { c.sel++; sounds?.move(); chosen(); invalidate() }
    }
    fun confirm() {
        optOpen?.let { closeOptions(true); return }
        val it = current() ?: return
        if (it.options != null) { optOpen = it; optSel = it.choice; sounds?.open(); invalidate(); return }
        sounds?.open(); haptic(); it.action(it); invalidate()
    }
    fun back(): Boolean { if (optOpen != null) { closeOptions(false); return true }; return false }

    private fun closeOptions(take: Boolean) {
        val it = optOpen ?: return
        optOpen = null
        if (take && optSel != it.choice) { it.choice = optSel; it.sub = it.options!![optSel]; it.action(it) }
        if (take) sounds?.open() else sounds?.back()
        invalidate()
    }

    private fun haptic() { performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP) }

    fun key(code: Int): Boolean {
        when (code) {
            KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_BUTTON_L1, KeyEvent.KEYCODE_BUTTON_L2 -> left()
            KeyEvent.KEYCODE_DPAD_RIGHT, KeyEvent.KEYCODE_BUTTON_R1, KeyEvent.KEYCODE_BUTTON_R2 -> right()
            KeyEvent.KEYCODE_DPAD_UP -> up()
            KeyEvent.KEYCODE_DPAD_DOWN -> down()
            KeyEvent.KEYCODE_BUTTON_A, KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_BUTTON_START -> confirm()
            KeyEvent.KEYCODE_BUTTON_B -> back()
            else -> return false
        }
        return true
    }

    // ---------------- touch ----------------

    private var downX = 0f; private var downY = 0f; private var lastY = 0f; private var dragging = 0 // 1 across, 2 down
    private var dragAcc = 0f

    override fun onTouchEvent(e: MotionEvent): Boolean {
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> { downX = e.x; downY = e.y; lastY = e.y; dragging = 0; dragAcc = 0f }
            MotionEvent.ACTION_MOVE -> {
                val dx = e.x - downX; val dy = e.y - downY
                if (dragging == 0 && hypot(dx, dy) > 16 * dp) dragging = if (abs(dx) > abs(dy)) 1 else 2
                if (dragging == 2) {
                    dragAcc += e.y - lastY; lastY = e.y
                    val step = rowH()
                    while (dragAcc <= -step) { dragAcc += step; down() }
                    while (dragAcc >= step) { dragAcc -= step; up() }
                }
            }
            MotionEvent.ACTION_UP -> {
                val dx = e.x - downX
                when {
                    dragging == 1 -> if (dx < -40 * dp) right() else if (dx > 40 * dp) left()
                    dragging == 0 -> tap(e.x, e.y)
                }
            }
        }
        return true
    }

    private fun tap(x: Float, y: Float) {
        optOpen?.let { item ->
            // Tap an option to take it, anywhere else to close.
            val opts = item.options!!
            val (left, top) = optOrigin()
            if (x > left) {
                val i = ((y - top) / rowOpt()).toInt()
                if (i in opts.indices) { optSel = i; closeOptions(true); return }
            }
            closeOptions(false); return
        }
        // Category icons.
        if (y < catY() + 40 * dp && y > catY() - 50 * dp) {
            for (i in cats.indices) if (abs(x - catX(i)) < catGap() / 2) { if (i == cat) return; setCategory(i); return }
            return
        }
        // Items: tap the chosen one to open it, another one to choose it.
        val c = cats[cat]
        for (i in c.items.indices) {
            val iy = itemY(i)
            if (y > iy - rowH() / 2 && y < iy + rowH() / 2 && x > catX(cat) - 60 * dp) {
                if (i == c.sel) confirm() else { c.sel = i; sounds?.move(); chosen(); invalidate() }
                return
            }
        }
    }

    // ---------------- layout ----------------

    private fun catY() = height * 0.27f
    private fun catGap() = minOf(width * 0.16f, 150 * dp)
    private fun catX(i: Int) = width * 0.22f + (i - catPos) * catGap()
    private fun rowH() = 64 * dp
    private fun itemSlot() = catY() + 92 * dp
    private fun itemY(i: Int) = itemSlot() + (i - itemPos) * rowH() + (if (i < cats[cat].sel) -26 * dp else 0f)
    private fun rowOpt() = 46 * dp
    private fun optOrigin(): Pair<Float, Float> {
        val n = optOpen?.options?.size ?: 1
        return Pair(width * 0.66f, (height / 2f - n * rowOpt() / 2).coerceAtLeast(30 * dp))
    }

    // ---------------- drawing ----------------

    override fun onDraw(canvas: Canvas) {
        val t = (SystemClock.uptimeMillis() - start) / 1000f
        catPos += (cat - catPos) * 0.22f
        val sel = cats.getOrNull(cat)?.sel ?: 0
        itemPos += (sel - itemPos) * 0.25f
        optAnim += ((if (optOpen != null) 1f else 0f) - optAnim) * 0.3f

        drawBackground(canvas, t)
        drawStatus(canvas)
        if (cats.isEmpty()) { postInvalidateOnAnimation(); return }

        // Items of the current category.
        val c = cats[cat]
        val baseX = catX(cat) - 34 * dp
        for (i in c.items.indices) {
            val y = itemY(i)
            if (y < catY() + 30 * dp || y > height + rowH()) continue
            val it = c.items[i]
            val isSel = i == c.sel
            val fade = ((y - (catY() + 30 * dp)) / (60 * dp)).coerceIn(0f, 1f) * (1f - optAnim * 0.6f)
            val a = (255 * fade * (if (isSel) 1f else 0.62f)).toInt()
            val s = if (isSel) 1f else 0.78f
            drawTile(canvas, it, baseX, y, 40 * dp * s, a, isSel)
            text.textSize = (if (isSel) 19f else 16f) * dp
            text.color = Color.argb(a, 255, 255, 255)
            val tx = baseX + 52 * dp * s
            canvas.drawText(ellipsize(it.title, width - tx - 24 * dp - (if (optAnim > 0.05f) width * 0.34f else 0f)), tx, y + (if (isSel && it.sub.isNotEmpty()) -2 * dp else 6 * dp), text)
            if (isSel && it.sub.isNotEmpty()) {
                text.textSize = 13f * dp; text.color = Color.argb((a * 0.75f).toInt(), 210, 225, 255)
                canvas.drawText(ellipsize(it.sub, width - tx - 24 * dp), tx, y + 18 * dp, text)
            }
        }

        // Category icons on top.
        for (i in cats.indices) {
            val x = catX(i)
            if (x < -80 * dp || x > width + 80 * dp) continue
            val d = abs(i - catPos).coerceAtMost(1f)
            val a = (255 * (1f - d * 0.45f)).toInt()
            val r = (26f - d * 6f) * dp
            drawGlyph(canvas, cats[i].glyph, x, catY(), r, a)
            if (i == cat) {
                bold.textSize = 14f * dp; bold.textAlign = Paint.Align.CENTER; bold.color = Color.argb(230, 255, 255, 255)
                canvas.drawText(cats[i].name, x, catY() + r + 22 * dp, bold); bold.textAlign = Paint.Align.LEFT
            }
        }

        if (optAnim > 0.02f) drawOptions(canvas)
        postInvalidateOnAnimation()
    }

    private fun ellipsize(s: String, w: Float): String {
        if (w <= 0) return ""
        if (text.measureText(s) <= w) return s
        var n = s.length
        while (n > 1 && text.measureText(s.substring(0, n) + "...") > w) n--
        return s.substring(0, n) + "..."
    }

    /** Colour of the hour: night blue, dawn violet, day teal, evening amber. */
    private fun hourColor(): Int {
        val c = Calendar.getInstance()
        val h = c.get(Calendar.HOUR_OF_DAY) + c.get(Calendar.MINUTE) / 60f
        val stops = floatArrayOf(0f, 6f, 12f, 18f, 24f)
        val cols = intArrayOf(0xFF0B1E4A.toInt(), 0xFF3A2366.toInt(), 0xFF0E5A6E.toInt(), 0xFF6B3A1F.toInt(), 0xFF0B1E4A.toInt())
        for (k in 0 until 4) if (h <= stops[k + 1]) {
            val f = (h - stops[k]) / (stops[k + 1] - stops[k])
            return blend(cols[k], cols[k + 1], f)
        }
        return cols[0]
    }

    private fun blend(a: Int, b: Int, f: Float): Int = Color.rgb(
        (Color.red(a) + (Color.red(b) - Color.red(a)) * f).toInt(),
        (Color.green(a) + (Color.green(b) - Color.green(a)) * f).toInt(),
        (Color.blue(a) + (Color.blue(b) - Color.blue(a)) * f).toInt())

    private var lastHue = 0; private var shaderH = 0
    private fun drawBackground(canvas: Canvas, t: Float) {
        val col = hourColor()
        if (col != lastHue || shaderH != height) {
            lastHue = col; shaderH = height
            bg.shader = LinearGradient(0f, 0f, width.toFloat(), height.toFloat(),
                intArrayOf(blend(col, Color.BLACK, 0.55f), col, blend(col, Color.BLACK, 0.7f)), floatArrayOf(0f, 0.55f, 1f), Shader.TileMode.CLAMP)
        }
        canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), bg)
        // Three rings, tilted, slowly turning, each with a few points of light riding on it.
        val cx = width * 0.78f; val cy = height * 0.62f
        for (k in 0 until 3) {
            val rx = width * (0.55f + k * 0.2f); val ry = height * (0.22f + k * 0.1f)
            val tilt = -18f + k * 9f + sin(t * 0.05f + k) * 4f
            canvas.save(); canvas.rotate(tilt, cx, cy)
            ring.strokeWidth = (1.2f + k * 0.4f) * dp
            ring.color = Color.argb(46 - k * 10, 255, 255, 255)
            rect.set(cx - rx, cy - ry, cx + rx, cy + ry)
            canvas.drawOval(rect, ring)
            for (j in 0 until 4) {
                val ang = t * (0.09f - k * 0.02f) + j * 1.57f + k
                val px = cx + cos(ang) * rx; val py = cy + sin(ang) * ry
                val glow = (0.5f + 0.5f * sin(t * 1.3f + j + k)).coerceIn(0f, 1f)
                dot.color = Color.argb((50 + 90 * glow).toInt(), 255, 255, 255)
                canvas.drawCircle(px, py, (2f + glow * 2f) * dp, dot)
                dot.color = Color.argb((14 + 20 * glow).toInt(), 255, 255, 255)
                canvas.drawCircle(px, py, (8f + glow * 6f) * dp, dot)
            }
            canvas.restore()
        }
    }

    private var batt = -1; private var battAt = 0L
    private fun drawStatus(canvas: Canvas) {
        val now = SystemClock.uptimeMillis()
        if (now - battAt > 30_000) {
            battAt = now
            batt = try { context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))?.let {
                val l = it.getIntExtra(BatteryManager.EXTRA_LEVEL, -1); val s = it.getIntExtra(BatteryManager.EXTRA_SCALE, 100)
                if (l >= 0) l * 100 / s else -1 } ?: -1 } catch (e: Exception) { -1 }
        }
        text.textSize = 14f * dp; text.color = Color.argb(220, 255, 255, 255); text.textAlign = Paint.Align.RIGHT
        val bw = 26 * dp; val bh = 12 * dp; val bx = width - 24 * dp - bw; val by = 22 * dp
        canvas.drawText(clock.format(Date()), bx - 14 * dp, by + bh - 1 * dp, text)
        text.textAlign = Paint.Align.LEFT
        stroke.strokeWidth = 1.4f * dp; stroke.color = Color.argb(220, 255, 255, 255)
        rect.set(bx, by, bx + bw, by + bh); canvas.drawRoundRect(rect, 3 * dp, 3 * dp, stroke)
        canvas.drawRect(bx + bw + 1 * dp, by + 3.5f * dp, bx + bw + 3 * dp, by + bh - 3.5f * dp, Paint().apply { color = Color.argb(220, 255, 255, 255) })
        if (batt >= 0) {
            fill.color = if (batt <= 15) Color.rgb(255, 110, 90) else Color.argb(220, 255, 255, 255)
            rect.set(bx + 2 * dp, by + 2 * dp, bx + 2 * dp + (bw - 4 * dp) * batt / 100f, by + bh - 2 * dp)
            canvas.drawRect(rect, fill)
        }
    }

    /** A game's own picture, or a rounded tile with a small drawn symbol. */
    private fun drawTile(canvas: Canvas, it: Item, x: Float, y: Float, h: Float, a: Int, sel: Boolean) {
        val bmp: Bitmap? = it.entry?.icon
        if (bmp != null) {
            val w = h * bmp.width / bmp.height.coerceAtLeast(1)
            rect.set(x - w / 2, y - h / 2, x + w / 2, y + h / 2)
            val p = Paint(Paint.FILTER_BITMAP_FLAG).apply { alpha = a }
            canvas.drawBitmap(bmp, null, rect, p)
            return
        }
        val r = h / 2
        rect.set(x - r, y - r, x + r, y + r)
        fill.color = Color.argb((a * (if (sel) 0.22f else 0.14f)).toInt(), 255, 255, 255)
        canvas.drawRoundRect(rect, r * 0.35f, r * 0.35f, fill)
        stroke.color = Color.argb((a * 0.8f).toInt(), 255, 255, 255); stroke.strokeWidth = 1.4f * dp
        canvas.drawRoundRect(rect, r * 0.35f, r * 0.35f, stroke)
        val g = it.glyph.ifEmpty { it.title.take(1).uppercase() }
        bold.textSize = r * 0.95f; bold.textAlign = Paint.Align.CENTER; bold.color = Color.argb(a, 255, 255, 255)
        canvas.drawText(g, x, y + bold.textSize * 0.36f, bold); bold.textAlign = Paint.Align.LEFT
    }

    /** Our own category symbols: a disc with a play mark, four tiles, a dial, a globe. */
    private fun drawGlyph(canvas: Canvas, g: Int, x: Float, y: Float, r: Float, a: Int) {
        stroke.color = Color.argb(a, 255, 255, 255); stroke.strokeWidth = r * 0.09f
        when (g) {
            0 -> { // Settings: a dial with ticks
                canvas.drawCircle(x, y, r * 0.55f, stroke)
                for (k in 0 until 8) {
                    val an = k * Math.PI / 4
                    canvas.drawLine(x + cos(an).toFloat() * r * 0.72f, y + sin(an).toFloat() * r * 0.72f,
                        x + cos(an).toFloat() * r * 0.95f, y + sin(an).toFloat() * r * 0.95f, stroke)
                }
                canvas.drawLine(x, y, x + r * 0.3f, y - r * 0.3f, stroke)
            }
            1 -> { // Games: a disc with a play mark
                canvas.drawCircle(x, y, r * 0.9f, stroke)
                canvas.drawCircle(x, y, r * 0.16f, stroke)
                path.reset(); path.moveTo(x + r * 0.32f, y - r * 0.62f); path.lineTo(x + r * 0.62f, y - r * 0.45f)
                path.lineTo(x + r * 0.32f, y - r * 0.28f); path.close()
                fill.color = Color.argb(a, 255, 255, 255); canvas.drawPath(path, fill)
            }
            2 -> { // My apps: four rounded tiles
                val s = r * 0.38f; val gap = r * 0.12f
                for (k in 0 until 4) {
                    val ox = if (k % 2 == 0) -s - gap / 2 else gap / 2; val oy = if (k < 2) -s - gap / 2 else gap / 2
                    rect.set(x + ox, y + oy, x + ox + s, y + oy + s); canvas.drawRoundRect(rect, s * 0.3f, s * 0.3f, stroke)
                }
            }
            3 -> { // Network: a globe
                canvas.drawCircle(x, y, r * 0.85f, stroke)
                rect.set(x - r * 0.38f, y - r * 0.85f, x + r * 0.38f, y + r * 0.85f); canvas.drawOval(rect, stroke)
                canvas.drawLine(x - r * 0.85f, y, x + r * 0.85f, y, stroke)
                canvas.drawLine(x - r * 0.72f, y - r * 0.42f, x + r * 0.72f, y - r * 0.42f, stroke)
                canvas.drawLine(x - r * 0.72f, y + r * 0.42f, x + r * 0.72f, y + r * 0.42f, stroke)
            }
        }
    }

    private fun drawOptions(canvas: Canvas) {
        val item = optOpen ?: return
        val opts = item.options!!
        val (left, top) = optOrigin()
        val a = (255 * optAnim).toInt()
        fill.color = Color.argb((150 * optAnim).toInt(), 0, 0, 0)
        canvas.drawRect(left - 20 * dp + (1 - optAnim) * 80 * dp, 0f, width.toFloat(), height.toFloat(), fill)
        for (i in opts.indices) {
            val y = top + i * rowOpt() + rowOpt() / 2
            val s = i == optSel
            if (s) {
                fill.color = Color.argb((a * 0.18f).toInt(), 255, 255, 255)
                rect.set(left - 8 * dp, y - rowOpt() / 2 + 4 * dp, width - 20 * dp, y + rowOpt() / 2 - 4 * dp)
                canvas.drawRoundRect(rect, 10 * dp, 10 * dp, fill)
            }
            text.textSize = (if (s) 18f else 16f) * dp; text.color = Color.argb(if (s) a else (a * 0.65f).toInt(), 255, 255, 255)
            canvas.drawText(opts[i], left + 6 * dp, y + 6 * dp, text)
            if (i == item.choice) { fill.color = Color.argb(a, 120, 220, 255); canvas.drawCircle(left - 0 * dp - 2 * dp, y, 3.5f * dp, fill) }
        }
    }
}
