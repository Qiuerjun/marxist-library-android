package app.marxistlibrary.reader

import app.marxistlibrary.reader.ui.browseEntries
import app.marxistlibrary.reader.ui.resumeInfo
import app.marxistlibrary.reader.ui.shelfProgress
import org.junit.Assert.assertEquals
import org.junit.Test

class ResumeInfoTest {
    private val book = CatalogEntry("book", "book", "", "国家与革命", "列宁", "推荐")
    private val chapter = CatalogEntry("chapter", "chapter", "", "第一版序言", "列宁", "作品")
    private val position = ReadingPosition("chapter", "chapter", chapter.title, "", "p3", "国家问题", 0, 1)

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
    fun directChapterLinkShowsTheBookWithoutChangingItsResumeTarget() {
        val info = resumeInfo(position, chapter, book)
        assertEquals(book.title, info.title)
        assertEquals("列宁 · 第一版序言", info.detail)
        assertEquals(book.path, info.coverPath)
        assertEquals("chapter", DocumentRoute.from(position).path)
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
        assertEquals("列宁 · 国家问题", info.detail)
        assertEquals(position.path, info.coverPath)
    }
}
