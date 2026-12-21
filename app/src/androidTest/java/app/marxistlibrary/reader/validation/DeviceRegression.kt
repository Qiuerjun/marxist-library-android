package app.marxistlibrary.reader.validation

import android.app.Activity
import android.app.Instrumentation
import android.content.Intent
import android.database.sqlite.SQLiteDatabase
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.pdf.PdfDocument
import android.os.Bundle
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import android.util.Log
import android.view.ActionMode
import android.view.Menu
import android.view.MenuItem
import android.view.accessibility.AccessibilityNodeInfo
import android.view.View
import android.view.ViewGroup
import android.view.MotionEvent
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.room.Room
import androidx.webkit.WebViewCompat
import androidx.work.WorkManager
import app.marxistlibrary.reader.CatalogEntry
import app.marxistlibrary.reader.Bookmark
import app.marxistlibrary.reader.catalog.Chapter
import app.marxistlibrary.reader.catalog.Illustration
import app.marxistlibrary.reader.catalog.OpenPage
import app.marxistlibrary.reader.catalog.PageDetails
import app.marxistlibrary.reader.export.*
import app.marxistlibrary.reader.excerpt.*
import app.marxistlibrary.reader.IndexCatalogTitles
import app.marxistlibrary.reader.DirectoryLink
import app.marxistlibrary.reader.DownloadItem
import app.marxistlibrary.reader.DownloadTask
import app.marxistlibrary.reader.Favorite
import app.marxistlibrary.reader.LibraryApp
import app.marxistlibrary.reader.LibraryDatabase
import app.marxistlibrary.reader.MainActivity
import app.marxistlibrary.reader.Paragraph
import app.marxistlibrary.reader.ReadingPosition
import app.marxistlibrary.reader.library.ReadingLibrary
import app.marxistlibrary.reader.SavedPage
import app.marxistlibrary.reader.catalog.Archive
import app.marxistlibrary.reader.catalog.SeedCatalog
import app.marxistlibrary.reader.catalog.PageFormat
import app.marxistlibrary.reader.reader.EpubBook
import app.marxistlibrary.reader.reader.IsolatedPdfBook
import app.marxistlibrary.reader.reader.LibrarySelectionMode
import app.marxistlibrary.reader.reader.ReaderWeb
import app.marxistlibrary.reader.search.ChineseText
import app.marxistlibrary.reader.settings.PdfReadingMode
import app.marxistlibrary.reader.settings.ReadingSettings
import app.marxistlibrary.reader.ui.CoverImages
import app.marxistlibrary.reader.ui.readerColors
import app.marxistlibrary.reader.sources.ArchiveRef
import app.marxistlibrary.reader.sources.ArchiveHttp
import app.marxistlibrary.reader.sources.MainSource
import app.marxistlibrary.reader.sources.Mirrors
import app.marxistlibrary.reader.sources.OfficialSources
import app.marxistlibrary.reader.sources.digest
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeout
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.UUID
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

// Run on a debug install with tools/device-regression.py. Each database and book is disposable.
class DeviceRegression : Instrumentation() {
    override fun onCreate(arguments: Bundle?) {
        super.onCreate(arguments)
        start()
    }

    override fun onStart() = runBlocking {
        val cases = mutableListOf<Pair<String, suspend () -> Unit>>(
            "Directory resolves a legacy paragraph inside a shared page" to { chapterResume(sharedPage = true) },
            "Article link switches chapters without splitting book progress" to { chapterResume() },
            "Chapter link keeps its explicit paragraph" to { chapterResume(fragment = "p35") },
            "Room 1 to 5" to { migrate(1) },
            "Room 2 to 5" to { migrate(2) },
            "Room 3 to 5" to { migrate(3) },
            "Room 4 to 5" to { migrate(4) },
            "Shelf bulk actions preserve unselected items and bookmarks" to ::removeShelfItems,
            "Shared download search index" to { sharedDownload() },
            "Scoped and paged catalog search" to { scopedSearch() },
            "Wi-Fi constraint change keeps saved files" to ::wifiChange,
            "Selected mirror preserves offline revision" to ::mirrorPreview,
            "EPUB search and chapter anchor" to ::epubSearch,
            "Excerpt templates, pagination and PNG sharing" to ::excerptImages,
            "Offline Word, PDF, EPUB, Markdown, TXT and ZIP with image and private notes" to ::exportDocuments,
            "EPUB 2 and EPUB 3 nested contents" to { epubContents() },
            "Bottom bar drag and pager preserve search state" to ::tabNavigation,
            "Shelf sorting and chapter completion labels" to ::shelfSorting,
            "Recent book opens directory before resuming its saved paragraph" to ::shelfDirectory,
            "Shelf and directory reuse the same local cover" to ::coverImages,
            "Settings toolbar and system back return one level at a time" to ::settingsNavigation,
            "WebView notes, highlights, search anchors and speech batches" to ::readerScript,
            "Anchored HTML keeps its position after recreation" to { recreateReader(epub = false) },
            "Anchored EPUB keeps its chapter and position after recreation" to { recreateReader(epub = true) },
            "Isolated PDF text and image pages" to ::isolatedPdf
        )
        val webView = WebViewCompat.getCurrentWebViewPackage(targetContext)?.versionName
            ?.substringBefore('.')?.toIntOrNull()
        if (webView != null && webView < 145) cases += "Old WebView PDF fallback and gestures" to { pdfReading(false) }
        else if (webView != null) cases += "Enhanced PDF shelf progress and bookmarks" to { pdfReading(true) }
        val report = mutableListOf<String>()
        var passed = 0
        for ((name, verify) in cases) {
            Log.i("ArchiveDeviceTest", name)
            try {
                verify()
                report += "PASS $name"
                passed++
            } catch (failure: Exception) {
                Log.e("ArchiveDeviceTest", name, failure)
                report += "FAIL $name — ${failure.message}"
            }
        }
        finish(if (passed == cases.size) Activity.RESULT_OK else Activity.RESULT_CANCELED, Bundle().apply {
            putString("stream", "\n" + report.joinToString("\n") + "\n$passed / ${cases.size} passed\n")
        })
    }

    private suspend fun excerptImages() {
        val text = "国家问题，现在无论在理论方面或在实践方面，都具有特别重大的意义。"
        val item = Excerpt(text, "国家与革命", "列宁", "第一版序言",
            "https://www.marxists.org/chinese/lenin/191708-09/01.htm", "私有记录")
        val style = PrintStyle(qr = true)
        for (binding in Binding.entries) {
            val proof = PrintPages(targetContext, item, style.binding(binding), Personal(focus = "国家问题"))
            check(proof.count == 1)
            val bitmap = proof.draw(0, 540)
            check(bitmap.width == 540 && bitmap.height >= 540)
            bitmap.recycle()
        }
        val pages = PrintPages(targetContext, item.copy(text = (text + "\n").repeat(9)),
            style.copy(ratio = Ratio.SQUARE), Personal(note = "批注"))
        check(pages.count > 2)
        val output = requireNotNull(pages.output(targetContext, true, null) {})
        val clips = requireNotNull(output.clipData)
        check(output.action == Intent.ACTION_SEND_MULTIPLE && clips.itemCount == pages.count)
        repeat(clips.itemCount) { i ->
            val uri = clips.getItemAt(i).uri
            targetContext.contentResolver.openInputStream(uri)!!.use {
                val image = android.graphics.BitmapFactory.decodeStream(it)
                check(image.width == 1080 && image.height == 1080)
                image.recycle()
            }
            targetContext.contentResolver.delete(uri, null, null)
        }
    }

    private suspend fun exportDocuments() {
        val app = targetContext.applicationContext as LibraryApp
        val folder = File(app.cacheDir, "exports/test-${UUID.randomUUID()}").apply { check(mkdirs()) }
        val dao = app.database.library()
        val base = "/chinese/fixtures/${UUID.randomUUID()}"
        val path = "$base/01.htm"
        val second = "$base/02.htm"
        val root = ArchiveRef("$base/index.htm")
        val chapters = listOf(Chapter(ArchiveRef(path), "第一章"), Chapter(ArchiveRef(second), "第二章"))
        val meta = PageDetails(chapters = chapters)
        val now = System.currentTimeMillis()
        val image = Illustration("$base/pic.png", digest(base), "png", "图一")
        val html = "<table><tr><td><b>散排正文</b><br>重要正文<br>署名</td></tr></table>" +
            "<img alt='图一' src='/image/${image.key}.png'>" + "<p>分页检查正文</p>".repeat(42)
        val first = app.archive.files.putBody("<!--$path-->" + html)
        val last = app.archive.files.putBody("<!--$second--><p>另一篇文献末尾</p>")
        val bookmark = Bookmark(UUID.randomUUID().toString(), root.path, path, "标题",
            first, "p1", "", 0, "高亮片段", "不应泄露的笔记", now)
        val page = OpenPage(root, "测试文集", PageFormat.DIRECTORY, meta)
        val plan = ExportPlan(page, BookInfo(page.title, "作者"), chapters, setOf(0, 1), ExportOptions(), setOf(path, second))
        try {
            val pic = app.archive.files.image(image.key, "png")
            pic.parentFile?.mkdirs()
            val bitmap = Bitmap.createBitmap(120, 80, Bitmap.Config.ARGB_8888)
            bitmap.eraseColor(Color.RED)
            pic.outputStream().use { check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)) }
            bitmap.recycle()
            val details = kotlinx.serialization.json.Json.encodeToString(PageDetails(illustrations = listOf(image), markupVersion = 2))
            dao.putPage(SavedPage(path, "第一章", "ARTICLE", first, details, "", null, null, now, now, 100))
            dao.putPage(SavedPage(second, "第二章", "ARTICLE", last, "{}", "", null, null, now, now, 100))
            dao.putBookmark(bookmark)
            suspend fun create(options: ExportOptions): File {
                val chosen = plan.copy(options = options)
                val result = ExportTask(app, chosen, folder) {}.generate(File(folder, chosen.filename))
                check(result.count == 2 && result.file.length() > 0 && result.warnings.isEmpty())
                val uri = androidx.core.content.FileProvider.getUriForFile(app, app.packageName + ".files", result.file)
                check(app.contentResolver.openInputStream(uri)?.use { it.read() } != -1)
                return result.file
            }
            val text = create(ExportOptions(format = Format.TEXT)).readText()
            check("重要正文" in text && "另一篇文献末尾" in text && "不应泄露" !in text)
            check("不应泄露" in create(ExportOptions(format = Format.MARKDOWN, notes = true)).readText())
            val pdf = create(ExportOptions(format = Format.PDF))
            val reader = IsolatedPdfBook(targetContext)
            try {
                reader.open(pdf)
                check(reader.count >= 3)
                reader.render(1).recycle()
            } finally {
                reader.close()
            }
            val epub = EpubBook.open(create(ExportOptions(format = Format.EPUB)))
            check(epub.chapters.size == 2 && "重要正文" in epub.page(0).html && epub.page(0).images.isNotEmpty())
            check("另一篇文献末尾" in epub.page(1).html)
            java.util.zip.ZipFile(create(ExportOptions())).use { doc ->
                check(doc.getEntry("word/media/img0.png") != null)
                val xml = doc.getInputStream(doc.getEntry("word/document.xml")).bufferedReader().use { it.readText() }
                check("重要正文" in xml && "不应泄露" !in xml)
                javax.xml.parsers.DocumentBuilderFactory.newInstance().apply { isNamespaceAware = true }
                    .newDocumentBuilder().parse(xml.byteInputStream())
            }
            java.util.zip.ZipFile(create(ExportOptions(format = Format.TEXT, zip = true, inner = "相同"))).use { zip ->
                check(zip.size() == 2 && zip.getEntry("相同.txt") != null && zip.getEntry("相同 (2).txt") != null)
            }
            val blocked = plan.copy(page = page.copy(details = meta.copy(downloadsAllowed = false)))
            check(runCatching { ExportTask(app, blocked, folder) {}.generate(File(folder, "blocked")) }.isFailure)
            val selected = plan.copy(selected = setOf(1), options = ExportOptions(format = Format.TEXT))
            val excerpt = ExportTask(app, selected, folder) {}.generate(File(folder, "excerpt.txt"))
            check("另一篇文献末尾" in excerpt.file.readText() && "重要正文" !in excerpt.file.readText())
            val missing = plan.copy(choices = listOf(Chapter(ArchiveRef("$base/missing.htm"), "缺章")), selected = setOf(0))
            check(runCatching { ExportTask(app, missing, folder) {}.generate(File(folder, "missing")) }.isFailure)
            val original = plan.copy(page = page.copy(format = PageFormat.PDF, file = pdf),
                options = ExportOptions(format = Format.ORIGINAL))
            val copy = ExportTask(app, original, folder) {}.generate(File(folder, "original.pdf"))
            check(copy.file.readBytes().contentEquals(pdf.readBytes()))
            val volume = "$base/volume.htm"
            val volumeBody = app.archive.files.putBody("<p>$volume</p>")
            try {
                val volumeData = kotlinx.serialization.json.Json.encodeToString(meta.copy(markupVersion = 2))
                dao.putPage(SavedPage(volume, "第一卷", "DIRECTORY", volumeBody, volumeData, "", null, null, now, now, 100))
                val nested = plan.copy(nested = true, selected = setOf(0, 1),
                    choices = listOf(Chapter(ArchiveRef(volume), "第一卷"), chapters.first()),
                    options = ExportOptions(format = Format.TEXT, zip = true))
                val packed = ExportTask(app, nested, folder) {}.generate(File(folder, "nested.zip"))
                java.util.zip.ZipFile(packed.file).use { zip ->
                    check(zip.size() == 2 && zip.entries().asSequence().all { it.name.startsWith("第一卷/") })
                }
            } finally {
                dao.removePage(volume, volumeBody)
                app.archive.files.body(volumeBody).delete()
            }
        } finally {
            dao.removeBookmark(bookmark.id)
            dao.removePage(path, first)
            dao.removePage(second, last)
            app.archive.files.body(first).delete()
            app.archive.files.body(last).delete()
            app.archive.files.image(image.key, "png").delete()
            folder.deleteRecursively()
        }
    }


    private suspend fun coverImages() {
        val cache = CoverImages()
        val path = "/chinese/test/index.htm"
        val file = File.createTempFile("cover", ".png", targetContext.cacheDir)
        try {
            val bitmap = Bitmap.createBitmap(384, 512, Bitmap.Config.ARGB_8888)
            file.outputStream().use { check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)) }
            val shelf = checkNotNull(cache.decode(file, null, 207))
            check(shelf.image.height == 256)
            cache.put(path, shelf)
            check(cache.get(path)?.image === shelf.image)
            check(cache.get("/chinese/another/index.htm") == null)
            check(cache.decode(file, cache.get(path), 207) === shelf)
            check(cache.decode(file, shelf, 414)?.image?.height == 512)
            repeat(40) { cache.put("/chinese/other/$it.htm", shelf) }
            check(cache.get(path) == null)
            cache.put(path, shelf)
            check(cache.get(path) === shelf)
            check(file.delete())
            check(cache.decode(file, shelf, 207) == null)
        } finally {
            file.delete()
        }
    }

    private fun migration() = IndexCatalogTitles((targetContext.applicationContext as LibraryApp).chinese)

    private fun migrate(version: Int) {
        val name = "regression-${UUID.randomUUID()}.db"
        val file = targetContext.getDatabasePath(name)
        file.parentFile?.mkdirs()
        val exported = context.assets.open("app.marxistlibrary.reader.LibraryDatabase/$version.json")
            .bufferedReader().use { JSONObject(it.readText()).getJSONObject("database") }
        try {
            SQLiteDatabase.openOrCreateDatabase(file, null).use { old ->
                val entities = exported.getJSONArray("entities")
                for (i in 0 until entities.length()) {
                    val table = entities.getJSONObject(i)
                    val tableName = table.getString("tableName")
                    old.execSQL(table.getString("createSql").replace("\${TABLE_NAME}", tableName))
                    table.optJSONArray("indices")?.let { indices ->
                        for (j in 0 until indices.length()) {
                            old.execSQL(indices.getJSONObject(j).getString("createSql").replace("\${TABLE_NAME}", tableName))
                        }
                    }
                    table.optJSONArray("contentSyncTriggers")?.let { old.execute(it) }
                }
                old.execute(exported.getJSONArray("setupQueries"))
                old.execSQL("INSERT INTO favorites VALUES (?, ?, '', '迁移样本', ?, 123)",
                    arrayOf(SamplePath, SamplePath, "著".repeat(if (version < 3) 520 else 500)))
                old.execSQL("INSERT INTO positions (edition,path,title,digest,anchor,quote,offset,updatedAt) VALUES (?, ?, '序言', ?, 'p1', '原文', 2, 123)",
                    arrayOf(SamplePath, SamplePath, "a".repeat(64)))
                old.execSQL("INSERT INTO mirrors (id,title,base) VALUES ('sample', '样本镜像', 'https://example.org/')")
                old.execSQL("INSERT INTO catalog VALUES ('sample', '/chinese/book.PDF?v=2', '', '資本論', '', '', 'document', 0, '资本论')")
                old.version = version
            }
            val database = Room.databaseBuilder(targetContext, LibraryDatabase::class.java, name)
                .addAutoMigrationSpec(migration()).build()
            try {
                val dao = database.library()
                check(dao.findCatalog("资本论", format = "PDF").single().foldedTitle == "资本论")
                check(dao.allFavorites().single().author.length == 500)
                check(dao.allFavorites().single().path == SamplePath)
                val position = requireNotNull(dao.position(SamplePath))
                check(position.progress == null && position.offset == 2 && position.anchor == "p1")
                dao.putPosition(position.copy(progress = 37))
                check(dao.position(SamplePath)?.progress == 37)
                check(!dao.customMirrors().single().allowLocalNetwork)
            } finally {
                database.close()
            }
        } finally {
            targetContext.deleteDatabase(name)
        }
    }

    private suspend fun removeShelfItems() {
        val database = Room.inMemoryDatabaseBuilder(targetContext, LibraryDatabase::class.java)
            .addAutoMigrationSpec(migration()).build()
        try {
            val library = ReadingLibrary(database)
            val refs = (1..3).map { ArchiveRef("/chinese/sample$it.htm") }
            refs.forEach { ref ->
                val row = ReadingPosition(ref.path, ref.path, "示例", "a".repeat(64), "p1", "段落", 0, 1, 22)
                library.save(row)
                library.favorite(ref, "示例", "作者", true)
                library.addMark(row)
            }
            library.removeShelfItems(refs.take(2).map { it.key }.toSet(), favorites = true)
            check(library.favoriteAnchor(refs.first().path).first() == null)
            check(library.favoriteAnchor(refs.last().path).first() == "")
            check(library.favorites.first().single().path == refs.last().path)
            check(library.history.first().size == 3)
            library.removeShelfItems(refs.takeLast(2).map { it.path }.toSet(), favorites = false)
            check(library.history.first().single().edition == refs.first().path)
            check(library.favorites.first().single().path == refs.last().path)
            check(library.bookmarks.first().size == 3)
            val output = java.io.ByteArrayOutputStream()
            library.export(output)
            val backup = library.extract(output.toByteArray().inputStream())
            val changed = backup.bookmarks.first()
            library.editMark(changed, "新批注")
            library.removePosition(backup.positions.single().edition)
            library.merge(backup)
            library.merge(backup)
            check(library.history.first() == backup.positions)
            val restored = library.bookmarks.first()
            check(restored.size == 3 && restored.single { it.id == changed.id }.note == "新批注")
        } finally {
            database.close()
        }
    }

    private suspend fun sharedDownload() {
        val database = Room.inMemoryDatabaseBuilder(targetContext, LibraryDatabase::class.java)
            .addAutoMigrationSpec(migration()).build()
        try {
            val dao = database.library()
            val digest = "a".repeat(64)
            val original = dao.createTask(DownloadTask(key = "original", root = SamplePath, title = "单篇", updatedAt = 1)).toInt()
            val batch = dao.createTask(DownloadTask(key = "batch", root = "/chinese/", title = "批量", updatedAt = 1)).toInt()
            dao.putPage(SavedPage(SamplePath, "样本", "ARTICLE", digest, "{}", "", null, null, 1, 1, 1))
            dao.putDownloadItems(listOf(DownloadItem(original, SamplePath, "文献", digest = digest),
                DownloadItem(batch, SamplePath, "文献")))
            dao.replaceParagraphs(SamplePath, sequence {
                repeat(2_500) { index ->
                    yield(Paragraph(path = SamplePath, digest = digest, anchor = "a$index",
                        text = "普通正文", normalized = "普通正文", terms = "普通 通正 正文"))
                }
                yield(Paragraph(path = SamplePath, digest = digest, anchor = "last",
                    text = "示例正文", normalized = "示例正文", terms = "示例 例正 正文"))
            })
            check(dao.findParagraphs("\"示例\"", "示例").size == 1)
            check(dao.offlinePaths().first() == listOf(SamplePath))
            dao.removeDownload(batch)
            check(dao.findParagraphs("\"示例\"", "示例").size == 1)
            dao.removeDownload(original)
            check(dao.offlinePaths().first().isEmpty())
            check(dao.findParagraphs("\"示例\"", "示例").isEmpty())
            val selected = dao.createTask(DownloadTask(key = "selected", root = "/chinese/book/", title = "选章",
                state = "PAUSED", updatedAt = 2)).toInt()
            dao.putDownloadItems(listOf(DownloadItem(selected, SamplePath, "已下载", digest = digest),
                DownloadItem(selected, "/chinese/unread.htm", "未完成")))
            check(dao.offlinePaths().first() == listOf(SamplePath))
            dao.putDownloadItems(listOf(DownloadItem(selected, SamplePath, "失效版本", digest = "b".repeat(64))))
            check(dao.offlinePaths().first().isEmpty())
        } finally {
            database.close()
        }
    }

    private suspend fun epubSearch() {
        val file = File.createTempFile("regression-", ".epub", targetContext.cacheDir)
        try {
            ZipOutputStream(file.outputStream()).use { zip ->
                zip.text("META-INF/container.xml", "<container><rootfiles><rootfile full-path='book.opf'/></rootfiles></container>")
                zip.text("book.opf", """
                    <package><manifest><item id="a" href="a.xhtml" media-type="application/xhtml+xml"/>
                    <item id="b" href="b.xhtml" media-type="application/xhtml+xml"/></manifest>
                    <spine><itemref idref="a"/><itemref idref="b"/></spine></package>
                """.trimIndent())
                zip.text("a.xhtml", "<html><body><p id='first'>第一节正文</p></body></html>")
                zip.text("b.xhtml", "<html><body><p id='needle'>第二节离线检索样本</p></body></html>")
            }
            val epub = EpubBook.open(file)
            val report = epub.search("离线检索", ChineseText(emptyMap())::fold) {}
            val hit = report.matches.single()
            check(hit.chapter == 1 && !report.limited && report.skipped == 0)
            check(epub.page(hit.chapter).html.contains("id=\"${hit.anchor}\""))
        } finally {
            file.delete()
        }
    }

    private fun scopedSearch() {
        val database = Room.inMemoryDatabaseBuilder(targetContext, LibraryDatabase::class.java)
            .addAutoMigrationSpec(migration()).build()
        try {
            val dao = database.library()
            val collection = "/chinese/fixtures/collection/index.htm"
            val volume = "/chinese/fixtures/collection/volume/index.htm"
            val other = "/chinese/fixtures/other.htm"
            dao.putDirectoryLinks(listOf(DirectoryLink(volume, collection, "文集"),
                DirectoryLink(SamplePath, volume, "第一卷"), DirectoryLink(collection, volume, "回环目录")))
            dao.putCatalog(listOf(
                CatalogEntry(SamplePath, SamplePath, "", "试读正文", "作者甲", searchable = "试读正文", foldedTitle = "试读正文"),
                CatalogEntry(other, other, "", "另一个正文", "作者乙", searchable = "另一个正文")
            ))
            dao.putCatalog(List(10_000) { number ->
                val path = "/chinese/fixtures/$number.htm"
                CatalogEntry(path, path, "", "试读 $number", searchable = "试读 $number", foldedTitle = "试读 $number")
            } + listOf(
                CatalogEntry("exact", "/chinese/book.pdf", "", "試讀", rank = 99999, searchable = "试读", foldedTitle = "试读"),
                CatalogEntry("nav", "/chinese/", "", "返回", searchable = "试读"),
                CatalogEntry("author", other, "", "作品", "试读", searchable = "作品 试读", foldedTitle = "作品")
            ))
            val started = SystemClock.elapsedRealtime()
            val first = dao.findCatalog("试读", limit = 61)
            Log.i("ArchiveDeviceTest", "10k catalog, first page: ${SystemClock.elapsedRealtime() - started} ms")
            check(first.size == 61 && first.first().key == "exact")
            check(dao.findCatalog("试读", offset = 60).first() == first.last())
            check(dao.findCatalog("试读", offset = 10_002).single().key == "author")
            check(dao.findCatalog("试读", format = "PDF").single().key == "exact")
            dao.putCatalog(listOf(
                CatalogEntry("volume", volume, "", "文集增补", kind = "directory", searchable = "文集增补", foldedTitle = "文集增补"),
                CatalogEntry("volume#1", volume, "1", "文集", kind = "directory", searchable = "文集", foldedTitle = "文集"),
                CatalogEntry("root", collection, "", "文集目录", kind = "directory", searchable = "文集目录", foldedTitle = "文集目录")
            ))
            check(dao.findDirectories("文集", 1, 0).single().key == "volume#1")
            check(dao.findDirectories("文集", 2, 1).single().key == "root")
            check(dao.findCatalog("正文", "作者甲", collection).single().path == SamplePath)
            for (path in listOf(SamplePath, other)) dao.replaceParagraphs(path, sequence {
                for (number in 0..160) yield(Paragraph(path = path, digest = digest(path), anchor = "p$number",
                    text = "匹配正文", normalized = "匹配正文", terms = "匹配 配正 正文"))
            })
            val last = dao.findParagraphs("\"匹配\"", "匹配", "作者甲", collection, 60, 160).single()
            check(last.path == SamplePath && last.anchor == "p160")
        } finally {
            database.close()
        }
    }

    private suspend fun wifiChange() {
        val app = targetContext.applicationContext as LibraryApp
        val dao = app.database.library()
        val old = app.settings.current().wifiOnly
        val retryAt = System.currentTimeMillis() + 60_000
        val id = dao.createTask(DownloadTask(key = UUID.randomUUID().toString(), root = SamplePath,
            title = "网络约束样本", retryAt = retryAt, updatedAt = System.currentTimeMillis())).toInt()
        val saved = DownloadItem(id, SamplePath, "已下载章节", digest = digest(SamplePath))
        try {
            dao.putDownloadItems(listOf(saved))
            app.downloads.setWifiOnly(!old)
            val first = requireNotNull(dao.task(id))
            app.downloads.setWifiOnly(old)
            val second = requireNotNull(dao.task(id))
            check(second.generation == first.generation + 1 && second.retryAt == retryAt)
            check(dao.items(id).single() == saved)
            val workers = WorkManager.getInstance(targetContext)
            val work = withTimeout(10_000) {
                workers.getWorkInfosForUniqueWorkFlow("archive-download-$id-${second.generation}").first { it.isNotEmpty() }
            }
            check(work.any { (if (old) "archive-wifi" else "archive-connected") in it.tags })
        } finally {
            app.downloads.remove(id)
            app.downloads.setWifiOnly(old)
        }
    }

    private suspend fun mirrorPreview() {
        val app = targetContext.applicationContext as LibraryApp
        val database = Room.inMemoryDatabaseBuilder(targetContext, LibraryDatabase::class.java)
            .addAutoMigrationSpec(migration()).build()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val http = ArchiveHttp(OkHttpClient.Builder().addInterceptor { chain ->
            Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1).code(200).message("OK")
                .body("<title>镜像上的试读文献</title><p>镜像当前提供的独立正文版本，供验证切换后仍保留离线阅读的副本。</p>"
                    .toResponseBody("text/html; charset=UTF-8".toMediaType())).build()
        }.build())
        val dao = database.library()
        val source = OfficialSources.first { it.id != MainSource.id }
        val mirrors = Mirrors(targetContext, dao, app.settings, http)
        val archive = Archive(database, SeedCatalog(targetContext, app.chinese), app.archive.files, app.chinese,
            app.settings, mirrors, http, scope)
        val ref = ArchiveRef("/chinese/fixtures/${UUID.randomUUID()}.htm")
        val offline = archive.files.putBody("<p>离线保存的正文 ${ref.path}</p>")
        val now = System.currentTimeMillis()
        val release = archive.keepOpen(ref.path)
        try {
            val task = dao.createTask(DownloadTask(key = ref.path, root = ref.path, title = "离线文献", updatedAt = now)).toInt()
            dao.putDownloadItems(listOf(DownloadItem(task, ref.path, "离线文献", digest = offline)))
            dao.putPage(SavedPage(ref.path, "离线文献", "ARTICLE", offline, "{}", MainSource.id, null, null, now, now, 1))
            val root = "/chinese/fixtures/collection/"
            val volume = root + "v1/"
            val metadata = """{"chapters":[{"ref":{"path":"${ref.path}"},"title":"第一章"},{"ref":{"path":"${volume}2.htm"},"title":"第二章"}]}"""
            dao.putPage(SavedPage(volume, "第一卷", "DIRECTORY", offline, metadata, "", null, null, now, now, 1))
            dao.putDirectoryLinks(listOf(DirectoryLink(ref.path, volume, "第一卷"), DirectoryLink(volume, root, "文集")))
            for (edition in listOf(volume, root)) {
                check(archive.resumeChapters(ref.path, edition).map { it.title } == listOf("第一章", "第二章"))
            }
            check(archive.resumeChapters(ref.path, "/chinese/unrelated/").isEmpty())
            val library = ReadingLibrary(database)
            val saved = ReadingPosition(root, ref.path, "第一章", offline, "p35", "", 0, now)
            dao.putPosition(saved)
            val directory = OpenPage(ArchiveRef(root), "文集", PageFormat.DIRECTORY,
                PageDetails(chapters = listOf(Chapter(ArchiveRef(volume), "第一卷"))))
            check(archive.lastChapter(directory, saved) == directory.chapters.single())
            // The directory may exceed the SQLite bind limit, and its last read
            // chapter need not appear in the 100 most recent shelf entries.
            val editions = (1..1100).mapTo(mutableSetOf()) { "$root$it.htm" } + root + ref.path
            val legacy = saved.copy(edition = ref.path, updatedAt = now + 1)
            dao.putPosition(legacy)
            repeat(101) { dao.putPosition(saved.copy(edition = "/chinese/other/$it.htm", updatedAt = now + 2)) }
            check(library.directoryPosition(editions).first() == legacy)
            dao.putPosition(saved.copy(updatedAt = now + 3))
            check(library.directoryPosition(editions).first()?.edition == root)
            val online = archive.open(ref, selectedSource = source.id)
            check(online.onlinePreview && online.digest != offline && online.source == source.id)
            try {
                check(archive.open(ref).let { it.downloaded && it.digest == offline })
                check(dao.items(task).single().digest == offline)
            } finally {
                online.file?.delete()
            }
        } finally {
            release()
            scope.cancel()
            archive.files.body(offline).delete()
            database.close()
        }
    }

    private fun epubContents() {
        for (old in listOf(false, true)) {
            val file = File.createTempFile("contents-", ".epub", targetContext.cacheDir)
            try {
                ZipOutputStream(file.outputStream()).use { zip ->
                    zip.text("META-INF/container.xml", "<container><rootfiles><rootfile full-path='book.opf'/></rootfiles></container>")
                    val toc = if (old) """href="toc.ncx" media-type="application/x-dtbncx+xml""""
                        else """href="nav.xhtml" media-type="application/xhtml+xml" properties="nav""""
                    zip.text("book.opf", """<package><manifest><item id="a" href="a.xhtml" media-type="application/xhtml+xml"/>
                        <item id="contents" $toc/></manifest><spine toc="contents"><itemref idref="a"/></spine></package>""")
                    zip.text("a.xhtml", "<html><body><h2 id='first'>第一节</h2><p>正文</p><h2 id='second'>第二节</h2></body></html>")
                    if (old) zip.text("toc.ncx", """<ncx><navMap><navPoint><navLabel><text>第一节</text></navLabel>
                        <content src="a.xhtml#first"/><navPoint><navLabel><text>第二节</text></navLabel>
                        <content src="a.xhtml#second"/></navPoint></navPoint></navMap></ncx>""")
                    else zip.text("nav.xhtml", """<html><body><nav epub:type="toc"><ol><li><a href="a.xhtml#first">第一节</a>
                        <ol><li><a href="a.xhtml#second">第二节</a></li></ol></li></ol></nav></body></html>""")
                }
                val book = EpubBook.open(file)
                check(book.contents.map { it.chapter } == listOf(0, 0))
                check(book.contents.map { it.level } == listOf(1, 2))
                check(book.contents.map { it.anchor } == listOf("first", "second"))
                check(book.page(0).headings.map { it.id } == listOf("first", "second"))
            } finally {
                file.delete()
            }
        }
    }

    private fun tap(bounds: Rect) {
        val command = "input tap ${bounds.centerX()} ${bounds.centerY()}"
        ParcelFileDescriptor.AutoCloseInputStream(uiAutomation.executeShellCommand(command)).use { it.readBytes() }
    }

    private suspend fun settledResult(label: String): Rect {
        // A fling may still be travelling when accessibility first sees the row.
        var previous = awaitControl(label, text = true)
        var stable = 0
        repeat(24) {
            delay(120)
            val current = awaitControl(label, text = true)
            stable = if (current == previous && !current.isEmpty) stable + 1 else 0
            if (stable >= 3) return current
            previous = current
        }
        error("Result did not settle: $label at $previous")
    }

    private suspend fun tabNavigation() {
        val activity = startActivitySync(Intent(targetContext, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        try {
            settledResult("浏览文库")
            val window = activity.window.decorView
            val width = window.width
            val y = window.height / 2
            val left = width / 6
            val right = width - left
            var bar = 0
            runOnMainSync {
                val bottom = ViewCompat.getRootWindowInsets(window)?.getInsets(WindowInsetsCompat.Type.navigationBars())?.bottom ?: 0
                bar = window.height - bottom - (30 * window.resources.displayMetrics.density).toInt()
            }
            swipe(left, bar, right, bar)
            awaitControl("设置与备份")
            delay(600)
            swipe(left, y, right, y)
            awaitControl("常用作者", text = true)
            delay(600)
            // Hardware typing must not bring the retained home page into view behind the sheet.
            tap(settledResult("筛选"))
            tap(settledResult("按作者"))
            tap(settledResult("作者名"))
            ParcelFileDescriptor.AutoCloseInputStream(uiAutomation.executeShellCommand("input text zzzz")).use { it.readBytes() }
            settledResult("没有匹配的作者")
            val beforeClear = awaitControl("返回")
            tap(awaitControl("清空筛选词"))
            settledResult("全部作者")
            val afterClear = awaitControl("返回")
            check(kotlin.math.abs(beforeClear.top - afterClear.top) < 5) {
                "Clearing the filter moved the back button: $beforeClear to $afterClear"
            }
            tap(afterClear)
            tap(settledResult("查看结果"))
            settledResult("常用作者")
            tap(awaitControl("马克思", text = true))
            val clear = awaitControl("清空搜索")
            swipe(left, clear.centerY(), right, clear.centerY())
            delay(550)
            awaitControl("清空搜索")
            // The results after the author vary with the directories already synchronised.
            val author = "作者"
            val before = settledResult(author)
            val distance = (85 * window.resources.displayMetrics.density).toInt()
            swipe(width / 2, y + distance, width / 2, y, duration = 760)
            val result = settledResult(author)
            check(before.top - result.top > distance / 2) { "Vertical scrolling did not move the result" }
            swipe(right, y, left, y)
            awaitControl("设置与备份")
            delay(600)
            swipe(right, bar, width / 2, bar)
            val restored = settledResult(author)
            check(kotlin.math.abs(result.top - restored.top) < 5) { "Search position changed: $result to $restored" }
            sendKeyDownUpSync(android.view.KeyEvent.KEYCODE_BACK)
            awaitControl("浏览文库", text = true)
            delay(550)
            // Inject consecutive taps without waiting for a shell process between taps.
            fun tapTab(x: Int) {
                val down = SystemClock.uptimeMillis()
                for (action in listOf(MotionEvent.ACTION_DOWN, MotionEvent.ACTION_UP)) {
                    val event = MotionEvent.obtain(down, SystemClock.uptimeMillis(), action, x.toFloat(), bar.toFloat(), 0)
                    try { sendPointerSync(event) } finally { event.recycle() }
                }
            }
            tapTab(right)
            delay(110)
            tapTab(left)
            delay(550)
            awaitControl("浏览文库", text = true)
            swipe(left, bar, right, bar)
            tapTab(width / 2)
            delay(850)
            val afterShortcut = settledResult(author)
            check(kotlin.math.abs(result.top - afterShortcut.top) < 5) {
                "Rapid tab changes lost the search position: $result to $afterShortcut"
            }
            // Unlike a pager swipe, tapping the search field explicitly requests keyboard input.
            tapTab(left)
            settledResult("浏览文库")
            val root = uiAutomation.rootInActiveWindow
            val hint = if (accessible(root, "搜索作者、作品与离线正文", true) != null)
                "搜索作者、作品与离线正文" else "搜索文库与离线正文"
            tap(settledResult(hint))
            awaitControl("清空搜索")
            withTimeout(5_000) {
                while (uiAutomation.rootInActiveWindow?.findFocus(AccessibilityNodeInfo.FOCUS_INPUT)?.isEditable != true) delay(100)
            }
        } finally {
            runOnMainSync { activity.finish() }
            waitForIdleSync()
        }
    }

    private suspend fun shelfSorting() {
        val dao = (targetContext.applicationContext as LibraryApp).database.library()
        val prefix = "/chinese/fixtures/${UUID.randomUUID()}"
        val paths = listOf("$prefix-a.htm", "$prefix-b.epub")
        // Chinese titles may collate before Latin letters and move both samples off screen.
        val titles = listOf("0002 阅读样本", "0001 阅读样本")
        var activity: Activity? = null
        try {
            val now = System.currentTimeMillis()
            paths.forEachIndexed { index, path ->
                dao.putFavorite(Favorite(path, path, "", titles[index], "", now - index))
                dao.putPosition(ReadingPosition(path, path, titles[index], digest(path),
                    if (index == 0) "p2" else "epub:1:p2", "", 0, now - index, if (index == 0) 35 else 100))
            }
            activity = startActivitySync(Intent(targetContext, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            settledResult("浏览文库")
            val window = activity.window.decorView
            var bar = 0
            runOnMainSync {
                val bottom = ViewCompat.getRootWindowInsets(window)?.getInsets(WindowInsetsCompat.Type.navigationBars())?.bottom ?: 0
                bar = window.height - bottom - (30 * window.resources.displayMetrics.density).toInt()
            }
            swipe(window.width / 6, bar, window.width * 5 / 6, bar)
            awaitControl("设置与备份")
            fun firstAppearsBefore(first: Rect, second: Rect) =
                first.top < second.top || first.top == second.top && first.left < second.left
            val initialTitle = settledResult(titles[0])
            check(firstAppearsBefore(initialTitle, awaitControl(titles[1], true)))
            awaitControl("《${titles[0]}》更多操作")
            tap(awaitControl("排序，当前时间从新到旧"))
            tap(awaitControl("按标题排序", text = true))
            awaitControl("排序，当前按标题排序")
            val sortedTitle = settledResult(titles[1])
            check(firstAppearsBefore(sortedTitle, awaitControl(titles[0], true)))
            check(sortedTitle.top >= initialTitle.top - 4) { "Title sort left the first cover above the viewport" }
            tap(awaitControl("最近阅读", text = true))
            // The completion label is also present in Favorites. Wait for the new
            // section before querying its toolbar, which has a separate sort order.
            settledResult("今天")
            if (android.os.Build.VERSION.SDK_INT >= 34) uiAutomation.clearCache()
            awaitControl("本章已读完", text = true)
            tap(awaitControl("排序，当前时间从新到旧"))
            tap(awaitControl("进度从高到低", text = true))
            awaitControl("排序，当前进度从高到低")
            val completed = settledResult("本章已读完")
            if (accessible(uiAutomation.rootInActiveWindow, "本篇 35%", true) != null) {
                check(firstAppearsBefore(completed, awaitControl("本篇 35%", true)))
            } else {
                // Other completed books can fill a cover grid. The lower-progress sample
                // must then be below the first screen, reachable by scrolling forward.
                val x = window.width / 2
                for (page in 1..8) {
                    swipe(x, bar * 4 / 5, x, bar * 2 / 5, duration = 650)
                    delay(500)
                    if (accessible(uiAutomation.rootInActiveWindow, "本篇 35%", true) != null) break
                }
            }
            // Repeated shortcuts must keep the shelf selection and the same visible rows.
            val row = settledResult("本篇 35%")
            repeat(2) {
                swipe(window.width * 5 / 6, bar, window.width / 6, bar)
                settledResult("浏览文库")
                swipe(window.width / 6, bar, window.width * 5 / 6, bar)
                awaitControl("排序，当前进度从高到低")
                val restored = settledResult("本篇 35%")
                check(kotlin.math.abs(restored.top - row.top) < 5) { "Shelf row moved: $row to $restored" }
            }
        } finally {
            runOnMainSync { activity?.finish() }
            waitForIdleSync()
            paths.forEach { dao.removeFavorite(it); dao.removePosition(it) }
        }
    }

    private suspend fun chapterResume(sharedPage: Boolean = false, fragment: String = "") {
        val app = targetContext.applicationContext as LibraryApp
        val dao = app.database.library()
        val prefix = "/chinese/fixtures/${UUID.randomUUID()}"
        val book = "$prefix/index.htm"
        val first = "$prefix/01.htm"
        val second = "$prefix/02.htm"
        val now = System.currentTimeMillis()
        val contents = if (sharedPage) """{"markupVersion":2,"chapters":[
            {"ref":{"path":"$second","anchor":"p1"},"title":"开篇"},
            {"ref":{"path":"$second","anchor":"p25"},"title":"续篇"}]}"""
        else """{"markupVersion":2,"chapters":[
            {"ref":{"path":"$first"},"title":"开篇"},
            {"ref":{"path":"$second"},"title":"续篇"}]}"""
        val directory = app.archive.files.putBody("<p>$book</p>")
        val article = app.archive.files.putBody("<!--$first--><p id='start' data-reading-anchor>" +
            "<a id='next' href='${ArchiveRef(second, fragment).original}'>下一章</a></p>")
        val body = app.archive.files.putBody("<!--$second-->" + (1..80).joinToString("") {
            "<p id='p$it' data-reading-anchor>这是续篇正文第 $it 段。</p>"
        })
        var activity: Activity? = null
        try {
            dao.putPage(SavedPage(book, "分章验证", "DIRECTORY", directory, contents, "", null, null, now, now, 100))
            dao.putPage(SavedPage(first, "开篇", "ARTICLE", article, "{}", "", null, null, now, now, 100))
            dao.putPage(SavedPage(second, "正文", "ARTICLE", body, "{}", "", null, null, now, now, 100))
            if (sharedPage) {
                dao.putPosition(ReadingPosition(book, second, "开篇", body, "p1", "", 0, now - 100, 0))
                dao.putPosition(ReadingPosition(second, second, "正文", body, "p35", "", 0, now, 42))
            }
            activity = startActivitySync(Intent(Intent.ACTION_SEND).setClass(targetContext, MainActivity::class.java)
                .setType("text/plain").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK).putExtra(Intent.EXTRA_TEXT, ArchiveRef(book).original))
            if (!sharedPage) {
                tap(settledResult("开篇"))
                val web = awaitReader(activity)
                delay(450)
                val location = IntArray(2)
                runOnMainSync { web.getLocationOnScreen(location) }
                val rect = JSONArray(javascript(web, """
                    (function(){var r = document.getElementById('next').getBoundingClientRect();
                        return [r.left,r.top,r.right,r.bottom].map(function(x){return Math.round(x*devicePixelRatio);});})()
                """.trimIndent()))
                tap(Rect(rect.getInt(0), rect.getInt(1), rect.getInt(2), rect.getInt(3)).apply {
                    offset(location[0], location[1])
                })
                withTimeout(10_000) {
                    while (dao.position(book)?.path != second && dao.position(second) == null) delay(100)
                }
                check(dao.position(book)?.path == second && dao.position(second) == null) {
                    "Book still at ${dao.position(book)?.path}, separate record: ${dao.position(second)?.anchor}"
                }
                if (fragment.isEmpty()) {
                    val next = awaitReader(activity)
                    check(javascript(next, "window.archiveReader.go({anchor:'p35'})") == "true")
                }
                sendKeyDownUpSync(android.view.KeyEvent.KEYCODE_BACK)
            }
            settledResult("续读")
            val marker = settledResult("上次读到这里")
            check(marker.centerY() > settledResult("续篇").centerY())
            tap(marker)
            val resumed = awaitReader(activity)
            withTimeout(8_000) {
                while (javascript(resumed, "Math.abs(document.getElementById('p35').getBoundingClientRect().top) < 80") != "true") delay(100)
                while (dao.position(book)?.anchor != "p35") delay(100)
            }
            if (sharedPage) {
                check(dao.position(second)?.updatedAt == now)
                settledResult("续篇")
                check(javascript(resumed, "window.archiveReader.go({anchor:'p8'})") == "true")
                settledResult("开篇")
                check(javascript(resumed, "window.archiveReader.go({anchor:'p35'})") == "true")
                settledResult("续篇")
            }
        } finally {
            runOnMainSync { activity?.finish() }
            waitForIdleSync()
            for ((path, digest) in listOf(book to directory, first to article, second to body)) {
                dao.removePosition(path)
                dao.removePage(path, digest)
                app.archive.files.body(digest).delete()
            }
        }
    }

    private suspend fun shelfDirectory() {
        val app = targetContext.applicationContext as LibraryApp
        val dao = app.database.library()
        val prefix = "/chinese/fixtures/${UUID.randomUUID()}"
        val book = "$prefix/index.htm"
        val chapter = "$prefix/02.htm"
        val title = "书架验证第二章"
        val now = System.currentTimeMillis()
        val contents = """{"markupVersion":2,"chapters":[
            {"ref":{"path":"$prefix/01.htm"},"title":"书架验证第一章"},
            {"ref":{"path":"$chapter"},"title":"$title"}]}"""
        val directory = app.archive.files.putBody("<p>$book</p>")
        val body = app.archive.files.putBody("<!--$chapter-->" + (1..80).joinToString("") {
            "<p id='p$it' data-reading-anchor>这是验证书架续读的正文第 $it 段。</p>"
        })
        var activity: Activity? = null
        try {
            dao.putPage(SavedPage(book, "书架验证目录", "DIRECTORY", directory, contents, "", null, null, now, now, 100))
            dao.putPage(SavedPage(chapter, title, "ARTICLE", body, "{}", "", null, null, now, now, 100))
            dao.putPosition(ReadingPosition(book, chapter, title, body, "p35", "", 0, now, 42))
            activity = startActivitySync(Intent(targetContext, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            settledResult("浏览文库")
            val window = activity.window.decorView
            var bar = 0
            runOnMainSync {
                val bottom = ViewCompat.getRootWindowInsets(window)?.getInsets(WindowInsetsCompat.Type.navigationBars())?.bottom ?: 0
                bar = window.height - bottom - (30 * window.resources.displayMetrics.density).toInt()
            }
            swipe(window.width / 6, bar, window.width * 5 / 6, bar)
            tap(settledResult("最近阅读"))
            tap(settledResult(title))
            awaitControl("书架验证第一章", text = true)
            awaitControl("上次读到这里", text = true)
            // System back dismisses the naming draft, then the export sheet, in that order.
            tap(settledResult("下载与更多"))
            tap(settledResult("导出与分享"))
            tap(settledResult("标题与文件名"))
            settledResult("文档标题")
            sendKeyDownUpSync(android.view.KeyEvent.KEYCODE_BACK)
            settledResult("仅分享链接")
            sendKeyDownUpSync(android.view.KeyEvent.KEYCODE_BACK)
            tap(settledResult("续读"))
            val reader = awaitReader(activity)
            withTimeout(8_000) {
                while (javascript(reader, "Math.abs(document.getElementById('p35').getBoundingClientRect().top) < 80") != "true") delay(100)
            }
            sendKeyDownUpSync(android.view.KeyEvent.KEYCODE_BACK)
            settledResult("续读")
            sendKeyDownUpSync(android.view.KeyEvent.KEYCODE_BACK)
            awaitControl("设置与备份")
            settledResult(title)
        } finally {
            runOnMainSync { activity?.finish() }
            waitForIdleSync()
            dao.removePosition(book)
            dao.removePage(chapter, body)
            dao.removePage(book, directory)
            app.archive.files.body(body).delete()
            app.archive.files.body(directory).delete()
        }
    }

    private suspend fun settingsNavigation() {
        val activity = startActivitySync(Intent(targetContext, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        try {
            tap(awaitControl("设置"))
            awaitControl("显示与阅读", text = true)
            delay(500)
            tap(awaitControl("应用外观", text = true))
            awaitControl("显示模式", text = true)
            delay(500)
            val width = activity.window.decorView.width
            val y = activity.window.decorView.height / 2
            swipe(width / 5, y, width / 3, y)
            delay(600)
            awaitControl("显示模式", text = true)
            swipe(width / 5, y, width * 4 / 5, y)
            awaitControl("显示与阅读", text = true)
            delay(600)
            tap(awaitControl("应用外观", text = true))
            awaitControl("显示模式", text = true)
            delay(500)
            tap(awaitControl("返回"))
            awaitControl("显示与阅读", text = true)
            delay(500)
            sendKeyDownUpSync(android.view.KeyEvent.KEYCODE_BACK)
            awaitControl("设置")
        } finally {
            runOnMainSync { activity.finish() }
            waitForIdleSync()
        }
    }

    private fun selectionToolbars(web: ReaderWeb) {
        var bounds: Rect? = null
        var nativeCount = 0
        var destroyed = 0
        var empty = false
        val callback = object : ActionMode.Callback2() {
            override fun onCreateActionMode(mode: ActionMode, menu: Menu): Boolean {
                if (mode !is LibrarySelectionMode) {
                    check(bounds == null) { "Both selection menus are active" }
                    nativeCount++
                }
                menu.add("复制")
                return true
            }

            override fun onPrepareActionMode(mode: ActionMode, menu: Menu) = false
            override fun onActionItemClicked(mode: ActionMode, item: MenuItem) = false
            override fun onDestroyActionMode(mode: ActionMode) { destroyed++ }
            override fun onGetContentRect(mode: ActionMode, view: View, outRect: Rect) {
                if (!empty) outRect.set(20, 180, 120, 230)
            }
        }
        val original = web.useLibraryMenu
        val toolbar = web.onToolbar
        val exploration = web.context.getSystemService(android.view.accessibility.AccessibilityManager::class.java)
            .isTouchExplorationEnabled
        fun begin() = checkNotNull(web.startActionMode(callback, ActionMode.TYPE_FLOATING))
        try {
            web.onToolbar = { bounds = it }
            web.useLibraryMenu = true
            val first = begin()
            if (!exploration) {
                check(bounds != null && nativeCount == 0)
                first.hide(1000)
                first.invalidateContentRect()
                check(bounds == null) { "Selection toolbar flashed while dragging" }
                first.hide(0)
                check(bounds != null)
                web.systemToolbar()
                first.invalidateContentRect()
            }
            check(bounds == null && nativeCount == 1)
            first.finish()
            check(destroyed == 1)
            val next = begin()
            check((bounds != null) == !exploration)
            next.finish()
            check(bounds == null)
            empty = true
            val before = nativeCount
            begin().finish()
            check(nativeCount == before + 1 && bounds == null)
            empty = false
            web.useLibraryMenu = false
            begin().finish()
            check(nativeCount == before + 2 && bounds == null && destroyed == 4)
        } finally {
            web.finishSelection()
            web.useLibraryMenu = original
            web.onToolbar = toolbar
        }
    }

    private suspend fun readerScript() {
        val activity = startActivitySync(Intent(targetContext, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        val ready = CompletableDeferred<ReaderWeb>()
        val html = buildString {
            append("""<table><tr><td><div class="reader-source-links"><a href="https://example.org/">中文马克思主义文库</a> -&gt;
                <a href="https://example.org/chinese/lenin/index.htm">列宁</a></div>
                <p data-reading-anchor id="book">样本文献</p>
                <div align="right"><table><tr><td data-reading-anchor id="edition">某作者写于1917年<br>原文是俄文</td></tr></table></div>
                <div align="center"><table><tr><td data-reading-anchor id="index"><a href="#one">序</a>
                <a href="#two">Ø 一</a><a href="#long">Ø 二</a></td></tr></table></div>
                <h4>样本副标题</h4>
                <p data-reading-anchor id="date">（1917年8—9月）<br>来源：样本</p>
                <p data-reading-anchor id="chapter">第一版序言</p><div class="reader-source-links">附录</div>
                <p id="one" data-reading-anchor>起始段落末尾</p><p id="two" data-reading-anchor>第二段的开头。正文注号〖1〗。</p>
                <p id="inline" data-reading-anchor>正文中的行间注号①。</p><p>① 单独的行间说明。——编者注</p>
                <p id="line" data-reading-anchor>第一行<br>第二行</p>
                <p id="rare" data-reading-anchor>𠮷甲<span>𠮷乙</span>甲</p>
                <p id="long" data-reading-anchor>""")
            append("这是用于语音续读的连续内容。".repeat(8_000))
            append("</p>")
            for (number in 1..320) append("""<p id="speech$number" data-reading-anchor>可朗读的第 $number 段正文。</p>""")
            append("""<table><tr><td data-reading-anchor id="wrapper">
                <a href="/library">中文马克思主义文库</a> -&gt; <a href="/author">作者</a><hr>
                <p data-reading-anchor id="preface">001）出版说明</p><br><br>
                　　首段含<b>加粗</b>文字。<br><br>　　次段内容。<br><br>
                <p data-reading-anchor id="signature" align="right">编者署名</p><hr>
                <div data-reading-anchor id="nav"><a href="/toc">目录</a> <a href="/next">下一页</a></div>
                </td></tr></table>""")
            append("<h2>注释</h2><p>〖1〗 这是解释正文的第一条原注。</p><p>〖2〗 这条没有引用。</p></td></tr></table>")
        }
        try {
            runOnMainSync {
                val preferences = ReadingSettings(fontSize = 19)
                activity.addContentView(ReaderWeb(activity, "阅读样本", html, { null },
                    readerColors(preferences, dark = true), preferences, 1f,
                    onLink = {}, onPosition = {}, onFootnote = {}, onSelection = { _, _ -> },
                    onReady = { ready.complete(it) }, onRendererGone = {}, onFind = { _, _ -> }),
                    ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
            }
            val view = withTimeout(15_000) { ready.await() }
            var toolbarCheck: Result<Unit>? = null
            runOnMainSync { toolbarCheck = runCatching { selectionToolbars(view) } }
            checkNotNull(toolbarCheck).getOrThrow()
            // Inspect the blocking stylesheet before the first JS typography call.
            check(javascript(view, """
                !document.documentElement.hasAttribute('data-ready') &&
                getComputedStyle(document.documentElement).backgroundColor === 'rgb(29, 26, 24)' &&
                getComputedStyle(document.body).color === 'rgb(233, 224, 216)' &&
                getComputedStyle(document.body).getPropertyValue('--size').trim() === '19px'
            """.trimIndent()) == "true") { "Reader opened with the wrong initial theme or typography" }
            // Both the native typography preview and the offline WebView must resolve the bundled font.
            val face = android.graphics.Typeface.createFromAsset(targetContext.assets, "fonts/LXGWWenKaiLite-Regular.ttf")
            check(Paint().apply { typeface = face }.hasGlyph("文"))
            javascript(view, """
                document.fonts.load('18px WenKai', '文').then(function (faces) {
                    window.wenkaiLoaded = faces.length > 0 && faces[0].status === 'loaded';
                }, function () { window.wenkaiLoaded = false; });
            """.trimIndent())
            withTimeout(15_000) {
                while (javascript(view, "typeof window.wenkaiLoaded === 'boolean'") != "true") delay(100)
            }
            check(javascript(view, "window.wenkaiLoaded") == "true") { "Bundled WenKai font failed to load" }
            val layout = javascript(view, """
                (function () {
                    var trail = document.querySelector('details.reader-trail');
                    if (!trail || trail.open || trail.querySelectorAll('a').length !== 2) return false;
                    var record = document.querySelector('.reader-publication');
                    if (!record || record.open || !record.querySelector('#edition')) return false;
                    if (!window.archiveReader.go({anchor: 'edition', offset: 2}) || !record.open) return false;
                    record.open = false;
                    var index = document.querySelector('details.reader-contents');
                    if (!index) return 'No inline contents';
                    if (index.open || index.querySelectorAll('a').length !== 3 ||
                        index.querySelectorAll('.reader-source-indent').length !== 2 ||
                        !index.querySelector('#index').textContent.includes('Ø 一')) return 'Contents text or links changed';
                    if (!window.archiveReader.go({anchor: 'index', offset: 1}) || !index.open) return 'Did not restore inside contents';
                    index.open = false;
                    trail.querySelector('summary').click();
                    return trail.open && document.querySelectorAll('td > .reader-source-links').length === 1 &&
                        document.querySelector('#book.reader-heading') &&
                        document.querySelector('#date.reader-date[data-author="列宁"] details') &&
                        !!document.querySelector('#chapter.reader-chapter');
                }())
            """)
            check(layout == "true") { "Archive typography check failed: $layout" }
            check(javascript(view, """
                (function () {
                    var reader = window.archiveReader;
                    reader.typography({paged:'yes', ink:'#E9E0D8', paper:'#1D1A18', scheme:'dark'}, false);
                    reader.go({anchor:'speech200'});
                    var rect = document.getElementById('speech200').getClientRects()[0];
                    var visible = scrollX > 0 && rect.left >= 0 && rect.left < document.documentElement.clientWidth;
                    reader.go({anchor:'long', offset:50000});
                    var anchor = reader.position(), page = scrollX;
                    reader.go({anchor:'one'});
                    reader.go(anchor);
                    var restored = page > 0 && scrollX === page && anchor.offset > 0 && anchor.progress > 0;
                    reader.typography({paged:'no'}, true);
                    return visible && restored && scrollX === 0 && scrollY > 0;
                }())
            """.trimIndent()) == "true")
            withTimeout(3_000) {
                while (javascript(view, """
                    ['book', 'one'].every(function (id) {
                        return getComputedStyle(document.getElementById(id)).color === 'rgb(233, 224, 216)';
                    })
                """.trimIndent()) != "true") delay(80)
            }
            // An anchor can resolve even if the compositor failed to draw the text.
            val region = Rect()
            runOnMainSync { check(view.getGlobalVisibleRect(region)) }
            region.inset(region.width() / 4, region.height() / 3)
            for (percent in listOf(15, 50, 80)) {
                val location = JSONObject(javascript(view,
                    "window.archiveReader.seekPercent($percent); window.archiveReader.position()"))
                check(location.getString("anchor") == "long")
                check(kotlin.math.abs(location.getInt("progress") - percent) <= 1)
                delay(400)
                checkContrast(Rect(region), "Long paragraph blank at $percent%", step = 3)
            }
            Log.i("ArchiveDeviceTest", "Long paragraph rendering checked")
            check(javascript(view, """window.archiveReader.go({anchor:"line",quote:"第一行 第二行"})""") == "true")
            check(javascript(view, """
                (function () {
                    var reader = window.archiveReader;
                    var range = document.createRange();
                    range.selectNodeContents(document.querySelector('#rare').lastChild);
                    var selection = window.getSelection();
                    selection.removeAllRanges();
                    selection.addRange(range);
                    var saved = reader.selection();
                    if (!reader.expandSelection('paragraph') || reader.selection().selection !== '𠮷甲𠮷乙甲') return false;
                    range = document.createRange();
                    range.setStart(document.getElementById('two').firstChild, 1);
                    range.setEnd(document.getElementById('two').firstChild, 2);
                    selection.removeAllRanges();
                    selection.addRange(range);
                    if (!reader.expandSelection('sentence') || reader.selection().selection !== '第二段的开头。') return false;
                    if (!reader.selection(true).cursor || !reader.excerptParagraphs(0).rows.length) return false;
                    range.selectNodeContents(document.getElementById('long'));
                    selection.removeAllRanges();
                    selection.addRange(range);
                    var longText = reader.selection();
                    if (!longText.tooLong && longText.selection.length !== selection.toString().trim().length) return false;
                    selection.removeAllRanges();
                    if (saved.offset !== 4 || saved.selection !== '甲') return false;
                    reader.marks([saved, {anchor:'one', offset:4, selection:'末尾\n\n第二段'}]);
                    if (!document.querySelector('#rare span + mark')) return false;
                    return document.querySelector('#one mark').textContent === '末尾' &&
                        document.querySelector('#two mark').textContent === '第二段';
                }())
            """.trimIndent()) == "true")
            check(javascript(view, """
                (function () {
                    function preview(selector) {
                        var link = document.querySelector(selector);
                        return link && window.archiveReader.previewFootnote(Number(link.getAttribute('href').split('/').pop()));
                    }
                    var note = preview('#two a[data-reader-footnote]');
                    var inline = preview('#inline a[data-reader-footnote]');
                    return !!(note && note.text.indexOf('第一条原注') >= 0 && note.text.indexOf('这条没有引用') < 0 &&
                        inline && inline.text.indexOf('行间说明') >= 0 && inline.text.indexOf('第一行') < 0);
                }())
            """.trimIndent()) == "true")
            val speechPaint = javascript(view, """
                (function () {
                    var reader = window.archiveReader;
                    reader.gestures(false, false, false);
                    var chunks = reader.speech({block:0, offset:0}).chunks;
                    function piece(anchor) { return chunks.find(function (c) { return c.anchor === anchor; }); }
                    function marked() {
                        if (window.CSS && CSS.highlights && window.Highlight) {
                            var highlight = CSS.highlights.get('reader-voice');
                            return highlight && Array.from(highlight)[0].toString();
                        }
                        return document.querySelector('.reader-voice-overlay span') && 'overlay';
                    }
                    var line = piece('line'), rare = piece('rare'), second = piece('two');
                    if (line.text !== '第一行 第二行') return 'line break';
                    reader.speaking(line.block, 4, 7);
                    if (!['第二行','overlay'].includes(marked())) return 'line cue';
                    reader.speaking(rare.block, 3, 6);
                    if (!['𠮷乙','overlay'].includes(marked())) return 'supplementary cue';
                    reader.speaking(second.block, 1, 4);
                    if (!['二段的','overlay'].includes(marked())) return 'cross-mark cue';
                    reader.marks([{anchor:'two', offset:0, selection:'第二段'}]);
                    if (!['二段的','overlay'].includes(marked())) return 'redraw';
                    var later = chunks.find(function (c) { return c.anchor === 'long' && c.offset > 30000; });
                    reader.speaking(later.block, later.offset, later.offset + 4);
                    if (scrollY < 500 || !marked()) return 'continuous follow';
                    reader.speaking(null);
                    if (marked() || document.querySelector('#two mark').textContent !== '第二段') return 'clear';
                    reader.typography({paged:'yes'}, false);
                    reader.speaking(later.block, later.offset, later.offset + 4);
                    if (scrollX < 500 || !marked()) return 'column follow';
                    reader.speaking(null);
                    reader.typography({paged:'no'}, false);
                    return true;
                }())
            """.trimIndent())
            check(speechPaint == "true") { "Speech cue check failed: $speechPaint" }
            check(javascript(view, """
                (function () {
                    var cursor = {block:0, offset:0};
                    var last = false, long = 0, mixed = [];
                    for (var i = 0; cursor && i < 30; i++) {
                        var page = window.archiveReader.speech(cursor);
                        if (page.chunks.length > 60) return false;
                        page.chunks.forEach(function (piece) {
                            if (piece.anchor === 'long') long += piece.text.length;
                            if (piece.anchor === 'speech320') last = true;
                            if (['wrapper','preface','signature','nav'].includes(piece.anchor)) mixed.push(piece);
                        });
                        cursor = page.next;
                    }
                    if (mixed.map(function (p) { return p.text; }).join('|') !==
                        '001）出版说明|首段含加粗文字。|次段内容。|编者署名') return false;
                    var reader = window.archiveReader;
                    reader.speaking(mixed[1].block, 2, 6);
                    if (window.CSS && CSS.highlights && window.Highlight) {
                        if (Array.from(CSS.highlights.get('reader-voice'))[0].toString() !== '含加粗文') return false;
                    } else if (!document.querySelector('.reader-voice-overlay span')) return false;
                    reader.speaking(null);
                    return last && long === document.getElementById('long').textContent.length && cursor === null;
                }())
            """.trimIndent()) == "true")
        } finally {
            Log.i("ArchiveDeviceTest", "Closing long paragraph WebView")
            runOnMainSync {
                readerView(activity.window.decorView)?.let { reader ->
                    reader.pauseForExit()
                    (reader.parent as? ViewGroup)?.removeView(reader)
                    reader.close()
                }
                activity.finish()
            }
            waitForIdleSync()
        }
    }

    private suspend fun recreateReader(epub: Boolean) {
        val app = targetContext.applicationContext as LibraryApp
        val dao = app.database.library()
        val extension = if (epub) "epub" else "htm"
        val branch = if (epub) "epub:1:" else ""
        val ref = ArchiveRef("/chinese/fixtures/${UUID.randomUUID()}.$extension", branch + "entry")
        val html = "<h2 id='entry' data-reading-anchor>原始目录入口</h2>" +
            (1..65).joinToString("") { "<p id='p$it' data-reading-anchor>测试阅读进度保留，正文第 $it 段。</p>" }
        val format = if (epub) PageFormat.EPUB else PageFormat.ARTICLE
        val digest = if (epub) digest(ref.path) else app.archive.files.putBody(html)
        val file = app.archive.files.document(format, digest)
        val previousPaging = app.settings.values.first().paged
        val now = System.currentTimeMillis()
        var activity: Activity? = null
        try {
            app.settings.paged(true)
            if (epub) {
                file.parentFile?.mkdirs()
                ZipOutputStream(file.outputStream()).use { zip ->
                    zip.text("META-INF/container.xml", "<container><rootfiles><rootfile full-path='book.opf'/></rootfiles></container>")
                    zip.text("book.opf", """<package><manifest><item id="a" href="a.xhtml" media-type="application/xhtml+xml"/>
                        <item id="b" href="b.xhtml" media-type="application/xhtml+xml"/></manifest>
                        <spine><itemref idref="a"/><itemref idref="b"/></spine></package>""")
                    zip.text("a.xhtml", "<p>第一章的开头。</p>")
                    zip.text("b.xhtml", html)
                }
            }
            dao.putPage(SavedPage(ref.path, "旋转续读样本", format.name, digest, "{}", "", null, null, now, now, file.length()))
            activity = startActivitySync(Intent(Intent.ACTION_SEND).setClass(targetContext, MainActivity::class.java)
                .setType("text/plain").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK).putExtra(Intent.EXTRA_TEXT, ref.original))
            val first = awaitReader(activity)
            checkReaderToolbar()
            withTimeout(5_000) {
                while (javascript(first, "document.documentElement.hasAttribute('data-paged')") != "true") delay(100)
            }
            delay(400)
            val pageCheck = javascript(first, """
                (function () {
                    var r = window.archiveReader;
                    r.go({anchor:'p35'});
                    var target = document.getElementById('p35').getClientRects()[0];
                    var p = r.position();
                    if (scrollX > 0 && target.left >= 0 && target.left < document.documentElement.clientWidth &&
                        p.progress > 0 && p.progress < 100) return true;
                    return [scrollX, target.left, innerWidth, innerHeight, document.documentElement.scrollWidth,
                        document.body.offsetHeight, getComputedStyle(document.body).columnWidth, p.progress];
                }())
            """.trimIndent())
            check(pageCheck == "true") { "Paged layout failed (scroll, target, viewport, document, column, progress) $pageCheck" }
            val area = Rect()
            runOnMainSync { check(first.getGlobalVisibleRect(area)) }
            check(javascript(first, "window.archiveReader.go({})") == "true")
            val y = area.centerY()
            val swipe = "input swipe ${area.right - area.width() / 5} $y ${area.left + area.width() / 5} $y 260"
            ParcelFileDescriptor.AutoCloseInputStream(uiAutomation.executeShellCommand(swipe)).use { it.readBytes() }
            delay(650)
            val distance = javascript(first, "scrollX / document.documentElement.clientWidth")
            check(distance.toDouble() in 0.98..1.02) { "One swipe moved $distance pages" }
            val shortDrag = "input swipe ${area.centerX()} $y ${area.centerX() - area.width() / 15} $y 430"
            ParcelFileDescriptor.AutoCloseInputStream(uiAutomation.executeShellCommand(shortDrag)).use { it.readBytes() }
            delay(650)
            val restored = javascript(first, "scrollX / document.documentElement.clientWidth")
            check(restored.toDouble() in 0.98..1.02) { "Short drag did not return to the original page: $restored" }
            // Paging back should return to the first page of the same document.
            swipe(area.left + area.width() / 5, y, area.right - area.width() / 5, y)
            delay(650)
            check(javascript(first, "scrollX / document.documentElement.clientWidth").toDouble() in 0.0..0.02) {
                "Right swipe left the document or did not turn back a page"
            }
            checkReaderToolbar()
            check(javascript(first, "window.archiveReader.seekPercent(100); window.archiveReader.position().progress") == "100")
            check(javascript(first, "window.archiveReader.seekPercent(0); window.archiveReader.position().progress") == "0")
            app.settings.paged(false)
            withTimeout(5_000) {
                while (javascript(first, "document.documentElement.hasAttribute('data-paged')") != "false") delay(100)
            }
            check(javascript(first, "window.archiveReader.go({anchor:'entry'})") == "true")
            delay(350)
            val bounds = Rect()
            runOnMainSync { check(first.getGlobalVisibleRect(bounds)) }
            fun tapCenter() {
                val command = uiAutomation.executeShellCommand("input tap ${bounds.centerX()} ${bounds.centerY()}")
                ParcelFileDescriptor.AutoCloseInputStream(command).use { it.readBytes() }
            }
            tapCenter()
            withTimeout(5_000) {
                while (accessible(uiAutomation.rootInActiveWindow, "阅读操作") != null) delay(100)
            }
            delay(300)
            tapCenter()
            checkReaderToolbar()
            delay(450)
            check(javascript(first, "window.archiveReader.go({anchor:'p35'})") == "true")
            delay(350)
            suspend fun lineOnScreen(): Double {
                val screen = IntArray(2)
                runOnMainSync { first.getLocationOnScreen(screen) }
                return screen[1] + javascript(first,
                    "document.getElementById('p37').getBoundingClientRect().top * devicePixelRatio").toDouble()
            }
            val originalLine = lineOnScreen()
            tapCenter()
            delay(750)
            check(accessible(uiAutomation.rootInActiveWindow, "阅读操作") == null)
            val hiddenLine = lineOnScreen()
            tapCenter()
            checkReaderToolbar()
            delay(450)
            val restoredLine = lineOnScreen()
            check(kotlin.math.abs(originalLine - hiddenLine) <= 4 && kotlin.math.abs(originalLine - restoredLine) <= 4) {
                "Reading line moved while toggling tools: $originalLine, $hiddenLine, $restoredLine"
            }
            withTimeout(8_000) {
                while (app.library.mostRecent(ref.path)?.anchor != branch + "p35") delay(80)
            }
            check((app.library.mostRecent(ref.path)?.progress ?: 0) in 1..99)
            val monitor = addMonitor(MainActivity::class.java.name, null, false)
            try {
                runOnMainSync { activity?.recreate() }
                val restored = waitForMonitorWithTimeout(monitor, 12_000) ?: error("Activity recreation was not observed")
                activity = restored
                val reader = awaitReader(restored)
                delay(600)
                check(javascript(reader, "window.archiveReader.position().anchor") == "\"p35\"") {
                    "Recreated reader returned to the initial link instead of the latest paragraph"
                }
                app.settings.paged(true)
                withTimeout(5_000) {
                    while (javascript(reader, "document.documentElement.hasAttribute('data-paged')") != "true") delay(100)
                }
                delay(500)
                val before = JSONObject(javascript(reader, "window.archiveReader.position()"))
                check(before.getInt("progress") in 1..99)
                // The bottom navigation returns during the exit animation and changes the column height.
                ParcelFileDescriptor.AutoCloseInputStream(uiAutomation.executeShellCommand("input keyevent 4")).use { it.readBytes() }
                withTimeout(5_000) {
                    var attached = true
                    while (attached) {
                        delay(100)
                        runOnMainSync { attached = reader.isAttachedToWindow }
                    }
                }
                val saved = checkNotNull(app.library.mostRecent(ref.path))
                check(saved.anchor == branch + before.getString("anchor") && saved.offset == before.getInt("offset") &&
                    saved.progress == before.getInt("progress")) { "Leaving the reader changed the saved page" }
            } finally {
                removeMonitor(monitor)
            }
        } finally {
            runOnMainSync { activity?.finish() }
            waitForIdleSync()
            app.settings.paged(previousPaging)
            dao.removePage(ref.path, digest)
            app.library.removePosition(ref.path)
            file.delete()
        }
    }

    // The accessibility node can remain clickable even when WebView paints over the icon.
    private suspend fun checkReaderToolbar() {
        val bounds = awaitControl("阅读操作")
        delay(500)
        checkContrast(bounds, "Reader menu button is blank after opening the document")
    }

    private fun checkContrast(bounds: Rect, failure: String, step: Int = 1) {
        val snapshot = requireNotNull(uiAutomation.takeScreenshot())
        val screen = if (snapshot.config == Bitmap.Config.HARDWARE) {
            snapshot.copy(Bitmap.Config.ARGB_8888, false).also { snapshot.recycle() }
        } else snapshot
        try {
            check(bounds.intersect(0, 0, screen.width, screen.height))
            var darkest = 255
            var lightest = 0
            for (y in bounds.top until bounds.bottom step step) {
                for (x in bounds.left until bounds.right step step) {
                    val level = Color.green(screen.getPixel(x, y))
                    darkest = minOf(darkest, level)
                    lightest = maxOf(lightest, level)
                }
            }
            check(lightest - darkest > 60) { failure }
        } finally {
            screen.recycle()
        }
    }

    private suspend fun javascript(view: ReaderWeb, code: String): String {
        val read = CompletableDeferred<String>()
        runOnMainSync { view.evaluateJavascript(code) { read.complete(it.orEmpty()) } }
        return withTimeout(10_000) { read.await() }
    }

    private suspend fun awaitReader(activity: Activity): ReaderWeb = withTimeout(15_000) {
        var reader: ReaderWeb? = null
        while (true) {
            runOnMainSync { reader = readerView(activity.window.decorView) }
            val shown = reader
            if (shown != null && javascript(shown, "typeof window.archiveReader === 'object'") == "true") return@withTimeout shown
            delay(80)
        }
        error("Reader unavailable")
    }

    private fun readerView(root: View): ReaderWeb? {
        if (root is ReaderWeb) return root
        if (root is ViewGroup) {
            for (index in 0 until root.childCount) readerView(root.getChildAt(index))?.let { return it }
        }
        return null
    }

    private suspend fun isolatedPdf() {
        val file = File.createTempFile("regression-", ".pdf", targetContext.cacheDir)
        val book = IsolatedPdfBook(targetContext)
        try {
            writePdf(file)
            book.open(file)
            check(book.count == 2)
            for (page in 0..1) {
                val bitmap = book.render(page)
                try {
                    check(bitmap.width > 0 && bitmap.height > bitmap.width)
                } finally {
                    bitmap.recycle()
                }
            }
        } finally {
            book.close()
            file.delete()
        }
    }

    private fun writePdf(file: File) {
        val pdf = PdfDocument()
        try {
            val first = pdf.startPage(PdfDocument.PageInfo.Builder(400, 760, 1).create())
            first.canvas.drawText("Text page", 20f, 35f, Paint().apply { textSize = 18f })
            pdf.finishPage(first)
            val second = pdf.startPage(PdfDocument.PageInfo.Builder(400, 1400, 2).create())
            val pixels = Bitmap.createBitmap(160, 240, Bitmap.Config.ARGB_8888)
            try {
                pixels.eraseColor(Color.DKGRAY)
                second.canvas.drawBitmap(pixels, 10f, 10f, null)
                pdf.finishPage(second)
                file.outputStream().use(pdf::writeTo)
            } finally {
                pixels.recycle()
            }
        } finally {
            pdf.close()
        }
    }

    private suspend fun pdfReading(enhanced: Boolean) {
        val app = targetContext.applicationContext as LibraryApp
        val originalSettings = app.settings.current().pdf
        val dao = app.database.library()
        val path = "/chinese/fixtures/${UUID.randomUUID()}.pdf"
        val checksum = digest(path)
        val file = app.archive.files.attachment(checksum, PageFormat.PDF)
        var activity: Activity? = null
        val now = System.currentTimeMillis()
        try {
            file.parentFile?.mkdirs()
            writePdf(file)
            dao.putPage(SavedPage(path, "PDF device fixture", PageFormat.PDF.name, checksum, "{}",
                "", null, null, now, now, file.length()))
            val open = Intent(Intent.ACTION_SEND).setClass(targetContext, MainActivity::class.java)
                .setType("text/plain").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                .putExtra(Intent.EXTRA_TEXT, ArchiveRef(path).original)
            activity = startActivitySync(open)
            withTimeout(25_000) {
                while (app.library.mostRecent(path)?.progress != 50) delay(100)
            }
            if (enhanced) {
                // A reopened sheet may still report its previous screen coordinates.
                // Use the active window's click actions rather than tapping stale bounds.
                suspend fun pressOption(label: String) {
                    settledResult(label)
                    if (android.os.Build.VERSION.SDK_INT >= 34) uiAutomation.clearCache()
                    // The text can be a child of the selectable tab or button.
                    val node = requireNotNull(accessible(uiAutomation.rootInActiveWindow, label, text = true))
                    val target = generateSequence(node) { it.parent }.first { it.isClickable }
                    check(target.performAction(AccessibilityNodeInfo.ACTION_CLICK)) { "Cannot activate $label" }
                    waitForIdleSync()
                }
                tap(awaitControl("阅读设置"))
                awaitControl("PDF 阅读设置", text = true)
                val alternate = if (originalSettings.mode == PdfReadingMode.PAGED) "纵向连续滚动" else "横向滑动翻页"
                pressOption(alternate)
                sendKeyDownUpSync(android.view.KeyEvent.KEYCODE_BACK)
                awaitControl("阅读设置")
                waitForIdleSync()
                check(app.settings.current().pdf == originalSettings) { "Back applied pending PDF options" }
                // Reopen and apply explicitly before testing horizontal navigation.
                tap(awaitControl("阅读设置"))
                awaitControl("PDF 阅读设置", text = true)
                pressOption("横向滑动翻页")
                pressOption("应用")
                withTimeout(5_000) { app.settings.values.first { it.pdf.mode == PdfReadingMode.PAGED } }
                awaitControl("阅读设置")
                waitForIdleSync()
                if (android.os.Build.VERSION.SDK_INT >= 34) uiAutomation.clearCache()
                tap(awaitControl("下一页"))
            } else {
                val first = awaitPage(1)
                val y = first.centerY()
                swipe(first.left + first.width() * 4 / 5, y, first.left + first.width() / 5, y)
                val second = awaitPage(2)
                val x = second.centerX()
                swipe(x, second.top + second.height() * 4 / 5, x, second.top + second.height() / 5)
            }
            withTimeout(10_000) {
                while (true) {
                    val saved = app.library.mostRecent(path)
                    if (saved?.anchor == "pdf:1" && saved.progress == 100 && (enhanced || saved.offset > 0)) break
                    delay(100)
                }
            }
            val bookmark = requireNotNull(accessible(uiAutomation.rootInActiveWindow, "添加 PDF 书签"))
            check(bookmark.performAction(AccessibilityNodeInfo.ACTION_CLICK))
            withTimeout(6_000) {
                while (dao.bookmarks(path).first().none { it.anchor == "pdf:1" }) delay(100)
            }
            tap(awaitControl("PDF 操作"))
            tap(awaitControl("框选本页制作书摘", text = true))
            awaitControl("摘录第 2 页", text = true)
            val page = awaitControl("拖动框选 PDF 内容")
            swipe(page.left + page.width() / 5, page.top + page.height() / 5,
                page.right - page.width() / 5, page.centerY())
            tap(awaitControl("制作书摘", text = true))
            awaitControl("书摘预览，第 1 张，PDF device fixture")
            sendKeyDownUpSync(android.view.KeyEvent.KEYCODE_BACK)
            awaitControl("PDF 操作")
            check(app.library.mostRecent(path)?.anchor == "pdf:1")
        } finally {
            runOnMainSync { activity?.finish() }
            waitForIdleSync()
            if (enhanced) app.settings.pdf(originalSettings)
            app.library.removePosition(path)
            dao.bookmarks(path).first().forEach { dao.removeBookmark(it.id) }
            dao.removePage(path, checksum)
            file.delete()
        }
    }

    private fun awaitPage(number: Int): Rect = awaitControl("第 $number 页")

    private fun awaitControl(label: String, text: Boolean = false): Rect {
        val deadline = SystemClock.uptimeMillis() + 15_000
        while (SystemClock.uptimeMillis() < deadline) {
            val root = uiAutomation.rootInActiveWindow
            if (root?.packageName == targetContext.packageName) {
                accessible(root, label, text)?.let { return Rect().also(it::getBoundsInScreen) }
            }
            SystemClock.sleep(150)
        }
        val root = uiAutomation.rootInActiveWindow
        val sort = root?.findAccessibilityNodeInfosByText("排序")?.map { it.contentDescription }
        error("Control did not become visible: $label" + if (label.startsWith("排序")) " (sort actions: $sort)" else "")
    }

    private fun accessible(node: AccessibilityNodeInfo?, label: String, text: Boolean = false): AccessibilityNodeInfo? {
        if (node == null) return null
        val matches = if (text) node.text?.lines()?.any { it.trim() == label } == true
            else node.contentDescription?.toString() == label
        if (matches && node.isVisibleToUser) {
            return node
        }
        for (i in 0 until node.childCount) {
            val child = node.getChild(i) ?: continue
            accessible(child, label, text)?.let { return it }
        }
        return null
    }

    private fun swipe(x1: Int, y1: Int, x2: Int, y2: Int, duration: Int = 350) {
        val command = uiAutomation.executeShellCommand("input swipe $x1 $y1 $x2 $y2 $duration")
        ParcelFileDescriptor.AutoCloseInputStream(command).use { it.readBytes() }
    }

    private fun SQLiteDatabase.execute(queries: JSONArray) {
        for (i in 0 until queries.length()) execSQL(queries.getString(i))
    }

    private fun ZipOutputStream.text(name: String, contents: String) {
        putNextEntry(ZipEntry(name))
        write(contents.toByteArray(Charsets.UTF_8))
        closeEntry()
    }

    private companion object {
        const val SamplePath = "/chinese/fixtures/sample.htm"
    }
}
