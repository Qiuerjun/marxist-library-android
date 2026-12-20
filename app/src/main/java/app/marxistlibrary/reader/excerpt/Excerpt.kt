package app.marxistlibrary.reader.excerpt

import android.graphics.Bitmap
import app.marxistlibrary.reader.settings.ReaderFont
import kotlinx.serialization.Serializable

internal const val ExcerptLimit = 30_000

internal data class Excerpt(
    val text: String, val title: String, val author: String, val chapter: String, val url: String,
    val note: String = "", val source: String = "", val image: Bitmap? = null
) {
    fun credit(style: Credit): String = when (style) {
        Credit.NONE -> ""
        Credit.AUTHOR -> author
        Credit.BOOK -> author + title.takeIf(String::isNotBlank)?.let { "《$it》" }.orEmpty()
        Credit.FULL -> listOf(credit(Credit.BOOK), chapter.takeUnless { it == title }.orEmpty())
            .filter(String::isNotBlank).joinToString("，")
    }

    fun citation(style: Credit, markdown: Boolean = false): String {
        val words = if (markdown) text.lineSequence().joinToString("\n") { "> $it" } else text
        return listOf(words, credit(style).takeIf(String::isNotBlank)?.let { "——$it" })
            .filterNotNull().filter(String::isNotBlank).joinToString("\n\n")
    }
}

internal enum class Credit(val label: String) { NONE("仅原文"), AUTHOR("作者"), BOOK("作者与书名"), FULL("完整出处") }
internal enum class Binding(val label: String) { RED("红签"), PLAIN("素笺"), VERTICAL("竖题"), JOURNAL("手记"), SOURCE("文献") }
internal enum class Ratio(val label: String, val height: Int) {
    AUTO("自动", 0), SQUARE("1:1", 1080), POST("3:4", 1440), PORTRAIT("4:5", 1350), PHONE("9:16", 1920), LONG("长图", 4320)
}
internal enum class Emphasis(val label: String) { LINE("下划线"), TINT("荧光"), BOLD("加粗"), DOT("着重号") }

@Serializable
internal data class PrintStyle(
    val binding: Binding = Binding.RED, val paper: String = "FBF5E9", val font: ReaderFont = ReaderFont.SERIF,
    val size: Int = 54, val leading: Int = 165, val gap: Int = 30, val align: Int = 0,
    val credit: Credit = Credit.FULL, val ratio: Ratio = Ratio.AUTO, val date: Boolean = false,
    val brand: Boolean = false, val source: Boolean = false, val qr: Boolean = false
) {
    fun binding(next: Binding) = copy(binding = next, paper = when (next) {
        Binding.RED -> "FBF5E9"
        Binding.PLAIN -> "FFFEFA"
        Binding.VERTICAL -> "203143"
        Binding.JOURNAL -> "F2E7D4"
        Binding.SOURCE -> "E5EAE6"
    }, font = if (next == Binding.JOURNAL) ReaderFont.KAI else ReaderFont.SERIF)
}

// Kept out of preferences, including when the last export used a private note.
@Serializable
internal data class Personal(val signature: String = "", val note: String = "", val focus: String = "",
    val emphasis: Emphasis = Emphasis.LINE)

internal fun excerpts(parts: Map<Int, String>): String = buildString {
    var previous: Int? = null
    for ((index, paragraph) in parts.toSortedMap()) {
        previous?.let { append(if (index == it + 1) "\n" else "\n……\n") }
        append(paragraph)
        previous = index
    }
}
