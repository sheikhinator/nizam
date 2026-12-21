package com.sheikhinator.seal.ui

import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import com.sheikhinator.seal.R
import com.sheikhinator.seal.SealApp
import com.sheikhinator.seal.data.ThemeMode

data class Pal(
    val bg: Color,
    val surface: Color,
    val sheet: Color,
    val text: Color,
    val sub: Color,
    val line: Color,
    val danger: Color,
    val accent: Color,
    val onAccent: Color,
    val rose: Color,
    val dark: Boolean,
)

val Cream = Pal(
    bg = Color(0xFFF4EFE8), surface = Color(0xFFEBE4DA), sheet = Color(0xFFFBF8F3),
    text = Color(0xFF1F1B17), sub = Color(0xFF7D7368), line = Color(0xFFD8CFC2),
    danger = Color(0xFFB3402E), accent = Color(0xFF1F1B17), onAccent = Color(0xFFF4EFE8),
    rose = Color(0xFFB98A86), dark = false,
)

val Night = Pal(
    bg = Color(0xFF171513), surface = Color(0xFF221F1C), sheet = Color(0xFF211E1B),
    text = Color(0xFFF2ECE3), sub = Color(0xFF9B9186), line = Color(0xFF3D3631),
    danger = Color(0xFFE0735F), accent = Color(0xFFF2ECE3), onAccent = Color(0xFF171513),
    rose = Color(0xFFB98A86), dark = true,
)

val LocalPal = staticCompositionLocalOf { Cream }
val LocalApp = staticCompositionLocalOf<SealApp> { error("No app") }

val Serif = FontFamily(Font(R.font.caladea_bold, FontWeight.Bold))
val Sans = FontFamily(
    Font(R.font.inter_regular, FontWeight.Normal),
    Font(R.font.inter_medium, FontWeight.Medium),
    Font(R.font.inter_semibold, FontWeight.SemiBold),
    Font(R.font.inter_bold, FontWeight.Bold),
)

@Composable
fun SealTheme(mode: ThemeMode, content: @Composable () -> Unit) {
    val p = if (mode == ThemeMode.DARK) Night else Cream
    val scheme = if (p.dark) {
        darkColorScheme(
            primary = p.accent, onPrimary = p.onAccent, background = p.bg, onBackground = p.text,
            surface = p.sheet, onSurface = p.text, surfaceVariant = p.surface, onSurfaceVariant = p.sub,
            outline = p.line, error = p.danger,
        )
    } else {
        lightColorScheme(
            primary = p.accent, onPrimary = p.onAccent, background = p.bg, onBackground = p.text,
            surface = p.sheet, onSurface = p.text, surfaceVariant = p.surface, onSurfaceVariant = p.sub,
            outline = p.line, error = p.danger,
        )
    }
    MaterialTheme(colorScheme = scheme) {
        CompositionLocalProvider(
            LocalPal provides p,
            LocalContentColor provides p.text,
            LocalTextStyle provides TextStyle(fontFamily = Sans, fontSize = 15.sp, color = p.text),
        ) { content() }
    }
}
