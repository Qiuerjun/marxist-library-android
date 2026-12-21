package app.marxistlibrary.reader

import androidx.room.AutoMigration
import androidx.room.ColumnInfo
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.Fts4
import androidx.room.Index
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.ProvidedAutoMigrationSpec
import androidx.room.Query
import androidx.room.RoomDatabase
import androidx.room.Transaction
import androidx.room.Upsert
import androidx.room.migration.AutoMigrationSpec
import androidx.sqlite.db.SupportSQLiteDatabase
import app.marxistlibrary.reader.catalog.PageFormat
import app.marxistlibrary.reader.catalog.isNavigationLabel
import app.marxistlibrary.reader.search.ChineseText
import kotlinx.coroutines.flow.Flow
import kotlinx.serialization.Serializable

internal const val AuthorLengthLimit = 500

class LimitLegacyAuthors : AutoMigrationSpec {
    override fun onPostMigrate(db: SupportSQLiteDatabase) {
        db.execSQL("UPDATE favorites SET author = substr(author, 1, $AuthorLengthLimit) WHERE length(author) > $AuthorLengthLimit")
    }
}

// Canonical paths identify documents and editions across mirrors.
@Serializable
@Entity(tableName = "catalog", indices = [Index("path"), Index("category")])
data class CatalogEntry(
    @PrimaryKey val key: String,
    val path: String,
    val anchor: String,
    val title: String,
    val author: String = "",
    val category: String = "",
    val kind: String = "document",
    val rank: Int = 0,
    val searchable: String = "",
    @ColumnInfo(defaultValue = "''") val foldedTitle: String = "",
    @ColumnInfo(defaultValue = "''") val searchFormat: String = catalogFormat(title, path, kind)
)

private fun catalogFormat(title: String, path: String, kind: String): String = when {
    title.isNavigationLabel() -> ""
    kind == "directory" -> PageFormat.DIRECTORY.name
    else -> PageFormat.fromPath(path).name
}

@ProvidedAutoMigrationSpec
class IndexCatalogTitles(private val chinese: ChineseText) : AutoMigrationSpec {
    override fun onPostMigrate(db: SupportSQLiteDatabase) {
        // Use the same Unicode folding and URL rules for previously synced and new titles.
        db.compileStatement("UPDATE catalog SET foldedTitle = ?, searchFormat = ? WHERE rowid = ?").use { update ->
            var after = Long.MIN_VALUE
            while (true) {
                val batch = db.query("SELECT rowid, title, path, kind FROM catalog WHERE rowid > ? ORDER BY rowid LIMIT 256",
                    arrayOf(after)).use { rows ->
                    buildList {
                        while (rows.moveToNext()) {
                            val title = rows.getString(1)
                            add(Triple(rows.getLong(0), chinese.fold(title), catalogFormat(title, rows.getString(2), rows.getString(3))))
                        }
                    }
                }
                if (batch.isEmpty()) break
                for ((id, title, format) in batch) {
                    update.bindString(1, title)
                    update.bindString(2, format)
                    update.bindLong(3, id)
                    update.executeUpdateDelete()
                    after = id
                }
            }
        }
    }
}

@Entity(tableName = "directory_links", primaryKeys = ["path", "parent"])
data class DirectoryLink(val path: String, val parent: String, val parentTitle: String)

data class StoredFormat(val path: String, val format: String)

data class RecordTime(val recordId: String, val updatedAt: Long)

@Entity(tableName = "pages")
data class SavedPage(
    @PrimaryKey val path: String,
    val title: String,
    val format: String,
    val digest: String,
    val metadata: String,
    val origin: String,
    val tag: String?,
    val modified: String?,
    val fetchedAt: Long,
    val accessedAt: Long,
    val size: Long
)

@Serializable
@Entity(tableName = "favorites")
data class Favorite(
    @PrimaryKey val key: String,
    val path: String,
    val anchor: String,
    val title: String,
    val author: String,
    val updatedAt: Long
)

@Serializable
@Entity(tableName = "positions")
data class ReadingPosition(
    @PrimaryKey val edition: String,
    val path: String,
    val title: String,
    val digest: String,
    val anchor: String,
    val quote: String,
    val offset: Int,
    val updatedAt: Long,
    val progress: Int? = null
)

@Serializable
@Entity(tableName = "bookmarks", indices = [Index("path")])
data class Bookmark(
    @PrimaryKey val id: String,
    val edition: String,
    val path: String,
    val title: String,
    val digest: String,
    val anchor: String,
    val quote: String,
    val offset: Int,
    val selection: String,
    val note: String,
    val updatedAt: Long
)

@Entity(tableName = "mirrors")
data class CustomMirror(
    @PrimaryKey val id: String,
    val title: String,
    val base: String,
    @ColumnInfo(defaultValue = "0") val allowLocalNetwork: Boolean = false
)

@Entity(tableName = "updates", indices = [Index("publishedAt")])
data class UpdateEntry(
    @PrimaryKey val key: String,
    val path: String,
    val anchor: String,
    val title: String,
    val publishedAt: Long
)

@Entity(tableName = "downloads", indices = [Index(value = ["key"], unique = true)])
data class DownloadTask(
    @PrimaryKey(autoGenerate = true) val id: Int = 0,
    val key: String,
    val root: String,
    val title: String,
    val recursive: Boolean = false,
    val state: String = "QUEUED",
    val error: String = "",
    val total: Int = 0,
    val count: Int = 0,
    val attempts: Int = 0,
    val retryAt: Long = 0,
    val generation: Int = 0,
    val updatedAt: Long
)

@Entity(tableName = "download_items", primaryKeys = ["taskId", "path"], indices = [Index("path")])
data class DownloadItem(
    val taskId: Int,
    val path: String,
    val title: String,
    val discovered: Boolean = false,
    val digest: String = "",
    val error: String = ""
)

@Entity(tableName = "paragraphs", indices = [Index("path")])
data class Paragraph(
    @PrimaryKey(autoGenerate = true) @ColumnInfo(name = "rowid") val id: Long = 0,
    val path: String,
    val digest: String,
    val anchor: String,
    val text: String,
    val normalized: String,
    val terms: String
)

@Fts4(contentEntity = Paragraph::class, tokenizer = "unicode61")
@Entity(tableName = "paragraph_index")
data class ParagraphIndex(val terms: String)

data class ParagraphMatch(
    val id: Long,
    val path: String,
    val digest: String,
    val anchor: String,
    val text: String,
    val title: String?
)

// A running download can be between saving its cache entry and pinning it for offline use.
private const val DownloadProtectsCache =
    "(digest != '' OR taskId IN (SELECT id FROM downloads WHERE state = 'RUNNING'))"

private const val SearchCollection = "WITH RECURSIVE collection_paths(path) AS (" +
    "SELECT :collection WHERE :collection != '' UNION SELECT directory_links.path FROM directory_links " +
    "JOIN collection_paths ON directory_links.parent = collection_paths.path) "

private const val CatalogOrder = " ORDER BY CASE WHEN foldedTitle = :query THEN 0 " +
    "WHEN instr(foldedTitle, :query) > 0 THEN 1 ELSE 2 END, rank, key "

@Dao
interface LibraryDao {
    @Insert(onConflict = OnConflictStrategy.IGNORE) fun putSeedCatalog(entries: List<CatalogEntry>)
    @Upsert fun putCatalog(entries: List<CatalogEntry>)
    @Query("SELECT * FROM catalog WHERE category IN ('作者', '全集', '专题', '词典', '推荐') ORDER BY rank, key")
    fun homeCatalog(): Flow<List<CatalogEntry>>
    @Query("SELECT * FROM catalog WHERE path = :path ORDER BY CASE WHEN anchor = '' THEN 0 ELSE 1 END LIMIT 1")
    fun entry(path: String): CatalogEntry?
    @Query(SearchCollection +
        "SELECT * FROM catalog WHERE (:query = '' OR instr(searchable, :query) > 0) " +
        "AND (:author = '' OR author = :author OR (category = '作者' AND title = :author)) " +
        "AND (:collection = '' OR path IN (SELECT path FROM collection_paths)) " +
        "AND searchFormat != '' AND (:format = '' OR searchFormat = :format)" +
        CatalogOrder + "LIMIT :limit OFFSET :offset")
    fun findCatalog(query: String, author: String = "", collection: String = "",
        format: String = "", limit: Int = 61, offset: Int = 0): List<CatalogEntry>
    // Several anchors can point at one collection. Pick its best matching label before paging.
    @Query("SELECT * FROM catalog AS entry WHERE kind = 'directory' AND searchFormat != '' " +
        "AND key = (SELECT key FROM catalog WHERE path = entry.path AND kind = 'directory' " +
        "AND searchFormat != '' AND (:query = '' OR instr(searchable, :query) > 0)" +
        CatalogOrder + "LIMIT 1)" + CatalogOrder + "LIMIT :limit OFFSET :offset")
    fun findDirectories(query: String, limit: Int, offset: Int): List<CatalogEntry>
    @Query("SELECT COUNT(*) FROM catalog") fun catalogCount(): Flow<Int>
    @Query("SELECT COUNT(DISTINCT path) FROM paragraphs") fun indexedDocumentCount(): Flow<Int>
    @Query("SELECT DISTINCT author FROM catalog WHERE author != '' ORDER BY author") fun catalogAuthors(): List<String>
    @Query("SELECT DISTINCT path FROM catalog WHERE kind = 'directory' AND path IN (:paths)")
    fun knownDirectories(paths: List<String>): List<String>

    @Upsert fun putDirectoryLinks(links: List<DirectoryLink>)
    @Query("SELECT count(*) FROM directory_links") fun directoryLinkCount(): Int
    @Query("SELECT * FROM directory_links WHERE path = :path ORDER BY parent") fun directoryParents(path: String): List<DirectoryLink>
    @Query("SELECT * FROM pages WHERE format = 'DIRECTORY'") fun directoryPages(): List<SavedPage>

    @Upsert fun putPage(page: SavedPage)
    @Query("SELECT * FROM pages WHERE path = :path") fun page(path: String): SavedPage?
    @Query("UPDATE pages SET accessedAt = :time WHERE path = :path") fun touchPage(path: String, time: Long)
    @Query("DELETE FROM pages WHERE path = :path AND digest = :digest") fun removePage(path: String, digest: String)
    @Query("SELECT * FROM pages ORDER BY accessedAt ASC") fun pages(): List<SavedPage>
    @Query("SELECT path, format FROM pages WHERE path IN (:paths)") fun savedFormats(paths: List<String>): List<StoredFormat>
    @Query("SELECT path FROM directory_links WHERE parent = :parent ORDER BY path") fun directoryChildren(parent: String): List<String>
    @Query("SELECT fetchedAt FROM pages WHERE path = :path") fun lastFetched(path: String): Long?
    @Query("SELECT DISTINCT path FROM download_items WHERE " + DownloadProtectsCache)
    fun cacheProtectedPaths(): List<String>
    @Query("SELECT EXISTS(SELECT 1 FROM download_items WHERE path = :path AND " + DownloadProtectsCache + ")")
    fun isCacheProtected(path: String): Boolean

    @Upsert fun putFavorite(favorite: Favorite)
    @Query("SELECT * FROM favorites ORDER BY updatedAt DESC") fun favorites(): Flow<List<Favorite>>
    @Query("SELECT anchor FROM favorites WHERE path = :path ORDER BY updatedAt DESC LIMIT 1")
    fun favoriteAnchor(path: String): Flow<String?>
    @Query("SELECT * FROM favorites") fun allFavorites(): List<Favorite>
    @Query("SELECT `key` AS recordId, updatedAt FROM favorites") fun favoriteTimes(): List<RecordTime>
    @Query("DELETE FROM favorites WHERE `key` = :key") fun removeFavorite(key: String)

    @Upsert fun putBookmark(bookmark: Bookmark)
    @Query("SELECT * FROM bookmarks ORDER BY updatedAt DESC") fun bookmarks(): Flow<List<Bookmark>>
    @Query("SELECT * FROM bookmarks WHERE path = :path ORDER BY updatedAt DESC") fun bookmarks(path: String): Flow<List<Bookmark>>
    @Query("SELECT * FROM bookmarks") fun allBookmarks(): List<Bookmark>
    @Query("SELECT id AS recordId, updatedAt FROM bookmarks") fun bookmarkTimes(): List<RecordTime>
    @Query("DELETE FROM bookmarks WHERE id = :id") fun removeBookmark(id: String)

    @Upsert fun putPosition(position: ReadingPosition)
    @Query("SELECT * FROM positions WHERE edition = :edition") fun position(edition: String): ReadingPosition?
    @Query("SELECT * FROM positions WHERE edition IN (:editions) ORDER BY updatedAt DESC, edition LIMIT 1")
    fun newestPosition(editions: List<String>): Flow<ReadingPosition?>
    @Query("SELECT * FROM positions ORDER BY updatedAt DESC LIMIT 100") fun positions(): Flow<List<ReadingPosition>>
    @Query("SELECT * FROM positions") fun allPositions(): List<ReadingPosition>
    @Query("SELECT edition AS recordId, updatedAt FROM positions") fun positionTimes(): List<RecordTime>
    @Query("DELETE FROM positions WHERE edition = :edition") fun removePosition(edition: String)

    @Upsert fun putMirror(mirror: CustomMirror)
    @Query("SELECT * FROM mirrors ORDER BY title") fun mirrors(): Flow<List<CustomMirror>>
    @Query("SELECT * FROM mirrors ORDER BY title") fun customMirrors(): List<CustomMirror>
    @Query("UPDATE mirrors SET allowLocalNetwork = :allowed WHERE id = :id") fun allowMirrorLocalNetwork(id: String, allowed: Boolean)
    @Query("DELETE FROM mirrors WHERE id = :id") fun removeMirror(id: String)

    @Upsert fun putUpdates(entries: List<UpdateEntry>)
    @Query("SELECT * FROM updates ORDER BY publishedAt DESC LIMIT 120") fun updates(): Flow<List<UpdateEntry>>

    @Insert fun createTask(task: DownloadTask): Long
    @Upsert fun putTask(task: DownloadTask)
    @Query("SELECT * FROM downloads WHERE id = :id") fun task(id: Int): DownloadTask?
    @Query("SELECT * FROM downloads WHERE `key` = :key") fun task(key: String): DownloadTask?
    @Query("SELECT * FROM downloads ORDER BY updatedAt DESC") fun tasks(): Flow<List<DownloadTask>>
    @Query("SELECT * FROM downloads WHERE state IN ('QUEUED', 'WAITING', 'RUNNING')") fun activeDownloads(): List<DownloadTask>
    @Query("SELECT * FROM downloads WHERE id = :id") fun observeTask(id: Int): Flow<DownloadTask?>
    @Query("DELETE FROM downloads WHERE id = :id") fun removeTask(id: Int)

    @Upsert fun putDownloadItems(items: List<DownloadItem>)
    @Query("SELECT * FROM download_items WHERE taskId = :taskId ORDER BY rowid") fun items(taskId: Int): List<DownloadItem>
    @Query("SELECT * FROM download_items WHERE taskId = :taskId ORDER BY rowid") fun observeItems(taskId: Int): Flow<List<DownloadItem>>
    @Query("DELETE FROM download_items WHERE taskId = :taskId") fun removeItems(taskId: Int)
    @Query("SELECT EXISTS(SELECT 1 FROM download_items WHERE path = :path AND digest = :digest)") fun isPinned(path: String, digest: String): Boolean
    @Query("SELECT * FROM pages WHERE EXISTS(SELECT 1 FROM download_items WHERE path = pages.path AND digest = pages.digest)")
    fun offlinePages(): List<SavedPage>
    @Query("SELECT DISTINCT i.path FROM download_items i JOIN pages p ON p.path = i.path AND p.digest = i.digest WHERE i.digest != ''")
    fun offlinePaths(): Flow<List<String>>
    @Query("UPDATE download_items SET digest = '', error = :error WHERE path = :path AND digest = :digest") fun invalidateItems(path: String, digest: String, error: String)
    @Query("SELECT DISTINCT taskId FROM download_items WHERE path = :path AND digest = :digest") fun relatedTasks(path: String, digest: String): List<Int>

    @Insert fun indexParagraphs(paragraphs: List<Paragraph>)
    @Query("DELETE FROM paragraphs WHERE path = :path") fun removeParagraphs(path: String)
    @Transaction
    fun replaceParagraphs(path: String, paragraphs: Sequence<Paragraph>) {
        removeParagraphs(path)
        paragraphs.chunked(128).forEach(::indexParagraphs)
    }

    @Query("DELETE FROM paragraphs WHERE path = :path AND NOT EXISTS(SELECT 1 FROM download_items WHERE path = paragraphs.path AND digest = paragraphs.digest)")
    fun removeUnpinnedParagraphs(path: String)

    @Transaction
    fun removeDownload(id: Int): Set<String> {
        val released = items(id).filter { it.digest.isNotBlank() }.map { it.path }.toSet()
        removeItems(id)
        removeTask(id)
        released.forEach(::removeUnpinnedParagraphs)
        return released
    }
    @Query(SearchCollection +
        "SELECT paragraphs.rowid AS id, paragraphs.path, paragraphs.digest, paragraphs.anchor, " +
            "paragraphs.text, pages.title FROM paragraphs " +
            "JOIN paragraph_index ON paragraphs.rowid = paragraph_index.rowid " +
            "LEFT JOIN pages ON paragraphs.path = pages.path " +
            "WHERE paragraph_index MATCH :terms AND instr(paragraphs.normalized, :query) > 0 " +
            "AND (:collection = '' OR paragraphs.path IN (SELECT path FROM collection_paths)) " +
            "AND (:author = '' OR EXISTS(SELECT 1 FROM catalog WHERE catalog.path = paragraphs.path AND author = :author)) " +
            "ORDER BY paragraphs.rowid LIMIT :limit OFFSET :offset"
    )
    fun findParagraphs(terms: String, query: String, author: String = "", collection: String = "",
        limit: Int = 160, offset: Int = 0): List<ParagraphMatch>
}

@Database(
    entities = [
        CatalogEntry::class, DirectoryLink::class, SavedPage::class, Favorite::class, ReadingPosition::class,
        Bookmark::class, CustomMirror::class, UpdateEntry::class, DownloadTask::class,
        DownloadItem::class, Paragraph::class, ParagraphIndex::class
    ],
    version = 5,
    autoMigrations = [
        AutoMigration(from = 1, to = 2),
        AutoMigration(from = 2, to = 3, spec = LimitLegacyAuthors::class),
        AutoMigration(from = 3, to = 4),
        AutoMigration(from = 4, to = 5, spec = IndexCatalogTitles::class)
    ]
)
abstract class LibraryDatabase : RoomDatabase() {
    abstract fun library(): LibraryDao
}

