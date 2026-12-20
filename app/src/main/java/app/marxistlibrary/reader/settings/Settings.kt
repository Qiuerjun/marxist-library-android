package app.marxistlibrary.reader.settings

import android.content.Context
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import java.io.IOException

// Appearance and network choices are shared by the UI and background jobs.
private val Context.settingsStore by preferencesDataStore("library_preferences")

enum class Appearance(val label: String) {
    SYSTEM("随应用"), LIGHT("米白"), PAPER("暖纸"), DARK("深色"), CUSTOM("自定"),
    WHITE("纯白"), GREEN("竹青"), GRAY("冷灰"), BLACK("纯黑")
}

enum class DisplayMode(val label: String) {
    SYSTEM("随系统"), LIGHT("浅色"), DARK("深色"), BLACK("纯黑")
}

enum class Accent(val label: String, val day: Long, val night: Long) {
    RED("文库红", 0xFF962F32, 0xFFFFB3AC),
    PINE("松柏绿", 0xFF136550, 0xFF88D8B8),
    BLUE("墨蓝", 0xFF24578F, 0xFFA8CBFF),
    AMBER("琥珀", 0xFF8C4D06, 0xFFFFBF78),
    VIOLET("紫藤", 0xFF69418D, 0xFFE0B8FF),
    SLATE("石墨", 0xFF495663, 0xFFC3CDDE)
}

enum class Motion(val label: String) {
    SYSTEM("随系统"), FULL("完整"), REDUCED("减少"), OFF("关闭");

    fun duration(ms: Int) = when (this) {
        OFF -> 0
        REDUCED -> minOf(100, ms)
        FULL -> ms
        SYSTEM -> ms * 9 / 10
    }

    val moves get() = this == FULL || this == SYSTEM
}

internal fun displayMode(saved: String?, legacy: Appearance): DisplayMode {
    return DisplayMode.entries.find { it.name == saved } ?: when (legacy) {
        Appearance.DARK, Appearance.BLACK -> DisplayMode.DARK
        Appearance.SYSTEM -> DisplayMode.SYSTEM
        else -> DisplayMode.LIGHT
    }
}

enum class ReaderFont(val label: String) { SANS("黑体"), SERIF("宋体"), KAI("霞鹜文楷") }

internal fun recentTerms(previous: List<String>, query: String): List<String> {
    val term = query.trim().replace(Regex("[\\r\\n]+"), " ").take(120)
    return if (term.isEmpty()) previous else (listOf(term) + previous).distinct().take(10)
}

enum class CoverStyle(val label: String) {
    SOURCE_IMAGE("原网页图片"), TEXT("文字封面")
}

enum class ReadingWidth(val label: String, val columns: Int) {
    NARROW("窄", 34), STANDARD("适中", 42), WIDE("宽", 52)
}

enum class PdfReadingMode { CONTINUOUS, PAGED }
enum class PdfAnimation { SLIDE, FADE, NONE }

data class PdfSettings(
    val mode: PdfReadingMode = PdfReadingMode.CONTINUOUS,
    val animation: PdfAnimation = PdfAnimation.SLIDE,
    val tapEdges: Boolean = false
)

data class ReadingSettings(
    val appearance: Appearance = Appearance.SYSTEM,
    val display: DisplayMode = DisplayMode.SYSTEM,
    val accent: Accent = Accent.RED,
    val dynamic: Boolean = false,
    val contrast: Boolean = false,
    val motion: Motion = Motion.SYSTEM,
    val coverStyle: CoverStyle = CoverStyle.SOURCE_IMAGE,
    val fontSize: Int = 18,
    val lineHeight: Int = 170,
    val margin: Int = 22,
    val font: ReaderFont = ReaderFont.SANS,
    val paged: Boolean = false,
    val showStatus: Boolean = false,
    val customPaper: Int = 0,
    val customInk: Int = 0,
    val paragraphSpacing: Int = 80,
    val firstLineIndent: Boolean = true,
    val tapEdges: Boolean = false,
    val autoHideTools: Boolean = false,
    val readingWidth: ReadingWidth = ReadingWidth.STANDARD,
    val fixedSource: String = "",
    val wifiOnly: Boolean = false,
    val useSystemProxy: Boolean = false,
    val autoRefresh: Boolean = false,
    val checkApp: Boolean = false,
    val checkWifi: Boolean = false,
    val checkedAt: Long = 0,
    val ignoredVersion: String = "",
    val lastUpdate: String = "",
    val librarySelection: Boolean = false,
    val speechRate: Int = 100,
    val pdf: PdfSettings = PdfSettings()
)

class Settings(context: Context) {
    private val store = context.settingsStore
    private val appearance = stringPreferencesKey("appearance")
    private val display = stringPreferencesKey("display_mode")
    private val accent = stringPreferencesKey("accent")
    private val dynamic = booleanPreferencesKey("dynamic_colors")
    private val contrast = booleanPreferencesKey("high_contrast")
    private val motion = stringPreferencesKey("motion")
    private val coverStyle = stringPreferencesKey("cover_style")
    private val fontSize = intPreferencesKey("font_size")
    private val lineHeight = intPreferencesKey("line_height")
    private val margin = intPreferencesKey("margin")
    private val historyEnabled = booleanPreferencesKey("search_history_enabled")
    private val terms = stringPreferencesKey("search_history")
    private val readerFont = stringPreferencesKey("reader_font")
    private val paged = booleanPreferencesKey("reader_paged")
    private val showStatus = booleanPreferencesKey("reader_status")
    private val paper = intPreferencesKey("custom_paper")
    private val ink = intPreferencesKey("custom_ink")
    private val serif = booleanPreferencesKey("serif")
    private val paragraphSpacing = intPreferencesKey("paragraph_spacing")
    private val tapEdges = booleanPreferencesKey("reader_tap_edges")
    private val autoHideTools = booleanPreferencesKey("reader_auto_hide")
    private val firstLineIndent = booleanPreferencesKey("first_line_indent")
    private val readingWidth = stringPreferencesKey("reading_width")
    private val fixedSource = stringPreferencesKey("fixed_source")
    private val wifiOnly = booleanPreferencesKey("wifi_only")
    private val useSystemProxy = booleanPreferencesKey("use_system_proxy")
    private val autoRefresh = booleanPreferencesKey("auto_refresh")
    private val checkApp = booleanPreferencesKey("check_app")
    private val checkWifi = booleanPreferencesKey("check_app_wifi")
    private val checkedAt = longPreferencesKey("app_checked_at")
    private val ignoredVersion = stringPreferencesKey("ignored_version")
    private val exportDefaults = stringPreferencesKey("export_defaults")
    private val lastUpdate = stringPreferencesKey("last_update")
    private val librarySelection = booleanPreferencesKey("library_selection")
    private val printStyle = stringPreferencesKey("excerpt_print_style")
    private val speechRate = intPreferencesKey("speech_rate")
    private val shelfGrid = booleanPreferencesKey("shelf_grid")
    private val pdfMode = stringPreferencesKey("pdf_reading_mode")
    private val pdfAnimation = stringPreferencesKey("pdf_page_animation")
    private val pdfTapEdges = booleanPreferencesKey("pdf_tap_edges")
    private val offlineIndexRevision = intPreferencesKey("offline_index_revision")

    val values = store.data.catch { error ->
        if (error is IOException) emit(emptyPreferences()) else throw error
    }.map { saved ->
        val paperChoice = Appearance.entries.find { it.name == saved[appearance] } ?: Appearance.SYSTEM
        ReadingSettings(
            appearance = paperChoice,
            display = displayMode(saved[display], paperChoice),
            accent = Accent.entries.find { it.name == saved[accent] } ?: Accent.RED,
            dynamic = saved[dynamic] ?: false,
            contrast = saved[contrast] ?: false,
            motion = Motion.entries.find { it.name == saved[motion] } ?: Motion.SYSTEM,
            coverStyle = CoverStyle.entries.firstOrNull { it.name == saved[coverStyle] } ?: CoverStyle.SOURCE_IMAGE,
            fontSize = (saved[fontSize] ?: 18).coerceIn(12, 34),
            lineHeight = (saved[lineHeight] ?: 170).coerceIn(130, 230),
            margin = (saved[margin] ?: 22).coerceIn(10, 42),
            font = ReaderFont.entries.firstOrNull { it.name == saved[readerFont] }
                ?: if (saved[serif] == true) ReaderFont.SERIF else ReaderFont.SANS,
            paged = saved[paged] ?: false,
            showStatus = saved[showStatus] ?: false,
            customPaper = (saved[paper] ?: 0).coerceIn(0, 3),
            customInk = (saved[ink] ?: 0).coerceIn(0, 3),
            paragraphSpacing = (saved[paragraphSpacing] ?: 80).coerceIn(25, 140),
            firstLineIndent = saved[firstLineIndent] ?: true,
            tapEdges = saved[tapEdges] ?: false,
            autoHideTools = saved[autoHideTools] ?: false,
            readingWidth = ReadingWidth.entries.firstOrNull { it.name == saved[readingWidth] } ?: ReadingWidth.STANDARD,
            fixedSource = saved[fixedSource].orEmpty(),
            wifiOnly = saved[wifiOnly] ?: false,
            useSystemProxy = saved[useSystemProxy] ?: false,
            autoRefresh = saved[autoRefresh] ?: false,
            checkApp = saved[checkApp] ?: false,
            checkWifi = saved[checkWifi] ?: false,
            checkedAt = saved[checkedAt] ?: 0,
            ignoredVersion = saved[ignoredVersion].orEmpty(),
            lastUpdate = saved[lastUpdate].orEmpty(),
            librarySelection = saved[librarySelection] ?: false,
            speechRate = (saved[speechRate] ?: 100).coerceIn(65, 160),
            pdf = PdfSettings(
                PdfReadingMode.entries.firstOrNull { it.name == saved[pdfMode] } ?: PdfReadingMode.CONTINUOUS,
                PdfAnimation.entries.firstOrNull { it.name == saved[pdfAnimation] } ?: PdfAnimation.SLIDE,
                saved[pdfTapEdges] ?: false
            )
        )
    }

    val gridView = store.data.map { it[shelfGrid] ?: false }
    suspend fun gridView(value: Boolean) = save(shelfGrid, value)

    suspend fun current() = values.first()
    suspend fun checkApp(value: Boolean) = save(checkApp, value)
    suspend fun checkWifi(value: Boolean) = save(checkWifi, value)
    suspend fun checkedAt(value: Long) = save(checkedAt, value)
    suspend fun ignoreVersion(value: String) = save(ignoredVersion, value)
    internal suspend fun exportDefaults() = store.data.first()[exportDefaults]
    internal suspend fun exportDefaults(value: String) = save(exportDefaults, value)
    internal val indexVersion = store.data.map { it[offlineIndexRevision] ?: 0 }
    internal suspend fun indexRevision() = indexVersion.first()
    internal suspend fun indexRevision(value: Int) = save(offlineIndexRevision, value)

    suspend fun appearance(value: Appearance) {
        store.edit {
            // Freeze the old combined choice before the first independent paper change.
            if (it[display] == null) it[display] = displayMode(null,
                Appearance.entries.find { choice -> choice.name == it[appearance] } ?: Appearance.SYSTEM).name
            it[appearance] = value.name
        }
    }
    suspend fun display(value: DisplayMode) = save(display, value.name)
    suspend fun accent(value: Accent) = store.edit {
        it[accent] = value.name
        it[dynamic] = false
    }
    suspend fun dynamic(value: Boolean) = save(dynamic, value)
    suspend fun contrast(value: Boolean) = save(contrast, value)
    suspend fun motion(value: Motion) = save(motion, value.name)
    suspend fun coverStyle(value: CoverStyle) = save(coverStyle, value.name)
    suspend fun fontSize(value: Int) = save(fontSize, value.coerceIn(12, 34))
    suspend fun lineHeight(value: Int) = save(lineHeight, value.coerceIn(130, 230))
    suspend fun margin(value: Int) = save(margin, value.coerceIn(10, 42))
    suspend fun font(value: ReaderFont) = save(readerFont, value.name)
    suspend fun paged(value: Boolean) = save(paged, value)
    suspend fun showStatus(value: Boolean) = save(showStatus, value)
    suspend fun paper(value: Int) = save(paper, value)
    suspend fun ink(value: Int) = save(ink, value)

    val searchHistory = store.data.map { saved ->
        (saved[historyEnabled] == true) to saved[terms].orEmpty().lines().filter(String::isNotBlank)
    }
    suspend fun keepSearches(enabled: Boolean) {
        store.edit {
            it[historyEnabled] = enabled
            if (!enabled) it.remove(terms)
        }
    }
    suspend fun clearSearches() { store.edit { it.remove(terms) } }
    suspend fun rememberSearch(query: String) {
        store.edit {
            if (it[historyEnabled] == true && query.isNotBlank()) {
                it[terms] = recentTerms(it[terms].orEmpty().lines().filter(String::isNotBlank), query).joinToString("\n")
            }
        }
    }
    suspend fun paragraphSpacing(value: Int) = save(paragraphSpacing, value.coerceIn(25, 140))
    suspend fun tapEdges(value: Boolean) = save(tapEdges, value)
    suspend fun autoHideTools(value: Boolean) = save(autoHideTools, value)
    suspend fun firstLineIndent(value: Boolean) = save(firstLineIndent, value)
    suspend fun readingWidth(value: ReadingWidth) = save(readingWidth, value.name)
    suspend fun fixedSource(value: String) = save(fixedSource, value)
    suspend fun wifiOnly(value: Boolean) = save(wifiOnly, value)
    suspend fun useSystemProxy(value: Boolean) = save(useSystemProxy, value)
    suspend fun autoRefresh(value: Boolean) = save(autoRefresh, value)
    suspend fun lastUpdate(value: String) = save(lastUpdate, value)
    internal suspend fun setupSelection(context: Context) {
        if (store.data.first()[librarySelection] != null) return
        val info = context.packageManager.getPackageInfo(context.packageName, 0)
        store.edit { if (it[librarySelection] == null) it[librarySelection] = info.firstInstallTime == info.lastUpdateTime }
    }

    suspend fun librarySelection(value: Boolean) = save(librarySelection, value)
    internal suspend fun printStyle() = store.data.first()[printStyle]
    internal suspend fun printStyle(value: String) = save(printStyle, value)
    suspend fun speechRate(value: Int) = save(speechRate, value.coerceIn(65, 160))

    suspend fun pdf(value: PdfSettings) {
        store.edit {
            it[pdfMode] = value.mode.name
            it[pdfAnimation] = value.animation.name
            it[pdfTapEdges] = value.tapEdges
        }
    }

    private suspend fun <T> save(key: Preferences.Key<T>, value: T) {
        store.edit { it[key] = value }
    }
}
