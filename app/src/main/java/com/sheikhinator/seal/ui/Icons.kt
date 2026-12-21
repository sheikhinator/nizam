package com.sheikhinator.seal.ui

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.addPathNodes
import androidx.compose.ui.unit.dp

/** Thin line icons, drawn on a 24 grid. */
object Ic {
    private fun line(vararg paths: String, filled: Boolean = false): ImageVector {
        val b = ImageVector.Builder(defaultWidth = 24.dp, defaultHeight = 24.dp, viewportWidth = 24f, viewportHeight = 24f)
        for (d in paths) {
            b.addPath(
                pathData = addPathNodes(d),
                fill = if (filled) SolidColor(Color.Black) else null,
                stroke = if (filled) null else SolidColor(Color.Black),
                strokeLineWidth = 1.7f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round,
            )
        }
        return b.build()
    }

    val Back = line("M15 5l-7 7 7 7")
    val Plus = line("M12 5v14M5 12h14")
    val Search = line("M11 4a7 7 0 1 0 0 14a7 7 0 1 0 0-14z", "M16.5 16.5L20 20")
    val Sort = line("M4 7h16M7 12h10M10 17h4")
    val Grid = line("M4 4h7v7H4z", "M13 4h7v7h-7z", "M4 13h7v7H4z", "M13 13h7v7h-7z")
    val Import = line("M12 4v11M7.5 10.5L12 15l4.5-4.5", "M4 15v3a2 2 0 0 0 2 2h12a2 2 0 0 0 2-2v-3")
    val Settings = line("M4 7h9M17 7h3M4 17h3M11 17h9", "M15 5v4", "M9 15v4")
    val Photo = line("M4 5h16v14H4z", "M4 16l5-5 4 4 2-2 5 5", "M15.5 8.5a1 1 0 1 0 0.01 0")
    val Play = line("M8 5.5v13l11-6.5z", filled = true)
    val Pause = line("M7 5h3.5v14H7zM13.5 5H17v14h-3.5z", filled = true)
    val Camera = line("M4 8h3l2-3h6l2 3h3v11H4z", "M12 10a3.5 3.5 0 1 0 0 7a3.5 3.5 0 1 0 0-7z")
    val Folder = line("M3.5 6.5h6l2 2h9v10h-17z")
    val Trash = line("M5 7h14", "M10 4h4", "M7 7l1 13h8l1-13", "M10.5 11v5M13.5 11v5")
    val Move = line("M3.5 6.5h6l2 2h9v10h-17z", "M10 13.5h6M13.5 11l2.5 2.5-2.5 2.5")
    val Unhide = line("M2.5 12s3.5-6.5 9.5-6.5S21.5 12 21.5 12s-3.5 6.5-9.5 6.5S2.5 12 2.5 12z", "M12 9.5a2.5 2.5 0 1 0 0 5a2.5 2.5 0 1 0 0-5z")
    val Edit = line("M5 19l1-4 10-10 3 3-10 10z", "M14 7l3 3")
    val Cover = line("M4 5h16v14H4z", "M8 15l3-3 2 2 3-3")
    val Check = line("M5 12.5l4.5 4.5L19 7.5")
    val Close = line("M6 6l12 12M18 6L6 18")
    val Lock = line("M6 11h12v9H6z", "M8.5 11V8a3.5 3.5 0 0 1 7 0v3")
    val Finger = line(
        "M8 19c1.2-2 1.8-4.2 1.8-7a2.2 2.2 0 0 1 4.4 0c0 3-0.5 5.4-1.6 7.5",
        "M5.5 15.5c0.6-1.2 0.9-2.4 0.9-3.5a5.6 5.6 0 0 1 11.2 0c0 2.2-0.3 4.2-0.9 6",
        "M12 12c0 3-0.6 5.4-1.8 7.6",
    )
    val Backspace = line("M8.5 6H20v12H8.5L3.5 12z", "M11.5 9.5l5 5M16.5 9.5l-5 5")
    val More = line("M5 12h0.01M12 12h0.01M19 12h0.01")
    val SelectAll = line("M4 4h16v16H4z", "M8 12l3 3 5-6")
    private const val STAR = "M12 3.8l2.5 5.1 5.6 0.8-4.05 3.95 0.95 5.6L12 16.6l-5 2.65 0.95-5.6L3.9 9.7l5.6-0.8z"
    val Star = line(STAR)
    val StarOn = line(STAR, filled = true)
    val Info = line("M12 3.5a8.5 8.5 0 1 0 0 17a8.5 8.5 0 1 0 0-17z", "M12 11v5.5", "M12 7.8v0.01")
    val Video = line("M4 6h11v12H4z", "M15 10l5-3v10l-5-3")
}
