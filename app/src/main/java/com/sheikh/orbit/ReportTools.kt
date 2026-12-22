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
import android.widget.BaseAdapter
import android.widget.ListView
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
     * A long report as a scrolling list of short lines. One very tall text box can
     * draw blank on some phones, so every line gets its own small one.
     */
    fun listView(ctx: Context, text: String): ListView {
        val lines = text.lines().flatMap { if (it.length <= 160) listOf(it) else it.chunked(160) }
        val d = ctx.resources.displayMetrics.density
        return ListView(ctx).apply {
            setBackgroundColor(0xFF101826.toInt())
            divider = null
            isVerticalScrollBarEnabled = true
            adapter = object : BaseAdapter() {
                override fun getCount() = lines.size
                override fun getItem(i: Int) = lines[i]
                override fun getItemId(i: Int) = i.toLong()
                override fun getView(i: Int, convert: View?, parent: ViewGroup?): View {
                    val tv = (convert as? TextView) ?: TextView(ctx).apply {
                        typeface = Typeface.MONOSPACE; textSize = 13f; setTextColor(Color.WHITE)
                        setPadding((12 * d).toInt(), (1 * d).toInt(), (12 * d).toInt(), (1 * d).toInt())
                    }
                    tv.text = lines[i]
                    return tv
                }
            }
        }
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
