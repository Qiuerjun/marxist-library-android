package app.marxistlibrary.reader.library

import androidx.room.withTransaction
import app.marxistlibrary.reader.AuthorLengthLimit
import app.marxistlibrary.reader.Bookmark
import app.marxistlibrary.reader.Favorite
import app.marxistlibrary.reader.LibraryDatabase
import app.marxistlibrary.reader.ReadingPosition
import app.marxistlibrary.reader.RecordTime
import app.marxistlibrary.reader.sources.ArchiveRef
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.withContext
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.decodeFromStream
import kotlinx.serialization.json.encodeToStream
import java.io.FilterInputStream
import java.io.FilterOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.time.Instant
import java.util.UUID

@Serializable
data class LibraryBackup(
    val schemaVersion: Int = 1,
    val exportedAt: String,
    val favorites: List<Favorite>,
    val bookmarks: List<Bookmark>,
    val positions: List<ReadingPosition>
)

private const val ClockSkewMillis = 5 * 60_000L
private const val TitleLengthLimit = 500
internal const val MaxLibraryBackupBytes = 64L * 1024 * 1024
private val BackupJson = Json { ignoreUnknownKeys = true; prettyPrint = true; encodeDefaults = true }

// Count UTF-8 bytes on both paths so a successful export always fits the same import boundary.
@OptIn(ExperimentalSerializationApi::class)
internal fun writeLibraryBackup(backup: LibraryBackup, output: OutputStream, now: Long, limit: Long = MaxLibraryBackupBytes) {
    val bounded = object : FilterOutputStream(output) {
        private var written = 0L
        private fun reserve(size: Int) {
            if (size > limit - written) throw IOException("书架备份超过可恢复的大小上限")
            written += size
        }
        override fun write(value: Int) {
            reserve(1)
            out.write(value)
        }
        override fun write(bytes: ByteArray, offset: Int, size: Int) {
            reserve(size)
            out.write(bytes, offset, size)
        }
    }
    BackupJson.encodeToStream(backup.checkForRestore(now), bounded)
    bounded.flush()
}

@OptIn(ExperimentalSerializationApi::class)
internal fun readLibraryBackup(input: InputStream, now: Long, limit: Long = MaxLibraryBackupBytes): LibraryBackup {
    val bounded = object : FilterInputStream(input) {
        private var readBytes = 0L
        private fun count(size: Int): Int {
            if (size > 0) {
                readBytes += size
                if (readBytes > limit) throw IOException("书架备份超过可恢复的大小上限")
            }
            return size
        }
        override fun read(): Int = `in`.read().also { if (it >= 0) count(1) }
        override fun read(bytes: ByteArray, offset: Int, size: Int): Int = count(`in`.read(bytes, offset, size))
    }
    return BackupJson.decodeFromStream<LibraryBackup>(bounded).checkForRestore(now)
}

internal fun LibraryBackup.checkForRestore(now: Long): LibraryBackup {
    val deadline = now + ClockSkewMillis
    require(schemaVersion == 1) { "暂未支持这个备份版本" }
    val exported = runCatching { Instant.parse(exportedAt) }.getOrNull()
    require(exported != null) { "备份时间格式有误" }
    require(exported <= Instant.ofEpochMilli(deadline)) { "备份时间晚于当前设备时间" }
    require(favorites.size.toLong() + bookmarks.size + positions.size <= 60_000) { "备份记录过多" }
    require(favorites.all {
        ref(it.path, it.anchor)?.key == it.key && text(it.title) && it.author.length <= AuthorLengthLimit
    }) { "备份含格式无效或过长的收藏记录" }
    require(bookmarks.all {
        readingRef(it.path, it.anchor) && ref(it.edition, "") != null && text(it.title) &&
            it.id.length in 1..100 && it.offset >= 0 &&
            it.selection.length <= 10_000 && it.note.length <= 10_000 && it.quote.length <= 500 && sha(it.digest)
    }) { "备份含格式无效或过长的书签记录" }
    require(positions.all {
        readingRef(it.path, it.anchor) && ref(it.edition, "") != null && text(it.title) &&
            it.offset >= 0 && it.quote.length <= 500 && sha(it.digest) && (it.progress == null || it.progress in 0..100)
    }) { "备份含格式无效或过长的阅读进度" }
    require(favorites.all { it.updatedAt in 1..deadline } && bookmarks.all { it.updatedAt in 1..deadline } &&
        positions.all { it.updatedAt in 1..deadline }) { "备份含无效或超前的记录时间" }
    return copy(
        favorites = favorites.map { if (it.updatedAt > now) it.copy(updatedAt = now) else it },
        bookmarks = bookmarks.map { if (it.updatedAt > now) it.copy(updatedAt = now) else it },
        positions = positions.map { if (it.updatedAt > now) it.copy(updatedAt = now) else it }
    )
}

private fun ref(path: String, anchor: String): ArchiveRef? {
    if (anchor.length > ArchiveRef.MaxAnchorLength) return null
    return ArchiveRef.parse(path)?.takeIf { it.path == path && it.anchor.isEmpty() }?.copy(anchor = anchor)
}

// EPUB stores the spine index ahead of the same 500-character DOM id as the HTML reader.
private val epubPrefix = Regex("^epub:([0-9]{1,10}):")

private fun readingRef(path: String, anchor: String): Boolean {
    if (anchor.length <= ArchiveRef.MaxAnchorLength) return ref(path, anchor) != null
    val prefix = epubPrefix.find(anchor) ?: return false
    return prefix.groupValues[1].toIntOrNull() != null &&
        anchor.length - prefix.value.length <= ArchiveRef.MaxAnchorLength && ref(path, "") != null
}

internal fun <T> changedRecords(
    existing: List<RecordTime>, incoming: List<T>, key: (T) -> String, time: (T) -> Long
): Collection<T> {
    val times = existing.associate { it.recordId to it.updatedAt }
    val changes = mutableMapOf<String, T>()
    for (item in incoming) {
        val id = key(item)
        val latest = changes[id]?.let(time) ?: times[id]
        if (latest == null || time(item) > latest) changes[id] = item
    }
    return changes.values
}

private fun text(title: String) = title.isNotBlank() && title.length <= TitleLengthLimit
private fun sha(value: String) = value.length == 64 && value.all { it in '0'..'9' || it in 'a'..'f' }

// The device owns reading records. Export and restore operate on the same Room transaction.
class ReadingLibrary(private val database: LibraryDatabase) {
    private val dao = database.library()
    val favorites = dao.favorites()
    val bookmarks = dao.bookmarks()
    val history = dao.positions()
    fun favoriteAnchor(path: String) = dao.favoriteAnchor(path)
    fun marks(path: String) = dao.bookmarks(path)

    suspend fun favorite(ref: ArchiveRef, title: String, author: String, selected: Boolean) = withContext(Dispatchers.IO) {
        if (selected) dao.putFavorite(Favorite(ref.key, ref.path, ref.anchor, title.take(TitleLengthLimit),
            author.take(AuthorLengthLimit), System.currentTimeMillis()))
        else dao.removeFavorite(ref.key)
    }

    suspend fun mostRecent(edition: String) = withContext(Dispatchers.IO) { dao.position(edition) }

    // Old links saved chapters separately. Include them without rewriting history or
    // relying on the shelf's 100-row window. Older SQLite builds allow 999 bind parameters.
    fun directoryPosition(editions: Set<String>) =
        combine(editions.chunked(900).map(dao::newestPosition)) { records ->
            records.filterNotNull().maxByOrNull { it.updatedAt }
        }.distinctUntilChanged()

    suspend fun save(position: ReadingPosition) = withContext(Dispatchers.IO) {
        database.withTransaction {
            val old = dao.position(position.edition)?.updatedAt ?: 0L
            // Earlier versions accepted backup timestamps far ahead of the device clock.
            if (old <= position.updatedAt || old > System.currentTimeMillis() + ClockSkewMillis) {
                dao.putPosition(position.copy(title = position.title.take(TitleLengthLimit)))
            }
        }
    }

    suspend fun addMark(position: ReadingPosition, selection: String = "", note: String = "") = withContext(Dispatchers.IO) {
        dao.putBookmark(Bookmark(UUID.randomUUID().toString(), position.edition, position.path, position.title.take(TitleLengthLimit),
            position.digest, position.anchor, position.quote, position.offset, selection.take(10_000),
            note.take(10_000), System.currentTimeMillis()))
    }

    suspend fun editMark(bookmark: Bookmark, note: String) = withContext(Dispatchers.IO) {
        dao.putBookmark(bookmark.copy(note = note.take(10_000), updatedAt = System.currentTimeMillis()))
    }

    suspend fun removeMark(id: String) = withContext(Dispatchers.IO) { dao.removeBookmark(id) }

    suspend fun removeShelfItems(keys: Set<String>, favorites: Boolean) = withContext(Dispatchers.IO) {
        database.withTransaction {
            keys.forEach { key -> if (favorites) dao.removeFavorite(key) else dao.removePosition(key) }
        }
    }

    suspend fun removePosition(edition: String) = withContext(Dispatchers.IO) { dao.removePosition(edition) }

    suspend fun export(output: OutputStream) = withContext(Dispatchers.IO) {
        val backup = database.withTransaction {
            LibraryBackup(exportedAt = Instant.now().toString(),
                favorites = dao.allFavorites(), bookmarks = dao.allBookmarks(), positions = dao.allPositions())
        }
        writeLibraryBackup(backup, output, System.currentTimeMillis())
    }

    suspend fun extract(input: InputStream): LibraryBackup = withContext(Dispatchers.IO) {
        readLibraryBackup(input, System.currentTimeMillis())
    }

    suspend fun merge(backup: LibraryBackup) = withContext(Dispatchers.IO) {
        database.withTransaction {
            if (backup.favorites.isNotEmpty()) {
                changedRecords(dao.favoriteTimes(), backup.favorites, Favorite::key, Favorite::updatedAt).forEach(dao::putFavorite)
            }
            if (backup.bookmarks.isNotEmpty()) {
                changedRecords(dao.bookmarkTimes(), backup.bookmarks, Bookmark::id, Bookmark::updatedAt).forEach(dao::putBookmark)
            }
            if (backup.positions.isNotEmpty()) {
                changedRecords(dao.positionTimes(), backup.positions, ReadingPosition::edition, ReadingPosition::updatedAt).forEach(dao::putPosition)
            }
        }
    }

    suspend fun exportNotes(): String = withContext(Dispatchers.IO) {
        buildString {
            appendLine("# 阅读笔记")
            dao.allBookmarks().filter { it.note.isNotBlank() || it.selection.isNotBlank() }
                .sortedByDescending { it.updatedAt }.forEach { bookmark ->
                    appendLine()
                    appendLine("## " + bookmark.title.replace('\n', ' ').replace('\r', ' '))
                    bookmark.selection.lineSequence().filter(String::isNotBlank).forEach { appendLine("> $it") }
                    if (bookmark.note.isNotBlank()) appendLine(bookmark.note)
                    appendLine()
                    appendLine("[文献原文](${ArchiveRef(bookmark.path).original})")
                }
        }
    }

}
