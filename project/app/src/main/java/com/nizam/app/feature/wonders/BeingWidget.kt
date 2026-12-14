package com.nizam.app.feature.wonders

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.Shader
import android.widget.RemoteViews
import com.nizam.app.MainActivity
import com.nizam.app.R
import com.nizam.app.feature.sentience.Mind
import kotlin.math.cos
import kotlin.math.sin

/** "Atlas, alive": a home-screen being that breathes, wobbles and takes its mood's colour. Tap it to talk. */
class BeingWidget : AppWidgetProvider() {
    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) { refresh(context) }

    companion object {
        private val frames = listOf(R.id.being_f0, R.id.being_f1, R.id.being_f2, R.id.being_f3, R.id.being_f4, R.id.being_f5)

        fun refresh(c: Context) = runCatching {
            val m = AppWidgetManager.getInstance(c)
            val ids = m.getAppWidgetIds(ComponentName(c, BeingWidget::class.java))
            if (ids.isEmpty()) return@runCatching
            val look = Mind.look.value
            val f = runCatching { Mind.feelings(c) }.getOrNull()
            val word = runCatching { Mind.moodWord(c) }.getOrDefault(look.word)
            val color = (look.color and 0xFFFFFFFFL).toInt()
            val energy = (f?.optDouble("energy", look.energy.toDouble()) ?: look.energy.toDouble()).toFloat().coerceIn(0f, 1f)
            val v = RemoteViews(c.packageName, R.layout.widget_being)
            frames.forEachIndexed { i, id -> v.setImageViewBitmap(id, frame(color, i, frames.size, energy)) }
            v.setTextViewText(R.id.being_word, word)
            val open = PendingIntent.getActivity(c, 7701, Intent(c, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
            v.setOnClickPendingIntent(R.id.being_root, open)
            m.updateAppWidget(ids, v)
        }

        private fun frame(color: Int, i: Int, n: Int, energy: Float): Bitmap {
            val s = 220
            val b = Bitmap.createBitmap(s, s, Bitmap.Config.ARGB_8888)
            val cv = Canvas(b)
            val phase = i.toFloat() / n * 6.283f
            val breath = 1f + (0.05f + energy * 0.05f) * sin(phase)
            val r = s * 0.30f * breath
            val cx = s / 2f; val cy = s / 2f - 6f
            val halo = Paint(Paint.ANTI_ALIAS_FLAG).apply { this.color = color; alpha = 40 }
            cv.drawCircle(cx, cy, r * 1.45f, halo)
            val path = Path()
            for (k in 0..72) {
                val a = k / 72f * 6.283f
                val rr = r * (1f + 0.06f * sin(a * 3 + phase) + 0.04f * cos(a * 5 - phase))
                val x = cx + cos(a) * rr; val y = cy + sin(a) * rr
                if (k == 0) path.moveTo(x, y) else path.lineTo(x, y)
            }
            path.close()
            val body = Paint(Paint.ANTI_ALIAS_FLAG).apply { shader = RadialGradient(cx - r * 0.3f, cy - r * 0.3f, r * 1.4f, intArrayOf(0xFFFFFFFF.toInt(), color), null, Shader.TileMode.CLAMP) }
            cv.drawPath(path, body)
            val eye = Paint(Paint.ANTI_ALIAS_FLAG).apply { this.color = 0xFF2B2A27.toInt() }
            val blink = i == n - 1
            if (blink) { eye.strokeWidth = 4f; cv.drawLine(cx - r * 0.38f, cy - r * 0.1f, cx - r * 0.22f, cy - r * 0.1f, eye); cv.drawLine(cx + r * 0.22f, cy - r * 0.1f, cx + r * 0.38f, cy - r * 0.1f, eye) }
            else { cv.drawCircle(cx - r * 0.3f, cy - r * 0.1f, r * 0.07f, eye); cv.drawCircle(cx + r * 0.3f, cy - r * 0.1f, r * 0.07f, eye) }
            return b
        }
    }
}
