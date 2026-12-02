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
import android.view.accessibility.AccessibilityNodeInfo
import androidx.room.Room
import androidx.webkit.WebViewCompat
import app.marxistlibrary.reader.DownloadItem
import app.marxistlibrary.reader.DownloadTask
import app.marxistlibrary.reader.LibraryApp
import app.marxistlibrary.reader.LibraryDatabase
import app.marxistlibrary.reader.MainActivity
import app.marxistlibrary.reader.Paragraph
import app.marxistlibrary.reader.SavedPage
import app.marxistlibrary.reader.catalog.PageFormat
import app.marxistlibrary.reader.reader.EpubBook
import app.marxistlibrary.reader.reader.IsolatedPdfBook
import app.marxistlibrary.reader.search.ChineseText
import app.marxistlibrary.reader.sources.ArchiveRef
import app.marxistlibrary.reader.sources.digest
import kotlinx.coroutines.runBlocking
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
            "Room 1 to 3" to { migrate(1) },
            "Room 2 to 3" to { migrate(2) },
            "Shared download search index" to { sharedDownload() },
            "EPUB search and chapter anchor" to ::epubSearch,
            "Isolated PDF text and image pages" to ::isolatedPdf
        )
        val webView = WebViewCompat.getCurrentWebViewPackage(targetContext)?.versionName
            ?.substringBefore('.')?.toIntOrNull()
        if (webView != null && webView < 145) cases += "Old WebView PDF fallback and gestures" to ::oldWebViewPdf
        val report = mutableListOf<String>()
        var passed = 0
        for ((name, verify) in cases) {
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
                    arrayOf(SamplePath, SamplePath, "著".repeat(520)))
                old.execSQL("INSERT INTO mirrors VALUES ('sample', '样本镜像', 'https://example.org/')")
                old.version = version
            }
            val database = Room.databaseBuilder(targetContext, LibraryDatabase::class.java, name).build()
            try {
                val dao = database.library()
                check(dao.allFavorites().single().author.length == 500)
                check(dao.allFavorites().single().path == SamplePath)
                check(!dao.customMirrors().single().allowLocalNetwork)
            } finally {
                database.close()
            }
        } finally {
            targetContext.deleteDatabase(name)
        }
    }

    private fun sharedDownload() {
        val database = Room.inMemoryDatabaseBuilder(targetContext, LibraryDatabase::class.java).build()
        try {
            val dao = database.library()
            val digest = "a".repeat(64)
            val original = dao.createTask(DownloadTask(key = "original", root = SamplePath, title = "单篇", updatedAt = 1)).toInt()
            val batch = dao.createTask(DownloadTask(key = "batch", root = "/chinese/", title = "批量", updatedAt = 1)).toInt()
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
            dao.removeDownload(batch)
            check(dao.findParagraphs("\"示例\"", "示例").size == 1)
            dao.removeDownload(original)
            check(dao.findParagraphs("\"示例\"", "示例").isEmpty())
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

    private suspend fun oldWebViewPdf() {
        val app = targetContext.applicationContext as LibraryApp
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
            val first = awaitPage(1)
            val y = first.centerY()
            swipe(first.left + first.width() * 4 / 5, y, first.left + first.width() / 5, y)
            val second = awaitPage(2)
            val x = second.centerX()
            swipe(x, second.top + second.height() * 4 / 5, x, second.top + second.height() / 5)
            val deadline = SystemClock.uptimeMillis() + 5_000
            while (SystemClock.uptimeMillis() < deadline &&
                (app.library.mostRecent(path)?.offset ?: 0) == 0) SystemClock.sleep(100)
            val saved = app.library.mostRecent(path)
            check(saved?.anchor == "pdf:1" && saved.offset > 0) { "Page two and its scroll must be persisted" }
        } finally {
            runOnMainSync { activity?.finish() }
            waitForIdleSync()
            app.library.removePosition(path)
            dao.removePage(path, checksum)
            file.delete()
        }
    }

    private fun awaitPage(number: Int): Rect {
        val deadline = SystemClock.uptimeMillis() + 15_000
        while (SystemClock.uptimeMillis() < deadline) {
            val root = uiAutomation.rootInActiveWindow
            if (root?.packageName == targetContext.packageName) {
                pageBounds(root, "第 $number 页")?.let { return it }
            }
            SystemClock.sleep(150)
        }
        error("PDF page $number did not become visible")
    }

    private fun pageBounds(node: AccessibilityNodeInfo, label: String): Rect? {
        if (node.contentDescription?.toString() == label && node.isVisibleToUser) {
            return Rect().also(node::getBoundsInScreen)
        }
        for (i in 0 until node.childCount) {
            val child = node.getChild(i) ?: continue
            pageBounds(child, label)?.let { return it }
        }
        return null
    }

    private fun swipe(x1: Int, y1: Int, x2: Int, y2: Int) {
        val command = uiAutomation.executeShellCommand("input swipe $x1 $y1 $x2 $y2 350")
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
