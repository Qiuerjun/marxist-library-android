package app.marxistlibrary.reader

import app.marxistlibrary.reader.ui.browseEntries
import app.marxistlibrary.reader.ui.resumeInfo
import app.marxistlibrary.reader.ui.readerRoute
import app.marxistlibrary.reader.ui.linkedChapter
import app.marxistlibrary.reader.catalog.chapterAt
import app.marxistlibrary.reader.catalog.containingVolume
import app.marxistlibrary.reader.ui.shelfRoute
import app.marxistlibrary.reader.catalog.Chapter
import app.marxistlibrary.reader.catalog.OpenPage
import app.marxistlibrary.reader.catalog.PageDetails
import app.marxistlibrary.reader.catalog.PageFormat
import app.marxistlibrary.reader.sources.ArchiveRef
import app.marxistlibrary.reader.ui.shelfProgress
import app.marxistlibrary.reader.ui.searchExcerpt
import androidx.compose.ui.unit.dp
import app.marxistlibrary.reader.ui.verticalCover
import org.junit.Assert.assertEquals
import org.junit.Test

class ResumeInfoTest {
    @Test
    fun excerptKeepsMatchingTextAndSupplementaryCharactersIntact() {
        assertEquals("…𠮷一二三四五文库", searchExcerpt("甲".repeat(160) + "𠮷一二三四五文库", "文库"))
        assertEquals("甲".repeat(149), searchExcerpt("甲".repeat(149) + "𠮷", "其他"))
        assertEquals("经典文献", searchExcerpt("经典文献", "文獻"))
    }

    @Test
    fun onlyShortChineseTitlesUseVerticalLettering() {
        fun cover(text: String) = verticalCover(text, "", 94.dp)?.title
        assertEquals("国\n家\n与\n革\n命", cover(" 国家与革命 "))
        assertEquals(null, cover("罗莎·卢森堡"))
        assertEquals(null, cover("共产党宣言（1872）"))
        assertEquals(null, cover("马克思恩格斯选集第一卷"))
        assertEquals(null, cover("𠮷文"))
    }

    @Test
    fun sharedCoverKeepsSignatureAndColumnPositionsAtEveryDestination() {
        for (width in listOf(94, 60, 100, 66, 86)) {
            val signed = requireNotNull(verticalCover("哥达纲领批判", "马克思", width.dp))
            assertEquals("哥\n达\n纲\n领\n批\n判", signed.title)
            assertEquals("马\n克\n思", signed.author)
            assertEquals(.26f, signed.titleInset.value / width, .001f)
            val unsigned = requireNotNull(verticalCover("哥达纲领批判", "", width.dp))
            assertEquals(null, unsigned.author)
            assertEquals(.04f, unsigned.titleInset.value / width, .001f)
        }
    }

    private val book = CatalogEntry("book", "book", "", "国家与革命", "列宁", "推荐")
    private val chapter = CatalogEntry("chapter", "chapter", "", "第一版序言", "列宁", "作品")
    private val position = ReadingPosition("chapter", "chapter", chapter.title, "", "p3", "国家问题", 0, 1)

    @Test
    fun chapterLinkKeepsParagraphAndRejectsReferencesOutsideTheBook() {
        val first = Chapter(ArchiveRef("chapter"), "序言")
        val second = Chapter(ArchiveRef("next"), "第一章")
        val contents = listOf(first, second)
        val deep = ArchiveRef("next", "p35")
        assertEquals(Chapter(deep, second.title), contents.linkedChapter("chapter", deep))
        assertEquals(second, contents.linkedChapter("chapter", second.ref))
        assertEquals(null, contents.linkedChapter("unrelated", deep))
        assertEquals(null, contents.linkedChapter("chapter", ArchiveRef("other")))
        assertEquals(null, contents.linkedChapter("chapter", ArchiveRef("chapter", "note")))
    }

    @Test
    fun paragraphUsesNearestSectionStartEvenAfterScrollingPastOriginalSection() {
        val first = Chapter(ArchiveRef("chapter"), "开篇")
        val second = Chapter(ArchiveRef("chapter", "section"), "第二节")
        val contents = listOf(second, first)
        val body = """<p id="p1">开头</p><a name="section"></a><p id="p3">正文</p>"""
        assertEquals(second, contents.chapterAt(position.copy(title = first.title)) { body })
        assertEquals(first, contents.chapterAt(position.copy(anchor = "p1")) { body })
        assertEquals(second, contents.chapterAt(position.copy(anchor = "section")) { error("exact match") })
        assertEquals(first, listOf(first).chapterAt(position) { error("single page") })
        assertEquals(null, contents.chapterAt(position) { null })
        assertEquals(second, contents.chapterAt(position.copy(title = second.title)) { null })
    }

    @Test
    fun nestedPositionMarksOnlyAnUnambiguousVolumeAndStopsAtCycles() {
        val volume = Chapter(ArchiveRef("vol2"), "第二卷")
        val contents = listOf(Chapter(ArchiveRef("vol1"), "第一卷"), volume)
        val links = listOf(DirectoryLink("chapter", "part", ""), DirectoryLink("part", "vol2", ""),
            DirectoryLink("part", "chapter", ""))
        assertEquals(volume, contents.containingVolume("chapter") { path -> links.filter { it.path == path } })
        assertEquals(null, contents.containingVolume("chapter") { path ->
            (links + DirectoryLink("part", "vol1", "")).filter { it.path == path }
        })
        assertEquals(null, contents.containingVolume("missing") { listOf(DirectoryLink(it, it, "")) })
    }

    @Test
    fun completedChapterDoesNotClaimTheEntireBookWasRead() {
        val end = position.copy(progress = 100)
        assertEquals(null, shelfProgress(position, false))
        assertEquals("本章已读完", shelfProgress(end, true))
        assertEquals("本章已读完", shelfProgress(end.copy(anchor = "epub:1:p3"), false))
        assertEquals("全书已读完", shelfProgress(end.copy(anchor = "pdf:14"), false))
        assertEquals("本篇 35%", shelfProgress(position.copy(progress = 35), false))
    }

    @Test
    fun openingTitleWithNoteDoesNotRepeatInResumeExcerpt() {
        val start = position.copy(quote = "第一版序言[13]")
        assertEquals("列宁", resumeInfo(start, chapter, null).detail)
        assertEquals("国家问题[13]", resumeInfo(start.copy(quote = "国家问题[13]"), chapter, null).context)
    }

    @Test
    fun directChapterLinkShowsTheBookWithoutChangingItsResumeTarget() {
        val info = resumeInfo(position, chapter, book)
        assertEquals(book.title, info.title)
        assertEquals("列宁\n第一版序言", info.detail)
        assertEquals(book.path, info.coverPath)
        assertEquals("chapter", DocumentRoute.from(position).path)
        val directory = position.shelfRoute(book.path, info)
        assertEquals(book.path, directory.path)
        assertEquals(book.path, directory.edition)
        assertEquals(position.edition, directory.resumeEdition)
        assertEquals("", directory.anchor)
    }

    @Test
    fun shelfSeparatesTheBookFromItsExactReadingPosition() {
        val saved = position.copy(edition = book.path, offset = 9, digest = "version")
        val info = resumeInfo(saved, chapter, book)
        assertEquals(DocumentRoute(book.path, title = book.title), saved.shelfRoute(book.path, info))
        val page = OpenPage(ArchiveRef(book.path), book.title, PageFormat.DIRECTORY,
            PageDetails(chapters = listOf(Chapter(ArchiveRef(chapter.path), chapter.title))))
        assertEquals(DocumentRoute.from(saved).copy(parent = book.path), saved.readerRoute(page, emptyList()))
        assertEquals("", saved.copy(path = "nested").readerRoute(page, emptyList()).parent)
        val samePage = saved.copy(path = book.path)
        assertEquals(DocumentRoute.from(samePage).copy(textOnly = true), samePage.readerRoute(page, emptyList()))
    }

    @Test
    fun attachmentsAndMissingDirectoriesResumeDirectly() {
        val info = resumeInfo(position, chapter, book)
        assertEquals(DocumentRoute.from(position), position.shelfRoute(null, info))
        for (file in listOf(position.copy(anchor = "epub:2:p1"), position.copy(anchor = "pdf:7"),
                position.copy(path = "sample.pdf"), position.copy(path = "sample.epub"))) {
            assertEquals(DocumentRoute.from(file), file.shelfRoute(book.path, info))
        }
    }

    @Test
    fun footerLinkIsNotShownAsTheNameOfTheBook() {
        val direct = position.copy(title = "001 出版说明", edition = book.path, quote = "中文马克思主义文库 -> 刘少奇")
        for (label in listOf("目录", "返回目录", "下一页")) {
            val info = resumeInfo(direct, null, book.copy(title = label))
            assertEquals(direct.title, info.title)
            assertEquals("", info.context)
            assertEquals(direct.path, info.coverPath)
            assertEquals(false, info.chapter)
        }
    }

    @Test
    fun syncedSiteInformationStaysOutOfAuthorCards() {
        val first = book.copy(title = "列宁", category = "作者", rank = 1)
        val second = chapter.copy(title = "罗莎·卢森堡", category = "作者", rank = 2)
        val info = first.copy(title = "文库志愿者须知", path = "help")
        val entries = listOf(info, second, first)
        val authors = listOf(first, second)
        assertEquals(authors, browseEntries(entries, "作者", authors))
        assertEquals(listOf(info), browseEntries(entries, "专题", authors))
    }

    @Test
    fun authorDirectoryIsNotTreatedAsBook() {
        val info = resumeInfo(position, chapter, book.copy(title = "列宁", category = "作者"))
        assertEquals(chapter.title, info.title)
        assertEquals("列宁\n国家问题", info.detail)
        assertEquals(position.path, info.coverPath)
    }
}
