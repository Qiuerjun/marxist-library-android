package app.marxistlibrary.reader.ui

import android.os.Build
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import app.marxistlibrary.reader.settings.*
import app.marxistlibrary.reader.settings.DisplayMode

data class ReaderColors(val paper: String, val ink: String, val accent: String, val rule: String, val dark: Boolean)

private val Light = ReaderColors("#FBF8F2", "#28231E", "#8B3E36", "#DDD1C2", false)
private val Night = ReaderColors("#1D1A18", "#E9E0D8", "#E8A49B", "#594942", true)
val LocalReaderColors = staticCompositionLocalOf { Light }
val LocalAppDark = staticCompositionLocalOf { false }
val LocalMotion = staticCompositionLocalOf { Motion.SYSTEM }

internal fun readerColors(settings: ReadingSettings, dark: Boolean): ReaderColors = when (settings.appearance) {
    Appearance.SYSTEM -> when {
        settings.display == DisplayMode.BLACK -> Night.copy(paper = "#000000")
        dark -> Night
        else -> Light
    }
    Appearance.LIGHT -> Light
    Appearance.WHITE -> Light.copy(paper = "#FFFFFF")
    Appearance.PAPER -> ReaderColors("#F2E7D4", "#3A2D25", "#7F392E", "#D4C1AC", false)
    Appearance.GREEN -> ReaderColors("#E2EFE6", "#203F34", "#21614B", "#A8C6AD", false)
    Appearance.GRAY -> ReaderColors("#E6EEF5", "#233950", "#305A83", "#AEC1D2", false)
    Appearance.DARK -> Night
    Appearance.BLACK -> Night.copy(paper = "#000000")
    Appearance.CUSTOM -> Light.copy(
        paper = listOf("#FFFDF8", "#F4E6CA", "#E2EFE6", "#E6EEF5")[settings.customPaper],
        ink = listOf("#252220", "#4B3024", "#203F34", "#233950")[settings.customInk]
    )
}

private fun libraryColors(settings: ReadingSettings, dark: Boolean, dynamic: ColorScheme?): ColorScheme {
    val base = dynamic ?: if (dark) darkColorScheme() else lightColorScheme()
    fun tone(day: Long, night: Long) = Color(if (dark) night else day)
    val black = settings.display == DisplayMode.BLACK
    val primary = dynamic?.primary ?: tone(settings.accent.day, settings.accent.night)
    val inverse = if (dark) Color.Black else Color.White
    val text = if (dark) Color.White else Color.Black
    val ink = if (settings.contrast) text else dynamic?.onSurface ?: tone(0xFF201E1D, 0xFFF5F1EE)
    val secondaryInk = if (settings.contrast) lerp(ink, inverse, .16f)
        else dynamic?.onSurfaceVariant ?: tone(0xFF625E5A, 0xFFC8C3BF)
    val background = if (black) Color.Black else dynamic?.let { if (dark) it.surfaceContainerLowest else it.surfaceContainer } ?: tone(0xFFFAF8F3, 0xFF191815)
    val panel = if (black) Color(0xFF141414) else dynamic?.let { if (dark) it.surfaceContainerHigh else it.surfaceContainerLowest }
        ?: tone(0xFFFFFEFB, 0xFF252421)
    val raised = lerp(panel, ink, if (dark) .09f else .065f)
    val accent = if (settings.contrast) lerp(primary, text, .18f) else primary
    val selection = dynamic?.primaryContainer ?: lerp(panel, primary, if (dark) .24f else .14f)
    val selectedText = dynamic?.onPrimaryContainer ?: lerp(accent, ink, .24f)
    val line = lerp(panel, ink, if (settings.contrast) .5f else .16f)
    return base.copy(
        primary = accent, onPrimary = dynamic?.onPrimary ?: inverse,
        primaryContainer = selection, onPrimaryContainer = selectedText,
        secondary = accent, onSecondary = dynamic?.onPrimary ?: inverse,
        secondaryContainer = selection, onSecondaryContainer = selectedText,
        tertiary = accent, onTertiary = inverse, tertiaryContainer = selection, onTertiaryContainer = selectedText,
        background = background, onBackground = ink, surface = panel, onSurface = ink,
        surfaceBright = if (dark) raised else panel, surfaceDim = if (dark) background else raised,
        surfaceContainerLowest = background, surfaceContainerLow = panel, surfaceContainer = panel,
        surfaceContainerHigh = lerp(panel, ink, .045f), surfaceContainerHighest = raised,
        surfaceVariant = raised, onSurfaceVariant = secondaryInk, surfaceTint = Color.Transparent,
        outline = if (settings.contrast) ink else lerp(panel, ink, .52f), outlineVariant = line,
        inverseSurface = ink, inverseOnSurface = panel, inversePrimary = lerp(panel, primary, .32f)
    )
}

private val libraryType = Typography(
    headlineLarge = TextStyle(fontFamily = FontFamily.Serif, fontSize = 30.sp, lineHeight = 40.sp, fontWeight = FontWeight.Bold),
    headlineMedium = TextStyle(fontFamily = FontFamily.Serif, fontSize = 23.sp, lineHeight = 31.sp, fontWeight = FontWeight.Bold),
    titleLarge = TextStyle(fontSize = 19.sp, lineHeight = 27.sp, fontWeight = FontWeight.Bold),
    titleMedium = TextStyle(fontSize = 16.sp, lineHeight = 24.sp, fontWeight = FontWeight.SemiBold),
    titleSmall = TextStyle(fontSize = 15.sp, lineHeight = 22.sp, fontWeight = FontWeight.SemiBold),
    bodyLarge = TextStyle(fontSize = 16.sp, lineHeight = 25.sp),
    bodyMedium = TextStyle(fontSize = 14.sp, lineHeight = 21.sp),
    bodySmall = TextStyle(fontSize = 13.sp, lineHeight = 19.sp),
    labelLarge = TextStyle(fontSize = 14.sp, lineHeight = 20.sp, fontWeight = FontWeight.Medium)
)

@Composable
fun LibraryTheme(settings: ReadingSettings, content: @Composable () -> Unit) {
    val dark = when (settings.display) {
        DisplayMode.SYSTEM -> isSystemInDarkTheme()
        DisplayMode.LIGHT -> false
        else -> true
    }
    val context = LocalContext.current
    val configuration = LocalConfiguration.current
    val dynamic = if (settings.dynamic && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        remember(context, configuration, dark) {
            if (dark) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
        }
    } else null
    val scheme = remember(settings.display, settings.contrast, settings.accent, dark, dynamic) {
        libraryColors(settings, dark, dynamic)
    }
    // Change the palette once. Only the controls that moved animate their selection.
    CompositionLocalProvider(LocalReaderColors provides readerColors(settings, dark), LocalAppDark provides dark,
        LocalMotion provides settings.motion) {
        MaterialTheme(colorScheme = scheme, typography = libraryType, content = content)
    }
}
