package app.marxistlibrary.reader.export

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import app.marxistlibrary.reader.LibraryApp
import app.marxistlibrary.reader.catalog.ArchiveMarkup
import app.marxistlibrary.reader.catalog.Chapter
import app.marxistlibrary.reader.catalog.OpenPage
import app.marxistlibrary.reader.catalog.PageFormat
import app.marxistlibrary.reader.reader.EpubBook
import app.marxistlibrary.reader.sources.ArchiveRef
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.first
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

internal data class ExportPlan(
    val page: OpenPage, val book: BookInfo, val choices: List<Chapter>, val selected: Set<Int>,
    val options: ExportOptions, val local: Set<String>, val network: Boolean = false, val nested: Boolean = false
) {
    val original get() = page.format == PageFormat.PDF || page.format == PageFormat.EPUB
    val raw get() = options.format == Format.ORIGINAL
    val packed get() = !raw && options.zip && (selected.size > 1 || nested)
    val info get() = book.copy(partial = !raw && (book.partial || selected.size < choices.size))
    val ext get() = if (raw) page.format.name.lowercase() else if (packed) "zip" else options.format.ext
    val mime get() = if (packed) "application/zip" else if (raw) Format.valueOf(page.format.name).mime else options.format.mime
    val filename get() = info.filename(options, ext)
    val pictures get() = options.illustrations && options.format in setOf(Format.WORD, Format.EPUB, Format.PDF)
}

internal data class ExportResult(val file: File, val mime: String, val preview: String, val warnings: String, val count: Int)

internal fun OpenPage.exportable() {
    require(details.downloadsAllowed && !Regex("禁止(转载|复制)|不得(转载|复制)").containsMatchIn(details.rights)) {
        "原文有限制，请分享原文链接"
    }
}

internal fun OpenPage.exportChapters() = chapters.filter {
    it.navigable && ArchiveMarkup.supportedPath(it.ref.path)
}.distinctBy { it.ref.path }

internal suspend fun LibraryApp.exportPage(ref: ArchiveRef, network: Boolean): OpenPage {
    val wifi = settings.current().wifiOnly
    val active = mirrors.activeNetwork()
    val allow = network && (!wifi || mirrors.isWifi(active))
    return archive.open(ref, forDownload = true, network = if (wifi) active else null, localOnly = !allow)
}

internal fun InputStream.copyChecked(output: OutputStream, check: () -> Unit) {
    val buffer = ByteArray(64 * 1024)
    while (true) {
        check()
        val n = read(buffer)
        if (n < 0) break
        output.write(buffer, 0, n)
    }
}

// One task per ViewModel. Only one chapter is retained in ZIP mode.
internal class ExportTask(private val app: LibraryApp, private val plan: ExportPlan, private val work: File,
    private val progress: (String) -> Unit) {
    private val archive = app.archive
    private val options = plan.options
    private val parts = mutableListOf<Part>()
    private val seen = hashSetOf(plan.page.ref.path)
    private val names = EntryNames()
    private var count = 0
    private var chars = 0L
    private var pixels = 0L
    private var missingImages = 0
    private var preview = ""
    private val rights = plan.page.details.rights
    private val title = plan.info.title(options)
    private val author = plan.book.author

    suspend fun generate(destination: File): ExportResult {
        plan.page.exportable()
        val context = currentCoroutineContext()
        val check = { context.ensureActive() }
        val root = plan.page
        archive.files.checkSpace(if (plan.raw) root.file?.length() ?: 0 else 0)
        if (plan.raw) {
            require(plan.original)
            requireNotNull(root.file).inputStream().use { input ->
                destination.outputStream().use { input.copyChecked(it, check) }
            }
            return ExportResult(destination, plan.mime, root.title, "", 1)
        }
        require(plan.selected.isNotEmpty()) { "请至少选择一章" }
        suspend fun collect(zip: ZipOutputStream?) {
            val epub = if (root.format == PageFormat.EPUB) EpubBook.open(requireNotNull(root.file)) else null
            for ((number, index) in plan.selected.sorted().withIndex()) {
                check()
                val chapter = plan.choices[index]
                progress("正在整理 ${number + 1} / ${plan.selected.size}　${chapter.title}")
                when (root.format) {
                    PageFormat.DIRECTORY -> visit(chapter, emptyList(), zip)
                    PageFormat.EPUB -> epubPart(root, requireNotNull(epub), index, chapter.title, emptyList(), zip)
                    PageFormat.ARTICLE -> article(root, chapter.title, emptyList(), zip)
                    PageFormat.PDF -> error("PDF 请保存原件")
                }
            }
        }
        if (plan.packed) ZipOutputStream(destination.outputStream().buffered()).use { collect(it) }
        else {
            collect(null)
            require(parts.isNotEmpty()) { "没有可导出的正文" }
            progress("正在生成 ${options.format.label}，共 $count 章")
            writeDocument(ExportBook(title, author, parts, options), destination, check)
        }
        require(count > 0) { "没有可导出的正文" }
        return ExportResult(destination, plan.mime, preview, if (missingImages == 0) "" else
            "$missingImages 张插图未能嵌入，已使用说明文字代替", count)
    }

    private suspend fun visit(chapter: Chapter, folders: List<String>, zip: ZipOutputStream?) {
        currentCoroutineContext().ensureActive()
        val path = chapter.ref.path
        if (!seen.add(path)) return
        require(seen.size <= 501 && folders.size <= 5) { "目录过大，请按卷分批导出" }
        val release = archive.keepOpen(path)
        try {
            progress("正在读取　${chapter.title}")
            val page = app.exportPage(chapter.ref, plan.network)
            page.exportable()
            when (page.format) {
                PageFormat.ARTICLE -> article(page, chapter.title, folders, zip)
                PageFormat.DIRECTORY -> {
                    require(plan.nested) { "包含子目录《${chapter.title}》，请开启“包含分卷”或单独选章" }
                    val entry = archive.entry(path)
                    require(path != "/chinese/" && entry?.category !in setOf("作者", "专题", "词典")) { "请进入《${chapter.title}》后选取具体作品" }
                    val children = page.exportChapters()
                    require(children.isNotEmpty()) { "目录中没有可识别正文" }
                    val prefix = path.substringBefore('?').substringBeforeLast('/') + "/"
                    require(children.all { it.ref.path.startsWith(prefix) }) { "《${chapter.title}》包含跨目录链接，请单独选章" }
                    for (child in children) visit(child, folders + chapter.title, zip)
                }
                PageFormat.EPUB -> {
                    val book = EpubBook.open(requireNotNull(page.file))
                    for (index in book.chapters.indices) epubPart(page, book, index, book.chapters[index].title, folders + chapter.title, zip)
                }
                PageFormat.PDF -> {
                    require(zip != null) { "《${chapter.title}》为 PDF，请按章打包以保留原件，或取消选择该项" }
                    val file = requireNotNull(page.file)
                    zip.putNextEntry(ZipEntry(entryName(folders, chapter.title, "pdf")))
                    val context = currentCoroutineContext()
                    file.inputStream().use { it.copyChecked(zip) { context.ensureActive() } }
                    zip.closeEntry()
                    count++
                }
            }
        } finally {
            release()
        }
    }

    private suspend fun article(page: OpenPage, name: String, folders: List<String>, zip: ZipOutputStream?) {
        val file = requireNotNull(page.file) { "正文不在本机，请重新打开文献" }
        if (plan.pictures && plan.network && archive.missingIllustrations(page).isNotEmpty()) {
            val wifi = app.settings.current().wifiOnly
            val active = app.mirrors.activeNetwork()
            if (!wifi || app.mirrors.isWifi(active)) archive.saveIllustrations(page, if (wifi) active else null)
        }
        val illustrations = page.details.illustrations.associateBy { "${it.key}.${it.extension}" }
        val blocks = extractBlocks(file.readText()) { key ->
            picture {
                illustrations[key]?.let { archive.files.image(it.key, it.extension) }?.takeIf { it.isFile }?.inputStream()
            }
        }
        append(page, name, blocks, folders, zip)
    }

    private suspend fun epubPart(page: OpenPage, epub: EpubBook, index: Int, name: String, folders: List<String>, zip: ZipOutputStream?) {
        currentCoroutineContext().ensureActive()
        val section = epub.page(index)
        val blocks = extractBlocks(section.html) { token -> picture { epub.image(section, token)?.input } }
        append(page, name, blocks, folders, zip, index)
    }

    // Normalize only approved local resources, bounding decoded image memory independently of source bytes.
    private fun picture(input: () -> InputStream?): Picture? {
        if (!plan.pictures) return null
        missingImages++
        val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        input()?.use { BitmapFactory.decodeStream(it, null, opts) }
        if (opts.outWidth !in 1..20000 || opts.outHeight !in 1..20000) return null
        while (maxOf(opts.outWidth, opts.outHeight) / opts.inSampleSize.coerceAtLeast(1) > 1280) {
            opts.inSampleSize = opts.inSampleSize.coerceAtLeast(1) * 2
        }
        opts.inJustDecodeBounds = false
        val image = input()?.use { BitmapFactory.decodeStream(it, null, opts) } ?: return null
        try {
            pixels += image.width.toLong() * image.height
            require(pixels <= if (options.format == Format.PDF) 8_000_000 else 50_000_000) { "插图过多，请按章打包或关闭插图" }
            val file = File.createTempFile("pic", ".png", work)
            file.outputStream().buffered().use { check(image.compress(Bitmap.CompressFormat.PNG, 100, it)) }
            missingImages--
            return Picture(file, image.width, image.height)
        } finally {
            image.recycle()
        }
    }

    private fun entryName(folders: List<String>, name: String, ext: String): String {
        val file = plan.info.filename(options, ext, name, count + 1, folders.lastOrNull().orEmpty())
        return names.claim((folders.map(::safeStem) + file).joinToString("/"))
    }

    private suspend fun append(page: OpenPage, name: String, blocks: List<Block>, folders: List<String>,
        zip: ZipOutputStream?, epubIndex: Int? = null) {
        val context = currentCoroutineContext()
        context.ensureActive()
        archive.files.checkSpace()
        require(blocks.isNotEmpty()) { "《$name》没有可读取的正文，请核对原文" }
        require(count < 500) { "超过 500 章，请分批导出" }
        val contents = blocks.toMutableList()
        if (contents.first().text == name && contents.size > 1 && contents.first().heading > 0) contents.removeAt(0)
        if (options.notes) {
            val marks = app.library.marks(page.ref.path).first().filter {
                (epubIndex == null || it.anchor.startsWith("epub:$epubIndex:")) &&
                    (it.selection.isNotBlank() || it.note.isNotBlank())
            }
            if (marks.isNotEmpty()) {
                contents.add(Block("我的高亮与笔记", 2))
                marks.forEach {
                    if (it.selection.isNotBlank()) contents.add(Block("摘录　" + it.selection))
                    if (it.note.isNotBlank()) contents.add(Block("笔记　" + it.note))
                }
            }
        }
        listOf(page.details.attribution, page.details.rights, rights).distinct().filter { it.isNotBlank() && it != author }
            .forEach { contents.add(Block(it)) }
        chars += contents.sumOf { it.text.length.toLong() + 80 }
        require(chars <= 3_000_000) { "文档过大，请按章打包或减少章节" }
        val part = Part(name, page.ref.copy(anchor = "").original, contents, folders.lastOrNull().orEmpty())
        if (preview.isEmpty()) preview = contents.take(8).joinToString("\n\n") { it.text.take(420) }.take(700)
        if (zip == null) parts.add(part.copy(title = (folders + name).joinToString(" / ")))
        else {
            val temp = File(work, "part")
            val partTitle = if (options.title.isBlank() && options.titleRule.isBlank()) name else "$title　$name"
            writeDocument(ExportBook(partTitle, author, listOf(part), options), temp) { context.ensureActive() }
            zip.putNextEntry(ZipEntry(entryName(folders, name, options.format.ext)))
            temp.inputStream().use { it.copyChecked(zip) { context.ensureActive() } }
            zip.closeEntry()
            temp.delete()
            contents.forEach { it.picture?.file?.delete() }
            chars = 0
            pixels = 0
        }
        count++
    }
}
