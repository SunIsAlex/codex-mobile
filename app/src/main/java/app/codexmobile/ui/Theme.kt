package app.codexmobile.ui

import android.content.res.Configuration
import androidx.compose.foundation.text.selection.LocalTextSelectionColors
import androidx.compose.foundation.text.selection.TextSelectionColors
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily

data class Palette(
    val dark: Boolean,
    val bg: Color,
    val surface: Color,
    val surface2: Color,
    val surface3: Color,
    val card: Color,
    val code: Color,
    val border: Color,
    val borderStrong: Color,
    val divider: Color,
    val text: Color,
    val textSoft: Color,
    val muted: Color,
    val faint: Color,
    val accent: Color,
    val onAccent: Color,
    val accentText: Color,
    val accentBg: Color,
    val accentPill: Color,
    val permBg: Color,
    val permBorder: Color,
    val green: Color,
    val greenBg: Color,
    val greenPill: Color,
    val red: Color,
    val amber: Color,
    val amberBg: Color,
    val addBg: Color,
    val addText: Color,
    val addMark: Color,
    val delBg: Color,
    val delText: Color,
    val delMark: Color,
    val hunkBg: Color,
    val contextMark: Color,
)

/** Codex Mobile dark palette: deep charcoal (#0B0F13), elevated #131920 surfaces, emerald-teal (#34D399) accent. */
val DarkPalette = Palette(
    dark = true,
    bg = Color(0xFF0B0F13),
    surface = Color(0xFF131920),
    surface2 = Color(0xFF1A222C),
    surface3 = Color(0xFF242F3D),
    card = Color(0xFF11161C),
    code = Color(0xFF080B0E),
    border = Color(0xFF202934),
    borderStrong = Color(0xFF334152),
    divider = Color(0xFF1A222C),
    text = Color(0xFFF3F6F9),
    textSoft = Color(0xFFD5DCE4),
    muted = Color(0xFF93A1B0),
    faint = Color(0xFF677585),
    accent = Color(0xFF34D399),
    onAccent = Color(0xFF052E22),
    accentText = Color(0xFF6EE7B7),
    accentBg = Color(0xFF0F2D24),
    accentPill = Color(0xFFA7F3D0),
    permBg = Color(0xFF0E241E),
    permBorder = Color(0xFF1F5C4A),
    green = Color(0xFF4ADE80),
    greenBg = Color(0xFF11291B),
    greenPill = Color(0xFF86EFAC),
    red = Color(0xFFF87171),
    amber = Color(0xFFFBBF24),
    amberBg = Color(0xFF2D2310),
    addBg = Color(0xFF11281B),
    addText = Color(0xFFBBF7D0),
    addMark = Color(0xFF4ADE80),
    delBg = Color(0xFF30171A),
    delText = Color(0xFFFECACA),
    delMark = Color(0xFFF87171),
    hunkBg = Color(0xFF131A22),
    contextMark = Color(0xFF64748B),
)

/** Codex Mobile light palette: crisp neutral white (#F8FAFC), #FFFFFF cards, slate ink, Codex emerald (#10A37F) accent. */
val LightPalette = Palette(
    dark = false,
    bg = Color(0xFFF8FAFC),
    surface = Color(0xFFF1F5F9),
    surface2 = Color(0xFFE2E8F0),
    surface3 = Color(0xFFCBD5E1),
    card = Color(0xFFFFFFFF),
    code = Color(0xFFF3F6FA),
    border = Color(0xFFE2E8F0),
    borderStrong = Color(0xFFCBD5E1),
    divider = Color(0xFFE8EEF5),
    text = Color(0xFF0F172A),
    textSoft = Color(0xFF334155),
    muted = Color(0xFF526071),
    faint = Color(0xFF7B8794),
    accent = Color(0xFF10A37F),
    onAccent = Color(0xFFFFFFFF),
    accentText = Color(0xFF0D8A6B),
    accentBg = Color(0xFFE6F7F2),
    accentPill = Color(0xFF0B7359),
    permBg = Color(0xFFECFDF5),
    permBorder = Color(0xFFA7F3D0),
    green = Color(0xFF16A34A),
    greenBg = Color(0xFFDCFCE7),
    greenPill = Color(0xFF15803D),
    red = Color(0xFFDC2626),
    amber = Color(0xFFD97706),
    amberBg = Color(0xFFFEF3C7),
    addBg = Color(0xFFDCFCE7),
    addText = Color(0xFF14532D),
    addMark = Color(0xFF22C55E),
    delBg = Color(0xFFFEE2E2),
    delText = Color(0xFF7F1D1D),
    delMark = Color(0xFFEF4444),
    hunkBg = Color(0xFFEDF2F7),
    contextMark = Color(0xFF94A3B8),
)

object C {
    var palette by mutableStateOf(DarkPalette)
    val Bg get() = palette.bg
    val Surface get() = palette.surface
    val Surface2 get() = palette.surface2
    val Surface3 get() = palette.surface3
    val Card get() = palette.card
    val Code get() = palette.code
    val Border get() = palette.border
    val BorderStrong get() = palette.borderStrong
    val Divider get() = palette.divider
    val Text get() = palette.text
    val TextSoft get() = palette.textSoft
    val Muted get() = palette.muted
    val Faint get() = palette.faint
    val Accent get() = palette.accent
    val OnAccent get() = palette.onAccent
    val AccentText get() = palette.accentText
    val AccentBg get() = palette.accentBg
    val AccentPill get() = palette.accentPill
    val PermBg get() = palette.permBg
    val PermBorder get() = palette.permBorder
    val Green get() = palette.green
    val GreenBg get() = palette.greenBg
    val GreenPill get() = palette.greenPill
    val Red get() = palette.red
    val Amber get() = palette.amber
    val AmberBg get() = palette.amberBg
    val AddBg get() = palette.addBg
    val AddText get() = palette.addText
    val AddMark get() = palette.addMark
    val DelBg get() = palette.delBg
    val DelText get() = palette.delText
    val DelMark get() = palette.delMark
    val HunkBg get() = palette.hunkBg
    val ContextMark get() = palette.contextMark
}

val themeLabels = listOf("system" to "System", "light" to "Light", "dark" to "Dark")

fun applyTheme(theme: String, configuration: Configuration) {
    val systemDark = configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK == Configuration.UI_MODE_NIGHT_YES
    C.palette = when (theme) {
        "light" -> LightPalette
        "dark" -> DarkPalette
        else -> if (systemDark) DarkPalette else LightPalette
    }
}

val Sans = FontFamily.SansSerif
val Mono = FontFamily.Monospace

@Composable
fun CodexTheme(content: @Composable () -> Unit) {
    val p = C.palette
    val scheme = if (p.dark) {
        darkColorScheme(
            primary = p.accent,
            onPrimary = p.onAccent,
            secondary = p.accentText,
            background = p.bg,
            onBackground = p.text,
            surface = p.bg,
            onSurface = p.text,
            surfaceVariant = p.surface,
            onSurfaceVariant = p.muted,
            surfaceContainer = p.surface,
            surfaceContainerHigh = p.surface2,
            surfaceContainerHighest = p.surface3,
            outline = p.borderStrong,
            outlineVariant = p.border,
            error = p.red,
        )
    } else {
        lightColorScheme(
            primary = p.accent,
            onPrimary = p.onAccent,
            secondary = p.accentText,
            background = p.bg,
            onBackground = p.text,
            surface = p.bg,
            onSurface = p.text,
            surfaceVariant = p.surface,
            onSurfaceVariant = p.muted,
            surfaceContainer = p.card,
            surfaceContainerHigh = p.card,
            surfaceContainerHighest = p.surface2,
            outline = p.borderStrong,
            outlineVariant = p.border,
            error = p.red,
        )
    }
    val selectionColors = remember(p) {
        TextSelectionColors(
            handleColor = p.accent,
            backgroundColor = p.accent.copy(alpha = if (p.dark) 0.42f else 0.34f),
        )
    }
    MaterialTheme(colorScheme = scheme) {
        CompositionLocalProvider(LocalTextSelectionColors provides selectionColors, content = content)
    }
}
