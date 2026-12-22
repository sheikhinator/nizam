package com.sheikh.orbit

import android.content.ClipData
import android.content.ClipboardManager
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.graphics.Color
import android.graphics.Typeface
import android.view.View
import android.view.ViewGroup
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import java.io.File

/** Three ways to get a report off the phone, so at least one always works. */
object ReportTools {
    private val keyWords = Regex("fail|can't|cannot|missing|wrong|not an ELF|outside|error|crash|stopped|unknown|invalid", RegexOption.IGNORE_CASE)

    /** The lines that matter most, for the top of the report. */
    fun keyLines(log: String): String =
        log.lines().filter { keyWords.containsMatchIn(it) }.takeLast(12).joinToString("\n")

    /**
     * A plain scrolling page: heading, buttons, then the report in white text.
     * The report is split into short blocks, because one very tall text box can
     * draw blank on some phones.
     */
    fun page(ctx: Context, heading: String, sub: String, report: String, buttons: List<View>): ScrollView {
        val d = ctx.resources.displayMetrics.density
        fun px(v: Int) = (v * d).toInt()
        val col = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(px(24), px(16), px(24), px(24))
        }
        col.addView(TextView(ctx).apply { text = heading; textSize = 22f; setTextColor(Color.WHITE) })
        col.addView(TextView(ctx).apply { text = sub; textSize = 14f; setTextColor(0xFFBFD6FF.toInt()); setPadding(0, px(4), 0, px(8)) })
        val row = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL }
        buttons.forEach { row.addView(it) }
        col.addView(HorizontalScrollView(ctx).apply { addView(row) })
        report.lines().chunked(30).forEach { block ->
            col.addView(TextView(ctx).apply {
                text = block.joinToString("\n"); typeface = Typeface.MONOSPACE; textSize = 13f
                setTextColor(Color.WHITE); setPadding(0, 0, 0, 0)
            }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        }
        return ScrollView(ctx).apply { setBackgroundColor(0xFF0B1424.toInt()); addView(col); isFillViewport = true }
    }

    fun copy(ctx: Context, text: String) {
        try {
            val cm = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            cm.setPrimaryClip(ClipData.newPlainText("PSP report", text.takeLast(60_000)))
            Toast.makeText(ctx, "Report copied. Paste it in the chat.", Toast.LENGTH_LONG).show()
        } catch (e: Exception) {
            Toast.makeText(ctx, "Copy didn't work here (${e.javaClass.simpleName}). Try Share or Save.", Toast.LENGTH_LONG).show()
        }
    }

    fun share(ctx: Context, text: String) {
        try {
            val i = Intent(Intent.ACTION_SEND).setType("text/plain")
                .putExtra(Intent.EXTRA_SUBJECT, "PSP report")
                .putExtra(Intent.EXTRA_TEXT, text.takeLast(60_000))
            ctx.startActivity(Intent.createChooser(i, "Send the PSP report").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        } catch (e: Exception) {
            Toast.makeText(ctx, "Share didn't work here. Try Save.", Toast.LENGTH_LONG).show()
        }
    }

    /** Saves the report as a text file in the phone's Downloads folder. */
    fun save(ctx: Context, text: String) {
        val name = saveQuietly(ctx, text)
        Toast.makeText(ctx, if (name != null) "Saved $name in Downloads. You can attach it in the chat."
            else "Couldn't save the file.", Toast.LENGTH_LONG).show()
    }

    /** Same as save, without a message. Returns the file name, or null. */
    fun saveQuietly(ctx: Context, text: String): String? {
        val name = "PSP-report-${System.currentTimeMillis() / 1000}.txt"
        return try {
            if (Build.VERSION.SDK_INT >= 29) {
                val v = ContentValues().apply {
                    put(MediaStore.Downloads.DISPLAY_NAME, name)
                    put(MediaStore.Downloads.MIME_TYPE, "text/plain")
                    put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS)
                }
                val uri = ctx.contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, v)!!
                ctx.contentResolver.openOutputStream(uri)!!.use { it.write(text.toByteArray()) }
            } else {
                @Suppress("DEPRECATION")
                File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS), name).writeText(text)
            }
            name
        } catch (e: Exception) { null }
    }
}
