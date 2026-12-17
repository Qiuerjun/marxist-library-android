package app.marxistlibrary.reader

import app.marxistlibrary.reader.library.LibraryBackup
import app.marxistlibrary.reader.library.changedRecords
import app.marxistlibrary.reader.library.readLibraryBackup
import app.marxistlibrary.reader.library.writeLibraryBackup
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.time.Instant

class LibraryBackupTest {
    @get:Rule
    val workspace = TemporaryFolder()

    private val now = 1_790_000_000_000L
    private val path = "/chinese/marx/index.htm"
    private val note = Bookmark("test", path, path, "文献", "a".repeat(64), "section", "", 0,
        "", "阅读笔记".repeat(2_500), now)

    private fun backup(marks: List<Bookmark>) =
        LibraryBackup(exportedAt = Instant.ofEpochMilli(now).toString(), favorites = emptyList(),
            bookmarks = marks, positions = emptyList())

    @Test
    fun epubSpinePrefixDoesNotConsumeTheParagraphIdBudget() {
        val epub = "/chinese/book.epub"
        val anchor = "epub:123:" + "p".repeat(500)
        val mark = note.copy(edition = epub, path = epub, anchor = anchor)
        val row = ReadingPosition(epub, epub, "正文", note.digest, anchor, "引用", 2, now)
        val data = backup(listOf(mark)).copy(positions = listOf(row))
        val output = ByteArrayOutputStream()
        writeLibraryBackup(data, output, now)
        assertEquals(data, readLibraryBackup(output.toByteArray().inputStream(), now))
        for (invalid in listOf(anchor + "x", "epub:no:" + "x".repeat(500), "x".repeat(501))) {
            assertThrows(IllegalArgumentException::class.java) {
                writeLibraryBackup(backup(listOf(mark.copy(anchor = invalid))), ByteArrayOutputStream(), now)
            }
        }
    }

    @Test
    fun mergeWritesOnlyNewRecordsAndTheNewestChangeForEachKey() {
        val old = note.copy(updatedAt = now - 1)
        val latest = note.copy(updatedAt = now + 2)
        val added = note.copy(id = "added")
        val local = listOf(RecordTime(note.id, now), RecordTime("untouched", now))
        fun merge(vararg input: Bookmark) =
            changedRecords(local, input.toList(), Bookmark::id, Bookmark::updatedAt).toList()
        assertTrue(merge(old, note).isEmpty())
        assertEquals(listOf(latest, added), merge(old, latest, note, added, added))
    }

    @Test
    fun progressIsOptionalForLegacyBackupsAndRoundTripsForNewReaders() {
        val position = ReadingPosition(path, path, "序言", "a".repeat(64), "p12", "段落", 8, now, 43)
        val data = backup(emptyList()).copy(positions = listOf(position))
        val json = ByteArrayOutputStream().also { writeLibraryBackup(data, it, now) }.toString("UTF-8")
        assertEquals(data, readLibraryBackup(json.byteInputStream(), now))
        val legacy = json.replace(Regex(""",\s*"progress"\s*:\s*43"""), "")
        assertEquals(position.copy(progress = null), readLibraryBackup(legacy.byteInputStream(), now).positions.single())
        assertThrows(IllegalArgumentException::class.java) {
            writeLibraryBackup(data.copy(positions = listOf(position.copy(progress = 101))), ByteArrayOutputStream(), now)
        }
    }

    @Test
    fun largePlaintextBackupCanBeExportedAndRestored() {
        val data = backup(List(700) { note.copy(id = "note-$it") })
        val file = workspace.newFile()
        file.outputStream().buffered().use { writeLibraryBackup(data, it, now) }
        assertTrue(file.length() > 20L * 1024 * 1024)
        val restored = file.inputStream().buffered().use { readLibraryBackup(it, now) }
        assertEquals(data, restored)
    }

    @Test
    fun exportAndRestoreUseTheSameUtf8SizeLimit() {
        val data = backup(listOf(note))
        val encoded = ByteArrayOutputStream().also { writeLibraryBackup(data, it, now) }.toByteArray()
        val limit = encoded.size.toLong() - 1
        assertThrows(IOException::class.java) { writeLibraryBackup(data, ByteArrayOutputStream(), now, limit) }
        assertThrows(IOException::class.java) { readLibraryBackup(encoded.inputStream(), now, limit) }
        assertEquals(data, readLibraryBackup(encoded.inputStream(), now, encoded.size.toLong()))
    }
}
