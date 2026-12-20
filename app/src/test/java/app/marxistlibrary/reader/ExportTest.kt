package app.marxistlibrary.reader

import app.marxistlibrary.reader.export.*
import app.marxistlibrary.reader.ui.checkDue
import app.marxistlibrary.reader.settings.ReadingSettings
import org.junit.Assert.*
import org.junit.Test
import java.io.File
import java.util.zip.ZipFile
import javax.xml.parsers.DocumentBuilderFactory

class ExportTest {
    private val book = BookInfo("国家与革命", "列宁", partial = true)
    private val options = ExportOptions()
    private val part = Part("出版说明", "https://www.marxists.org/chinese/test.htm",
        listOf(Block("标题 < & >", 1), Block("正文一"), Block("正文二"), Block("注释［1］")))

    @Test fun optionalUpdateIsOffAndThrottledWithClockRecovery() {
        assertFalse(ReadingSettings().checkApp)
        assertTrue(checkDue(0, 500))
        assertFalse(checkDue(10, 86_400_009))
        assertTrue(checkDue(10, 86_400_010))
        assertTrue(checkDue(600, 500))
    }

    @Test fun privateNotesAndManualTitleAreNeverRemembered() {
        val defaults = options.copy(notes = true, title = "私人标题", titleRule = "{书名}", pattern = "{作者} - {标题}").defaults()
        assertFalse(defaults.notes)
        assertEquals("", defaults.title)
        assertEquals("国家与革命", book.title(defaults))
    }

    @Test fun selectableAndManualNamesStayIndependent() {
        assertEquals("列宁 - 国家与革命（节选）.docx", book.filename(options, "docx"))
        val preset = options.copy(titleRule = "《{书名}》", pattern = "{作者} - {标题}")
        assertEquals("列宁 - 《国家与革命》.pdf", book.filename(preset, "pdf"))
        assertEquals("列宁《国家与革命》.pdf", book.filename(options.copy(titleRule = "{作者}《{书名}》"), "pdf"))
        val manual = preset.copy(title = "自选读本", pattern = "课堂资料.docx")
        assertEquals("自选读本", book.title(manual))
        assertEquals("课堂资料.pdf", book.filename(manual, "pdf"))
        assertEquals("001 绪论.md", book.filename(manual, "md", "绪论", 1))
        assertEquals("国家与革命.txt", book.copy(author = "", partial = false).filename(options, "txt"))
    }

    @Test fun filenamesCannotEscapeZipOrCollideOnWindows() {
        assertEquals("_CON", safeStem("CON"))
        assertFalse(safeStem("../../a:b").contains('/'))
        val names = EntryNames()
        assertEquals("第一卷/A.pdf", names.claim("第一卷/A.pdf"))
        assertEquals("第一卷/a (2).pdf", names.claim("第一卷/a.pdf"))
        assertEquals("第一卷/A (3).pdf", names.claim("第一卷/A.pdf"))
        assertTrue(safeStem("中".repeat(100)).toByteArray().size < 240)
    }

    @Test fun publicationNoteKeepsLooseTableTextAndFootnotesInOrder() {
        val html = """<table><tr><td><h1>001）出版说明</h1>第一段<b>粗体</b><br>第二段<br>
            <p>第三段<sup>［1］</sup></p>编者</td></tr></table><a href="next">下一页</a><p>［1］原注</p>"""
        assertEquals(listOf("001）出版说明", "第一段粗体", "第二段", "第三段［1］", "编者", "［1］原注"),
            extractBlocks(html).map { it.text })
    }

    @Test fun stripNormalizedArchiveTrailButKeepAppendicesAndAnchoredContent() {
        val trail = """<p class="reader-source-links"><a href="/">中文马克思主义文库</a> -&gt;
            <a href="a">列宁</a> -&gt; <a href="b">国家与革命</a></p>"""
        val appendix = """<p class="reader-source-links"><a href="notes">附录</a></p>"""
        assertEquals(listOf("正文", "附录"), extractBlocks("$trail<hr><p>正文</p>$appendix").map { it.text })
        assertTrue(extractBlocks(trail.replace("href=\"a\"", "id=\"source\" href=\"a\"")).first().text.contains("列宁"))
    }

    @Test fun onlyRemoveConfirmedNavigationBeforeRule() {
        val home = """<a href="/">中文马克思主义文库</a>"""
        val trail = """$home -&gt; <a href="a">马克思</a>　相关链接：<a href="b">恩格斯</a>"""
        assertEquals("正文", extractBlocks("$trail<hr><p>正文</p>").single().text)
        assertEquals("真实前言", extractBlocks("$home 真实前言<hr>正文").first().text)
        val cell = """<table><tr><td data-reading-anchor>$home -&gt; <a href="a">列宁</a> -&gt;
            <a href="b">国家与革命</a><hr><p>国家与革命</p>序言<b>正文</b></td></tr></table>"""
        assertEquals(listOf("国家与革命", "序言正文"), extractBlocks(cell).map { it.text })
        assertTrue(extractBlocks(cell.replace("<hr>", "真实前言<hr>")).any { "真实前言" in it.text })
    }

    @Test fun outputPackagesAreReadableXmlAndIncludeOnlyChosenCitations() {
        for (format in listOf(Format.WORD, Format.EPUB, Format.MARKDOWN, Format.TEXT)) {
            val file = File.createTempFile("export", "." + format.ext)
            try {
                for (citation in Citation.entries) {
                    val doc = ExportBook("《A & B》", "作者", listOf(part, part.copy(title = "第二章")),
                        options.copy(citation = citation, format = format))
                    writeDocument(doc, file)
                    val text = if (format == Format.WORD || format == Format.EPUB) ZipFile(file).use { zip ->
                        if (format == Format.EPUB) {
                            val mime = zip.entries().nextElement()
                            assertEquals("mimetype", mime.name)
                            assertEquals(0, mime.method)
                        } else assertNotNull(zip.getEntry("word/styles.xml"))
                        val parser = DocumentBuilderFactory.newInstance().apply { isNamespaceAware = true }.newDocumentBuilder()
                        zip.entries().asSequence().filter { it.name != "mimetype" }.joinToString {
                            zip.getInputStream(it).use { input -> parser.parse(input).documentElement.textContent }
                        }
                    } else file.readText()
                    assertTrue(text.indexOf("正文一") in 0 until text.indexOf("正文二"))
                    assertEquals(when (citation) { Citation.NONE -> 0; Citation.END -> 1; Citation.CHAPTER -> 2 },
                        text.split(part.source).size - 1)
                }
            } finally {
                file.delete()
            }
        }
    }
}
