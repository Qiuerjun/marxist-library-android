package app.marxistlibrary.reader

import app.marxistlibrary.reader.catalog.Chapter
import app.marxistlibrary.reader.download.TransferJobs
import app.marxistlibrary.reader.sources.ArchiveRef
import app.marxistlibrary.reader.ui.offlineRoute
import app.marxistlibrary.reader.ui.selectedChapters
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Test

class TransferJobsTest {
    @Test
    fun refreshedChapterSelectionNeverFallsBackToTheWholeBook() {
        val old = Chapter(ArchiveRef("/chinese/book.htm", "old"), "旧章节")
        val current = Chapter(ArchiveRef("/chinese/book.htm", "current"), "新章节")
        assertNull(selectedChapters(listOf(current), setOf(old.ref.key)))
        assertEquals(listOf(current), selectedChapters(listOf(current), setOf(old.ref.key, current.ref.key)))
    }

    @Test
    fun offlineReadingUsesTheSavedDirectoryOrFirstSavedChapterOfThisTask() {
        val task = DownloadTask(id = 5, key = "book", root = "/chinese/book/", title = "文集", updatedAt = 1)
        val chapter = DownloadItem(5, "/chinese/book/01.htm", "第一章", digest = "a".repeat(64))
        val root = DownloadItem(5, task.root, "目录", digest = "b".repeat(64))
        val pending = listOf(root.copy(digest = ""), root.copy(taskId = 6))
        assertNull(task.offlineRoute(pending))
        assertEquals(DocumentRoute(chapter.path, edition = task.root, title = chapter.title),
            task.offlineRoute(pending + chapter))
        assertEquals(DocumentRoute(task.root, title = task.title), task.offlineRoute(listOf(chapter, root)))
    }

    @Test
    fun anUnexpectedFailureIsReportedBeforeFinishingTheAndroidJob() = runBlocking {
        val jobs = TransferJobs(this)
        val failure = IllegalStateException("The retry could not be scheduled")
        val reported = mutableListOf<Exception>()
        val done = CompletableDeferred<Unit>()
        var finishes = 0
        jobs.start(7, failed = { reported += it }, finished = {
            finishes++
            done.complete(Unit)
        }) {
            throw failure
        }

        done.await()
        assertSame(failure, reported.single())
        assertEquals(1, finishes)
    }

    @Test
    fun aStoppedJobCannotFinishItsReplacementWithTheSameId() = runBlocking {
        val jobs = TransferJobs(this)
        val started = CompletableDeferred<Unit>()
        val cancelled = CompletableDeferred<Unit>()
        val replacementFinished = CompletableDeferred<Unit>()
        val failures = mutableListOf<Exception>()
        var oldFinishes = 0
        jobs.start(7, failed = { failures += it }, finished = { oldFinishes++ }) {
            started.complete(Unit)
            try {
                awaitCancellation()
            } finally {
                cancelled.complete(Unit)
            }
        }

        started.await()
        jobs.stop(7)
        jobs.start(7, failed = { failures += it }, finished = { replacementFinished.complete(Unit) }) { yield() }
        cancelled.await()
        replacementFinished.await()
        assertEquals(0, oldFinishes)
        assertEquals(emptyList<Exception>(), failures)
    }
}
