package app.marxistlibrary.reader.reader

import android.graphics.BitmapFactory
import android.util.Xml
import app.marxistlibrary.reader.catalog.ArchiveMarkup
import app.marxistlibrary.reader.catalog.Heading
import app.marxistlibrary.reader.sources.digest
import app.marxistlibrary.reader.sources.readBounded
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import org.jsoup.Jsoup
import org.jsoup.parser.Parser
import org.jsoup.nodes.TextNode
import org.xmlpull.v1.XmlPullParser
import java.io.ByteArrayInputStream
import java.io.File
import java.io.IOException
import java.net.URI
import java.util.concurrent.Semaphore
import java.util.zip.ZipFile

data class EpubChapter(val title: String, val entry: String)
internal data class EpubContents(val title: String, val chapter: Int?, val anchor: String, val level: Int)
data class EpubImage(val entry: String, val bytes: Int)
data class EpubPage(val html: String, val headings: List<Heading>, val images: Map<String, EpubImage>)
internal data class EpubMatch(val chapter: Int, val anchor: String, val text: String)
internal data class EpubSearchResult(val matches: List<EpubMatch>, val skipped: Int, val limited: Boolean)

internal class EpubImageBudget(private var remaining: Long = 32L * 1024 * 1024) {
    fun reserve(bytes: Long): Boolean {
        if (bytes !in 1..MaxEpubImageBytes || bytes > remaining) return false
        remaining -= bytes
        return true
    }
}

private const val MaxEpubImageBytes = 18L * 1024 * 1024

internal fun epubImageFits(width: Int, height: Int): Boolean =
    width in 1..8192 && height in 1..8192 && width.toLong() * height <= 12_000_000

// Resolve reading order from the EPUB spine and serve approved entries directly from the package.
class EpubBook private constructor(
    private val file: File, val chapters: List<EpubChapter>, internal val contents: List<EpubContents>
) {
    private val imageReads = Semaphore(2, true)

    fun page(index: Int): EpubPage = ZipFile(file).use { zip ->
        val chapter = chapters[index]
        val bytes = required(zip, chapter.entry, MaxText)
        val safe = ArchiveMarkup.cleanBookPage(bytes.toString(Charsets.UTF_8), base(chapter.entry).toString())
        val images = linkedMapOf<String, EpubImage>()
        val budget = EpubImageBudget()
        safe.select("img").forEach { node ->
            val included = resolve(chapter.entry, node.attr("src"))?.entry
            val alt = node.attr("alt").ifBlank { "[图片不可用]" }
            if (included != null && mime(included) != null) {
                val token = digest(included)
                if (token !in images && images.size < 150) {
                    val entry = zip.getEntry(included)
                    if (entry != null && !entry.isDirectory && budget.reserve(entry.size)) {
                        images[token] = EpubImage(included, entry.size.toInt())
                    }
                }
                if (token in images) {
                    node.attr("alt", alt).attr("src", "/image/$token").attr("loading", "lazy")
                    return@forEach
                }
            }
            node.after(TextNode(alt))
            node.remove()
        }
        safe.select("a[href]").forEach { node ->
            val href = node.attr("href")
            if (href.startsWith('#')) return@forEach
            val link = resolve(chapter.entry, href)
            val sibling = chapters.indexOfFirst { it.entry == link?.entry }
            when {
                link?.entry == chapter.entry && link.fragment != null -> node.attr("href", "#${link.fragment}")
                sibling >= 0 -> {
                    val location = "https://${ReaderWeb.Host}/epub/$sibling"
                    node.attr("href", location + (link?.fragment?.let { "#$it" } ?: ""))
                }
                link != null -> node.removeAttr("href")
                else -> Unit
            }
        }
        val headings = contents.filter { it.chapter == index && it.anchor.isNotEmpty() }
            .map { Heading(it.anchor, it.title, it.level) }.distinctBy { it.id }
            .ifEmpty { ArchiveMarkup.contents(safe.body()) }
        EpubPage(safe.body().html(), headings, images)
    }

    // Reuse the reader's chapter anchors and scan text without opening image entries.
    internal suspend fun search(
        query: String, normalize: (String) -> String, progress: (Int) -> Unit
    ): EpubSearchResult = withContext(Dispatchers.IO) {
        val keyword = normalize(query)
        if (keyword.isBlank()) return@withContext EpubSearchResult(emptyList(), 0, false)
        val matches = mutableListOf<EpubMatch>()
        var skipped = 0
        var remaining = 128 * 1024 * 1024
        var limited = false
        ZipFile(file).use { zip ->
            for ((index, chapter) in chapters.withIndex()) {
                ensureActive()
                val entry = zip.getEntry(chapter.entry)
                if (remaining <= 0 || remaining < MaxText && (entry?.size ?: 0L) > remaining) {
                    limited = true
                    break
                }
                val bytes = try {
                    required(zip, chapter.entry, minOf(remaining, MaxText))
                } catch (_: IOException) {
                    skipped++
                    progress(index + 1)
                    continue
                }
                remaining -= bytes.size
                val document = ArchiveMarkup.cleanBookPage(bytes.toString(Charsets.UTF_8), base(chapter.entry).toString())
                for (node in document.select("[data-reading-anchor]")) {
                    ensureActive()
                    val text = node.text()
                    val at = normalize(text).indexOf(keyword)
                    if (at < 0) continue
                    val start = (at - 35).coerceIn(0, (text.length - 140).coerceAtLeast(0))
                    val excerpt = text.drop(start).take(140)
                    matches += EpubMatch(index, node.id(), (if (start > 0) "…" else "") + excerpt)
                    if (matches.size >= 160) {
                        limited = true
                        break
                    }
                }
                progress(index + 1)
                if (limited) break
            }
        }
        EpubSearchResult(matches, skipped, limited)
    }

    fun image(page: EpubPage, token: String): ReaderAsset? {
        val image = page.images[token] ?: return null
        val type = mime(image.entry) ?: return null
        try {
            imageReads.acquire()
        } catch (_: InterruptedException) {
            Thread.currentThread().interrupt()
            return null
        }
        try {
            val bytes = ZipFile(file).use { zip -> required(zip, image.entry, image.bytes) }
            if (bytes.size != image.bytes) return null
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
            return if (epubImageFits(bounds.outWidth, bounds.outHeight)) ReaderAsset(type, ByteArrayInputStream(bytes)) else null
        } catch (_: IOException) {
            return null
        } finally {
            imageReads.release()
        }
    }

    companion object {
        private const val MaxText = 7 * 1024 * 1024
        private const val MaxMetadata = 2 * 1024 * 1024
        private const val Host = "epub.invalid"

        private data class PackageItem(val name: String, val mime: String, val properties: String)
        private data class Link(val entry: String, val fragment: String?)
        private data class NavItem(val title: String, val link: Link?, val level: Int)

        fun open(file: File): EpubBook = ZipFile(file).use { zip ->
            if (zip.size() > 30_000) throw IOException("电子书文件过大")
            var packagePath: String? = null
            visit(required(zip, "META-INF/container.xml", MaxMetadata)) { parser ->
                if (parser.name == "rootfile" && packagePath == null) {
                    packagePath = resolve("", parser.getAttributeValue(null, "full-path").orEmpty())?.entry
                }
            }
            val book = packagePath ?: throw IOException("没有找到 EPUB 书目")
            val items = linkedMapOf<String, PackageItem>()
            val order = mutableListOf<String>()
            var ncxId: String? = null
            visit(required(zip, book, MaxMetadata)) { parser ->
                when (parser.name) {
                    "item" -> {
                        val name = resolve(book, parser.getAttributeValue(null, "href").orEmpty())?.entry
                        val id = parser.getAttributeValue(null, "id")
                        if (name != null && id != null && items.size < 6_000) {
                            items[id] = PackageItem(name, parser.getAttributeValue(null, "media-type").orEmpty(),
                                parser.getAttributeValue(null, "properties").orEmpty())
                        }
                    }
                    "spine" -> ncxId = parser.getAttributeValue(null, "toc")
                    "itemref" -> parser.getAttributeValue(null, "idref")?.let { if (order.size < 2_000) order += it }
                }
            }
            val readingOrder = order.mapNotNull(items::get)
                .filter { it.mime in setOf("application/xhtml+xml", "text/html") && zip.getEntry(it.name) != null }
                .distinctBy { it.name }
            val positions = readingOrder.mapIndexed { index, item -> item.name to index }.toMap()
            val navigation = navigation(zip, items.values, items[ncxId]).filter { it.link == null || it.link.entry in positions }
            val titles = navigation.filter { it.link != null }.sortedBy { !it.link?.fragment.isNullOrEmpty() }
                .distinctBy { it.link?.entry }.associate { it.link?.entry to it.title }
            val chapters = readingOrder.mapIndexed { index, item -> EpubChapter(titles[item.name] ?: "第 ${index + 1} 节", item.name) }
            if (chapters.isEmpty()) throw IOException("电子书中没有可阅读的章节")
            val contents = if (navigation.none { it.link != null }) emptyList() else navigation.map {
                EpubContents(it.title, positions[it.link?.entry], it.link?.fragment.orEmpty(), it.level)
            }
            EpubBook(file, chapters, contents)
        }

        private fun navigation(zip: ZipFile, items: Collection<PackageItem>, spineNcx: PackageItem?): List<NavItem> {
            val nav = items.firstOrNull { "nav" in it.properties.split(' ') }
            val modern = nav?.let { item ->
                runCatching {
                    val html = required(zip, item.name, MaxMetadata).toString(Charsets.UTF_8)
                    val document = Jsoup.parse(html)
                    val menus = document.select("nav")
                    val toc = menus.firstOrNull { "toc" in it.attr("epub:type").split(' ') }
                        ?: menus.singleOrNull { !it.hasAttr("epub:type") }
                    toc?.select("li")?.asSequence()?.mapNotNull { row ->
                        val label = row.children().firstOrNull { it.tagName() in setOf("a", "span") } ?: return@mapNotNull null
                        val title = label.text().take(180).ifBlank { return@mapNotNull null }
                        val level = row.parents().count { it.tagName() == "li" } + 1
                        val link = if (label.tagName() == "a") resolve(item.name, label.attr("href")) ?: return@mapNotNull null else null
                        NavItem(title, link, level)
                    }?.take(2_000)?.toList().orEmpty()
                }.getOrDefault(emptyList())
            }.orEmpty()
            if (modern.any { it.link != null }) return modern
            val ncx = spineNcx ?: items.firstOrNull { it.mime == "application/x-dtbncx+xml" } ?: return emptyList()
            return runCatching {
                val xml = required(zip, ncx.name, MaxMetadata).toString(Charsets.UTF_8)
                Jsoup.parse(xml, "", Parser.xmlParser()).select("navMap navPoint").asSequence().mapNotNull { point ->
                    val title = point.children().firstOrNull { it.tagName() == "navLabel" }
                        ?.text()?.take(180)?.takeIf(String::isNotBlank) ?: return@mapNotNull null
                    val path = point.children().firstOrNull { it.tagName() == "content" }?.attr("src").orEmpty()
                    val link = resolve(ncx.name, path) ?: return@mapNotNull null
                    NavItem(title, link, point.parents().count { it.tagName() == "navPoint" } + 1)
                }.take(2_000).toList()
            }.getOrDefault(emptyList())
        }

        private fun visit(bytes: ByteArray, tag: (XmlPullParser) -> Unit) {
            val xml = Xml.newPullParser().apply {
                setFeature(XmlPullParser.FEATURE_PROCESS_DOCDECL, false)
                setInput(ByteArrayInputStream(bytes), null)
            }
            while (xml.eventType != XmlPullParser.END_DOCUMENT) {
                if (xml.eventType == XmlPullParser.DOCDECL) throw IOException("电子书声明格式不受支持")
                if (xml.eventType == XmlPullParser.START_TAG) tag(xml)
                xml.nextToken()
            }
        }

        private fun required(zip: ZipFile, name: String, limit: Int): ByteArray {
            val entry = zip.getEntry(name) ?: throw IOException("电子书缺少章节文件")
            if (entry.isDirectory || entry.size > limit) throw IOException("章节资源超过大小限制")
            return zip.getInputStream(entry).use { readBounded(it, limit) }
        }

        private fun base(name: String) = URI("https", Host, "/$name", null)

        private fun resolve(from: String, href: String): Link? {
            if (href.isBlank() || href.length > 1000 || '\\' in href) return null
            return runCatching {
                val uri = base(from).resolve(href.replace(" ", "%20")).normalize()
                val name = uri.path.orEmpty().removePrefix("/")
                if (uri.host != Host || uri.scheme != "https" || uri.port != -1 || uri.userInfo != null ||
                    name.isBlank() || name.split('/').any { it in setOf("..", ".", "") }) return@runCatching null
                Link(name, uri.rawFragment)
            }.getOrNull()
        }

        private fun mime(name: String): String? = when (name.substringAfterLast('.').lowercase()) {
            "jpg", "jpeg" -> "image/jpeg"
            "png" -> "image/png"
            "gif" -> "image/gif"
            "webp" -> "image/webp"
            "avif" -> "image/avif"
            else -> null
        }
    }
}
