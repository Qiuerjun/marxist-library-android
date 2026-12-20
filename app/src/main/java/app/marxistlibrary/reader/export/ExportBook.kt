package app.marxistlibrary.reader.export

import app.marxistlibrary.reader.catalog.isNavigationLabel
import kotlinx.serialization.Serializable
import org.jsoup.Jsoup
import org.jsoup.nodes.Element
import org.jsoup.nodes.TextNode
import java.io.File
import java.time.LocalDate
import java.util.Locale

internal enum class Format(val label: String, val ext: String, val mime: String) {
    WORD("Word", "docx", "application/vnd.openxmlformats-officedocument.wordprocessingml.document"),
    PDF("PDF", "pdf", "application/pdf"),
    EPUB("EPUB", "epub", "application/epub+zip"),
    TEXT("TXT", "txt", "text/plain"),
    MARKDOWN("Markdown", "md", "text/markdown"),
    ORIGINAL("原始文件", "", "")
}

internal enum class Citation(val label: String) { END("文末"), CHAPTER("章末"), NONE("不附加") }
internal enum class Layout(val label: String, val size: Int, val spacing: Float) {
    CLASSIC("经典文献", 12, 1.65f), PRINT("紧凑打印", 11, 1.35f), LARGE("大字阅读", 16, 1.7f), CUSTOM("自定义", 12, 1.5f)
}

@Serializable
internal data class ExportOptions(
    val format: Format = Format.WORD,
    val zip: Boolean = false,
    val title: String = "",
    val titleRule: String = "",
    val pattern: String = "",
    val inner: String = "",
    val citation: Citation = Citation.END,
    val layout: Layout = Layout.CLASSIC,
    val size: Int = 12,
    val spacing: Int = 160,
    val illustrations: Boolean = true,
    val notes: Boolean = false,
    val contents: Boolean = true,
    val newPage: Boolean = true
) {
    val points get() = if (layout == Layout.CUSTOM) size.coerceIn(9, 22) else layout.size
    val leading get() = if (layout == Layout.CUSTOM) spacing.coerceIn(120, 220) / 100f else layout.spacing
    fun defaults() = copy(title = "", notes = false, zip = false,
        pattern = pattern.takeIf { token.containsMatchIn(it) }.orEmpty(),
        inner = inner.takeIf { token.containsMatchIn(it) }.orEmpty(),
        format = if (format == Format.ORIGINAL) Format.WORD else format)
}

internal data class BookInfo(val name: String, val author: String, val partial: Boolean = false) {
    fun title(options: ExportOptions): String {
        val fields = mapOf("作者" to author, "书名" to name, "导出日期" to LocalDate.now().toString())
        val rule = options.title.ifBlank { options.titleRule }
        return token.replace(rule) { fields[it.groupValues[1]] ?: it.value }.trim(' ', '-', '_', '　')
            .ifEmpty { name + if (partial) "（节选）" else "" }
    }

    fun filename(options: ExportOptions, ext: String, chapter: String = "", index: Int = 0, volume: String = ""): String {
        val title = title(options)
        val rule = if (index == 0) options.pattern.ifBlank {
            if (author.isBlank() || title.startsWith(author) || title.endsWith(author)) "{标题}" else "{作者} - {标题}"
        }
            else options.inner.ifBlank { "{序号} {章节}" }
        val fields = mapOf("作者" to author, "书名" to name, "标题" to title,
            "章节" to chapter, "卷名" to volume, "序号" to index.toString().padStart(3, '0'),
            "导出日期" to LocalDate.now().toString())
        val stem = token.replace(rule) { fields[it.groupValues[1]] ?: it.value }
            .trim(' ', '-', '_').replace(suffix, "")
        return safeStem(stem.ifBlank { chapter.ifBlank { name } }) + "." + ext
    }
}

private val token = Regex("""\{([^{}]+)\}""")
private val suffix = Regex("""(?i)\.(docx|pdf|epub|txt|md|zip)$""")
private val invalid = Regex("""[\\/:*?"<>|\p{Cc}\p{Cf}]""")
private val reserved = Regex("""(?i)(con|prn|aux|nul|com[1-9]|lpt[1-9])(\..*)?""")

internal fun safeStem(raw: String): String {
    val name = raw.replace(invalid, "_").take(72).trimEnd { it.isHighSurrogate() }
        .trim(' ', '.').ifEmpty { "文献" }
    return if (reserved.matches(name)) "_$name" else name
}

internal class EntryNames {
    private val used = hashSetOf<String>()
    fun claim(name: String): String {
        var candidate = name
        var suffix = 2
        while (!used.add(candidate.lowercase(Locale.ROOT))) {
            candidate = name.substringBeforeLast('.') + " (" + suffix++ + ")." + name.substringAfterLast('.')
        }
        return candidate
    }
}

internal data class Picture(val file: File, val width: Int, val height: Int)
internal data class Block(val text: String, val heading: Int = 0, val picture: Picture? = null, val cells: List<String>? = null)
internal data class Part(val title: String, val source: String, val blocks: List<Block>, val volume: String = "")
internal data class ExportBook(val title: String, val author: String, val parts: List<Part>, val options: ExportOptions) {
    fun sections(): List<Part> {
        val addresses = parts.map { it.source }.filter(String::isNotBlank).distinct()
        val source = "来源　中文马克思主义文库"
        return when (options.citation) {
            Citation.NONE -> parts
            Citation.CHAPTER -> parts.map { it.copy(blocks = it.blocks + Block("$source　" + it.source)) }
            Citation.END -> if (addresses.isEmpty()) parts else parts.dropLast(1) +
                parts.last().copy(blocks = parts.last().blocks + Block(source, 2) + addresses.map { Block(it) })
        }
    }
}

// A single walk keeps text directly inside old table cells, inline bold text and BR-separated paragraphs.
// Selecting just <p> elements loses the body of some publication notes.
internal fun extractBlocks(html: String, image: (String) -> Picture? = { null }): List<Block> {
    val body = Jsoup.parseBodyFragment(html).body()
    body.select("script,style,nav,form,iframe").remove()
    // Match reader-layout.js before removing individual links. The legacy normalizer
    // can wrap a breadcrumb in a paragraph and also uses this class for real appendices.
    body.selectFirst(".reader-source-links")?.takeIf { row ->
        Regex("""^(中文)?马克思主义文库\s*(?:-+>|→|»|›|>)""").containsMatchIn(row.text().trim()) &&
            row.select("a[href]").size >= 2 && row.selectFirst("[data-reading-anchor], [id], img") == null
    }?.remove()
    // Older pages separate a bare home / author / related-links trail from the work with HR.
    // Only strip a short, link-only preamble. Some originals have a real preface before HR.
    // Some editions put the same bare links and the entire chapter in one table cell.
    val host = body.selectFirst("td")?.takeIf { cell ->
        body.children().firstOrNull()?.normalName() == "table" &&
            cell.children().firstOrNull()?.normalName() == "a"
    } ?: body
    val trail = host.childNodes().takeWhile { it.nodeName() != "hr" }
    if (trail.size < host.childNodeSize() && trail.size <= 30 &&
        trail.filterIsInstance<Element>().any { it.normalName() == "a" && it.text() == "中文马克思主义文库" } &&
        trail.all { node ->
            when (node) {
                is TextNode -> node.text().replace("相关链接", "").all { it.isWhitespace() || it in "→-—>:：/»" }
                is Element -> node.normalName() in setOf("a", "br")
                else -> false
            }
        }) trail.forEach { it.remove() }
    body.select("a[href]").filter { it.text().trim().isNavigationLabel() }.forEach { it.remove() }
    val result = mutableListOf<Block>()
    val text = StringBuilder()
    var heading = 0
    fun flush() {
        val line = text.toString().trim()
        if (line.isNotEmpty()) result.add(Block(line, heading))
        text.clear()
        require(result.size < 60_000) { "段落过多，请分章导出" }
    }
    // Avoid recursive descent on deeply nested legacy markup.
    body.traverse(object : org.jsoup.select.NodeVisitor {
        var row: Element? = null
        override fun head(node: org.jsoup.nodes.Node, depth: Int) {
            if (row != null) return
            if (node is TextNode) {
                text.append(node.text())
                return
            }
            if (node !is Element) return
            val tag = node.normalName()
            if (node.isBlock || tag == "br" || tag == "img" || tag == "td" || tag == "th") flush()
            if (tag.length == 2 && tag[0] == 'h' && tag[1] in '1'..'6') heading = tag[1].digitToInt()
            if (tag == "tr" && node.childrenSize() > 1 &&
                node.selectFirst("p,table,br,img,div,h1,h2,h3") == null) {
                val cells = node.children().map { it.text() }
                result.add(Block(cells.joinToString("　"), cells = cells))
                row = node
            }
            if (tag == "img") {
                val picture = image(node.attr("src").substringAfterLast('/'))
                result.add(Block(node.attr("alt").ifBlank { "插图" }, picture = picture))
            }
        }
        override fun tail(node: org.jsoup.nodes.Node, depth: Int) {
            if (node === row) row = null
            if (row != null || node !is Element) return
            if (node.isBlock || node.normalName() == "td" || node.normalName() == "th") flush()
            if (heading != 0 && node.normalName() == "h$heading") heading = 0
        }
    })
    flush()
    return result
}
