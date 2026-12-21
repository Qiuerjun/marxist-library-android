package app.marxistlibrary.reader.catalog

import app.marxistlibrary.reader.DownloadItem

import android.net.Network
import android.util.Log
import android.util.Xml
import androidx.room.withTransaction
import app.marxistlibrary.reader.CatalogEntry
import app.marxistlibrary.reader.DirectoryLink
import app.marxistlibrary.reader.LibraryDatabase
import app.marxistlibrary.reader.Paragraph
import app.marxistlibrary.reader.ParagraphMatch
import app.marxistlibrary.reader.ReadingPosition
import app.marxistlibrary.reader.SavedPage
import app.marxistlibrary.reader.UpdateEntry
import app.marxistlibrary.reader.search.ChineseText
import app.marxistlibrary.reader.settings.CoverStyle
import app.marxistlibrary.reader.settings.Settings
import app.marxistlibrary.reader.sources.ArchiveHttp
import app.marxistlibrary.reader.sources.ArchiveProblem
import app.marxistlibrary.reader.sources.ArchiveRef
import app.marxistlibrary.reader.sources.ConnectionIssue
import app.marxistlibrary.reader.sources.MainSource
import app.marxistlibrary.reader.sources.Mirrors
import app.marxistlibrary.reader.sources.Source
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import org.jsoup.Jsoup
import org.xmlpull.v1.XmlPullParser
import java.io.ByteArrayInputStream
import java.io.File
import java.time.Instant
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.concurrent.ConcurrentHashMap

data class OpenPage(
    val ref: ArchiveRef,
    val title: String,
    val format: PageFormat,
    val details: PageDetails,
    val source: String = "",
    val digest: String = "",
    val file: File? = null,
    val downloaded: Boolean = false,
    val onlinePreview: Boolean = false
) {
    val chapters: List<Chapter> = details.chapters.map { it.copy(title = it.title.chapterTitle()) }
}

// Browse and download both resolve the same canonical page and local file.
class Archive(
    private val database: LibraryDatabase,
    private val seeds: SeedCatalog,
    val files: ArchiveFiles,
    private val chinese: ChineseText,
    private val settings: Settings,
    private val mirrors: Mirrors,
    private val http: ArchiveHttp,
    scope: CoroutineScope
) {
    private val dao = database.library()
    private val pages = Array(48) { Mutex() }
    private val imageSlots = Semaphore(3)
    private val cacheTrim = Mutex()
    private val openPages = ConcurrentHashMap<String, Int>()
    private val onlineFiles = ConcurrentHashMap<String, Set<File>>()
    private val trimRequests = Channel<Unit>(Channel.CONFLATED)
    private val json = Json { ignoreUnknownKeys = true }

    init {
        scope.launch(Dispatchers.IO) {
            for (request in trimRequests) {
                delay(5_000)
                trimRequests.tryReceive()
                try {
                    trimCache()
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (failure: Exception) {
                    Log.w("ArchiveCache", "Could not trim the document cache", failure)
                }
            }
        }
    }

    // Coalesce startup maintenance with early page and image loads. Keep explicit clears immediate.
    internal fun requestCacheTrim() {
        trimRequests.trySend(Unit)
    }

    fun keepOpen(path: String): () -> Unit {
        openPages.merge(path, 1, Int::plus)
        return {
            openPages.computeIfPresent(path) { _, count ->
                if (count == 1) onlineFiles.remove(path)
                (count - 1).takeIf { it > 0 }
            }
            requestCacheTrim()
        }
    }

    suspend fun originalAddress(ref: ArchiveRef, origin: String): String =
        mirrors.all().find { it.id == origin }?.let(ref::address) ?: ref.original

    suspend fun installSeed() = withContext(Dispatchers.IO) {
        database.withTransaction {
            dao.putSeedCatalog(seeds.entries())
            if (dao.directoryLinkCount() == 0) {
                dao.directoryPages().forEach { page ->
                    recordDirectoryLinks(page.path, page.title, decode(page.metadata).chapters)
                }
            }
            dao.putDirectoryLinks(seeds.directoryLinks())
        }
    }

    fun seedEntries() = seeds.entries()

    fun seedPreview(ref: ArchiveRef): OpenPage? = seedPage(ref)

    suspend fun documentFormats(paths: Set<String>): Map<String, PageFormat> = withContext(Dispatchers.IO) {
        buildMap {
            paths.chunked(400).forEach { group ->
                dao.knownDirectories(group).forEach { path ->
                    val inferred = PageFormat.fromPath(path)
                    put(path, if (inferred == PageFormat.ARTICLE) PageFormat.DIRECTORY else inferred)
                }
                dao.savedFormats(group).forEach { item ->
                    val stored = PageFormat.valueOf(item.format)
                    put(item.path, if (stored == PageFormat.ARTICLE && seeds.isDirectory(item.path)) PageFormat.DIRECTORY else stored)
                }
            }
        }
    }

    suspend fun directoryTrail(path: String, visitedFrom: List<String>): List<Chapter> = withContext(Dispatchers.IO) {
        val ancestors = directoryAncestors(path, visitedFrom) { child ->
            val recorded = dao.directoryParents(child).sortedBy { it.parent == LibraryDirectory.ref.path }
            (listOfNotNull(seeds.parent(child)) + recorded).distinctBy { it.parent }
        }.mapNotNull { link ->
            if (link.parent == LibraryDirectory.ref.path) return@mapNotNull LibraryDirectory
            val title = seeds.title(link.parent) ?: dao.entry(link.parent)?.title?.takeUnless { it.isNavigationLabel() }
                ?: dao.page(link.parent)?.title ?: link.parentTitle
            title.takeIf(String::isNotBlank)?.let { Chapter(ArchiveRef(link.parent), it) }
        }
        if (path == LibraryDirectory.ref.path || ancestors.firstOrNull() == LibraryDirectory) ancestors
        else listOf(LibraryDirectory) + ancestors
    }

    suspend fun open(
        ref: ArchiveRef,
        force: Boolean = false,
        forDownload: Boolean = false,
        network: Network? = null,
        selectedSource: String? = null,
        localOnly: Boolean = false,
        progress: (ArchiveProgress) -> Unit = {}
    ): OpenPage = withContext(Dispatchers.IO) {
        progress(ArchiveProgress(ArchiveStage.CACHE))
        val key = (ref.path.hashCode() and Int.MAX_VALUE) % pages.size
        pages[key].withLock {
            val old = dao.page(ref.path)
            val cached = old?.let { fromLocal(ref, it) }
            if (selectedSource == null && (!force || cached?.downloaded == true) && cached != null) {
                dao.touchPage(ref.path, System.currentTimeMillis())
                if (forDownload && !cached.details.downloadsAllowed) throw ArchiveProblem(ConnectionIssue.REJECTED)
                return@withLock cached
            }
            if (localOnly) throw ArchiveProblem(ConnectionIssue.OFFLINE)
            val onlinePreview = selectedSource != null && cached != null &&
                (cached.downloaded || dao.isCacheProtected(ref.path))
            val page = try {
                val format = PageFormat.fromPath(ref.path).takeIf { it == PageFormat.PDF || it == PageFormat.EPUB }
                if (format == null) withTimeout(16_000) {
                    fromSources(ref.path, shortRequest = true, selectedSource = selectedSource) {
                        progress(ArchiveProgress(ArchiveStage.CONNECT))
                        fetchHtml(ref, it, old, network, onlinePreview, progress)
                    }
                } else fromSources(ref.path, selectedSource = selectedSource) {
                    progress(ArchiveProgress(ArchiveStage.CONNECT))
                    fetchAttachment(ref, it, format, network, onlinePreview, progress)
                }
            } catch (problem: TimeoutCancellationException) {
                if (force || forDownload || selectedSource != null) throw ArchiveProblem(ConnectionIssue.TIMEOUT)
                return@withLock cached ?: seedPage(ref) ?: throw ArchiveProblem(ConnectionIssue.TIMEOUT)
            } catch (problem: ArchiveProblem) {
                if (force || forDownload || selectedSource != null) throw problem
                return@withLock cached ?: seedPage(ref) ?: throw problem
            }
            if (forDownload && !page.details.downloadsAllowed) throw ArchiveProblem(ConnectionIssue.REJECTED)
            page
        }
    }

    suspend fun warmIllustrations(page: OpenPage): Boolean = withContext(Dispatchers.IO) {
        val wanted = page.details.illustrations.filterNot { files.image(it.key, it.extension).isFile }
        if (wanted.isEmpty() || !mirrors.online()) return@withContext false
        val source = mirrors.all().find { it.id == page.source } ?: MainSource
        coroutineScope {
            wanted.map { illustration ->
                async {
                    withTimeoutOrNull(9000) {
                        try {
                            fetchImage(source, illustration, null)
                            true
                        } catch (_: ArchiveProblem) {
                            false
                        }
                    } ?: false
                }
            }.awaitAll().any { it }
        }
    }

    // Browsing a grid must not trigger a network request for every visible document.
    suspend fun cachedCover(path: String): File? = withContext(Dispatchers.IO) {
        val metadata = dao.page(path)?.metadata ?: return@withContext null
        val cover = decode(metadata).cover ?: return@withContext null
        files.image(cover.key, cover.extension).takeIf { it.isFile }
    }

    suspend fun coverFile(path: String): File? = withContext(Dispatchers.IO) {
        if (settings.current().coverStyle == CoverStyle.TEXT) return@withContext null
        val ref = ArchiveRef.parse(path) ?: return@withContext null
        val extension = ref.path.substringBefore('?').substringAfterLast('.').lowercase()
        if (extension in setOf("pdf", "epub") || !ArchiveMarkup.supportedPath(ref.path)) return@withContext null
        val page = withTimeoutOrNull(6500) {
            try {
                open(ref)
            } catch (_: ArchiveProblem) {
                null
            }
        } ?: return@withContext null
        coverFile(page)
    }

    suspend fun coverFile(page: OpenPage, network: Network? = null): File? = withContext(Dispatchers.IO) {
        val cover = page.details.cover ?: return@withContext null
        val file = files.image(cover.key, cover.extension)
        if (file.isFile) return@withContext file
        if (!mirrors.online()) return@withContext null
        val source = mirrors.all().find { it.id == page.source } ?: MainSource
        withTimeoutOrNull(6500) {
            try {
                fetchImage(source, cover, network)
                file
            } catch (_: ArchiveProblem) {
                null
            }
        }
    }

    suspend fun paragraphs(page: OpenPage): Sequence<Paragraph>? = withContext(Dispatchers.IO) {
        if (page.format != PageFormat.ARTICLE || page.file == null) return@withContext null
        paragraphs(page.ref.path, page.digest, page.file)
    }

    private fun paragraphs(path: String, digest: String, file: File): Sequence<Paragraph> =
        ArchiveMarkup.readingBody(file.readText()).select("[data-reading-anchor]").asSequence().mapNotNull { node ->
            val text = node.text().trim().take(8_000)
            val normalized = chinese.fold(text)
            if (normalized.length < 2) return@mapNotNull null
            Paragraph(path = path, digest = digest, anchor = node.id(), text = text,
                normalized = normalized, terms = chinese.terms(normalized).joinToString(" "))
        }

    // Older installs can have missing or truncated indexes for files they already downloaded.
    internal suspend fun refreshOfflineIndex() = withContext(Dispatchers.IO) {
        val revision = 2
        if (settings.indexRevision() >= revision) return@withContext
        for (saved in dao.offlinePages()) {
            ensureActive()
            if (saved.format != PageFormat.ARTICLE.name) continue
            val file = files.body(saved.digest)
            if (!file.isFile) continue
            val paragraphs = paragraphs(saved.path, saved.digest, file)
            database.withTransaction {
                if (dao.isPinned(saved.path, saved.digest) && dao.page(saved.path)?.digest == saved.digest) {
                    dao.replaceParagraphs(saved.path, paragraphs)
                }
            }
        }
        settings.indexRevision(revision)
    }

    val catalogCount = dao.catalogCount()
    val indexedDocumentCount = dao.indexedDocumentCount()

    suspend fun catalogAuthors() = withContext(Dispatchers.IO) { dao.catalogAuthors() }

    suspend fun findCatalog(query: String, author: String = "", collection: String = "",
        format: PageFormat? = null, limit: Int, offset: Int): List<CatalogEntry> = withContext(Dispatchers.IO) {
        val keyword = chinese.fold(query).take(120)
        if (keyword.isBlank() && author.isEmpty() && collection.isEmpty() && format == null) return@withContext emptyList()
        dao.findCatalog(keyword, author, collection, format?.name.orEmpty(), limit, offset)
    }

    suspend fun findDirectories(query: String, limit: Int, offset: Int) = withContext(Dispatchers.IO) {
        dao.findDirectories(chinese.fold(query).take(120), limit, offset)
    }

    suspend fun findParagraphs(query: String, author: String = "", collection: String = "",
        limit: Int = 160, offset: Int = 0): List<ParagraphMatch> = withContext(Dispatchers.IO) {
        val keyword = chinese.fold(query).take(120)
        val terms = chinese.matchQuery(keyword)
        if (terms.isBlank()) emptyList() else dao.findParagraphs(terms, keyword, author, collection, limit, offset)
    }

    suspend fun bookParent(path: String, edition: String): CatalogEntry? = withContext(Dispatchers.IO) {
        parentPath(path, edition)?.let { dao.entry(it) }
    }

    private fun parentPath(path: String, edition: String): String? {
        val parent = if (edition != path) edition else seeds.parent(path)?.parent
            ?: dao.directoryParents(path).singleOrNull()?.parent
        return parent?.takeUnless { it == LibraryDirectory.ref.path }
    }

    // Resolve on tap, even if the shelf is still showing provisional chapter metadata.
    // Never require a download of the parent just to reopen an offline chapter.
    suspend fun shelfDirectory(path: String, edition: String): String? = withContext(Dispatchers.IO) {
        if (path == edition && dao.savedFormats(listOf(path)).firstOrNull()?.format == PageFormat.DIRECTORY.name) {
            return@withContext path
        }
        val candidate = parentPath(path, edition) ?: return@withContext null
        val entry = dao.entry(candidate)
        if (entry?.category in setOf("作者", "专题", "词典") || path == edition && entry?.category == "全集") {
            return@withContext null
        }
        val saved = dao.page(candidate)
        if (saved != null && files.exists(PageFormat.valueOf(saved.format), saved.digest)) {
            if (saved.format != PageFormat.DIRECTORY.name) return@withContext null
            // A direct link can also point to an article listed on a general collection page.
            if (path == edition && decode(saved.metadata).chapters.none { it.ref.path == path }) return@withContext null
            return@withContext candidate
        }
        candidate.takeIf { seeds.children(it).isNotEmpty() ||
            (path != edition && entry?.kind == "directory" && mirrors.online()) }
    }

    internal suspend fun lastChapter(directory: OpenPage, saved: ReadingPosition): Chapter? = withContext(Dispatchers.IO) {
        if (directory.chapters.any { it.ref.path == saved.path }) {
            directory.chapters.chapterAt(saved) {
                val page = dao.page(saved.path) ?: return@chapterAt null
                if (page.format != PageFormat.ARTICLE.name && page.format != PageFormat.DIRECTORY.name) return@chapterAt null
                try {
                    files.body(page.digest).readText()
                } catch (_: java.io.IOException) {
                    null
                }
            }
        } else if (saved.path != directory.ref.path) {
            directory.chapters.singleOrNull { it.ref.path == saved.edition }
                ?: directory.chapters.containingVolume(saved.path, dao::directoryParents)
        } else null
    }

    // History and bookmarks retain the edition but not the navigation stack.
    // Recover the original order without fetching a directory on every resume.
    suspend fun resumeChapters(path: String, edition: String): List<Chapter> = withContext(Dispatchers.IO) {
        if (path == edition || edition == LibraryDirectory.ref.path) return@withContext emptyList()
        fun containing(directory: String): List<Chapter>? {
            val stored = dao.page(directory)?.takeIf { it.format == PageFormat.DIRECTORY.name }
            val chapters = stored?.let { decode(it.metadata).chapters } ?: seeds.children(directory)
            return chapters.takeIf { entries -> entries.any { it.ref.path == path } }
                ?.map { it.copy(title = it.title.chapterTitle()) }
        }
        containing(edition)?.let { return@withContext it }
        // Multi-volume editions can have a separate chapter list for each volume.
        val volume = dao.directoryParents(path).singleOrNull { link ->
            link.parent != edition && link.parent != LibraryDirectory.ref.path &&
                dao.directoryParents(link.parent).any { it.parent == edition }
        }
        volume?.let { containing(it.parent) }.orEmpty()
    }

    suspend fun entry(path: String) = withContext(Dispatchers.IO) {
        dao.entry(path)?.takeUnless { it.title.isNavigationLabel() }
    }

    suspend fun refreshCatalog(progress: (ArchiveProgress) -> Unit = {}): Int =
        open(ArchiveRef("/chinese/"), force = true, progress = progress).chapters.size

    suspend fun expandCatalog(progress: (ArchiveProgress) -> Unit): Int = withContext(Dispatchers.IO) {
        val root = open(LibraryDirectory.ref, force = true, progress = progress)
        val queue = ArrayDeque(root.chapters.map { it.ref.path })
        val visited = mutableSetOf(LibraryDirectory.ref.path)
        val batch = 16
        var expanded = 0
        var attempts = 0
        // Follow already recorded branches too, so the next sync continues beyond the first batch.
        withTimeoutOrNull(35_000) {
            while (queue.isNotEmpty() && attempts < batch && visited.size < 8_000) {
                val path = queue.removeFirst()
                if (!visited.add(path)) continue
                val children = dao.directoryChildren(path)
                if (children.isNotEmpty()) {
                    queue.addAll(children)
                    val bundled = seeds.children(path).mapTo(mutableSetOf()) { it.ref.path }
                    if (children.any { it !in bundled }) continue
                }
                if (dao.lastFetched(path) != null || !ArchiveMarkup.supportedPath(path)) continue
                val entry = dao.entry(path)
                if (entry?.kind != "directory" || PageFormat.fromPath(path) in setOf(PageFormat.PDF, PageFormat.EPUB)) continue
                delay(250)
                attempts++
                progress(ArchiveProgress(ArchiveStage.CATALOG, attempts.toLong(), batch.toLong()))
                try {
                    val page = open(ArchiveRef(path))
                    if (page.format == PageFormat.DIRECTORY && page.digest.isNotEmpty()) {
                        expanded++
                        queue.addAll(page.chapters.map { it.ref.path })
                    }
                } catch (problem: ArchiveProblem) {
                    if (problem.issue in setOf(ConnectionIssue.OFFLINE, ConnectionIssue.LIMITED, ConnectionIssue.NO_SPACE)) break
                }
            }
        }
        expanded
    }

    suspend fun refreshUpdates(): Int = withContext(Dispatchers.IO) {
        val entries = withTimeout(16_000) {
            fromSources("/chinese/feed.xml", shortRequest = true) { source ->
                val reply = http.get(source, "/chinese/feed.xml", 900 * 1024)
                parseRss(reply.bytes, source)
            }
        }
        dao.putUpdates(entries)
        settings.lastUpdate(Instant.now().toString())
        entries.size
    }

    suspend fun storageUsage(): ArchiveStorage = withContext(Dispatchers.IO) {
        files.usage(dao.offlinePages().flatMapTo(mutableSetOf(), ::resources))
    }

    internal suspend fun downloadedFiles(items: List<DownloadItem>): Set<File> =
        withContext(Dispatchers.IO) {
            items.mapNotNull { item -> dao.page(item.path)?.takeIf { it.digest == item.digest } }
                .flatMapTo(mutableSetOf(), ::resources)
        }

    suspend fun trimCache(clear: Boolean = false, releasedPaths: Set<String> = emptySet()): Long = withContext(Dispatchers.IO) {
        cacheTrim.withLock {
            val startedAt = System.currentTimeMillis()
            val (saved, protectedPaths) = database.withTransaction {
                dao.pages() to (dao.cacheProtectedPaths().toSet() + openPages.keys)
            }
            val filesByPath = saved.associate { it.path to resources(it) }
            val protectedFiles = protectedPaths.flatMapTo(mutableSetOf()) { filesByPath[it].orEmpty() }
            val removable = saved.filterNot { it.path in protectedPaths }
            val budget = CacheBudget(removable.map { filesByPath.getValue(it.path) }, protectedFiles)
            val retired = mutableSetOf<File>()
            val cap = 128L * 1024 * 1024
            for (page in removable) {
                val requested = clear || page.path in releasedPaths
                if (!requested && budget.bytes <= cap) continue
                if (evictPage(page, requested)) {
                    val removed = filesByPath.getValue(page.path)
                    budget.remove(removed)
                    retired += removed
                }
            }
            // Recheck references before deleting files shared by multiple pages.
            database.withTransaction {
                val kept = dao.pages().flatMapTo(mutableSetOf(), ::resources)
                onlineFiles.values.forEach(kept::addAll)
                files.sweep(kept, retired, startedAt)
            }
        }
    }

    private suspend fun evictPage(page: SavedPage, requested: Boolean): Boolean {
        val key = (page.path.hashCode() and Int.MAX_VALUE) % pages.size
        return pages[key].withLock {
            database.withTransaction {
                val current = dao.page(page.path) ?: return@withTransaction false
                if (current.digest != page.digest || current.metadata != page.metadata ||
                    !requested && current.accessedAt != page.accessedAt || dao.isCacheProtected(page.path) ||
                    page.path in openPages.keys) {
                    return@withTransaction false
                }
                dao.removePage(page.path, page.digest)
                dao.removeParagraphs(page.path)
                true
            }
        }
    }

    private fun resources(page: SavedPage): Set<File> =
        files.resources(PageFormat.valueOf(page.format), page.digest, decode(page.metadata))

    private fun fromLocal(ref: ArchiveRef, saved: SavedPage): OpenPage? {
        val storedFormat = PageFormat.valueOf(saved.format)
        if (!files.exists(storedFormat, saved.digest)) {
            val affected = dao.relatedTasks(saved.path, saved.digest)
            dao.invalidateItems(saved.path, saved.digest, "文件缺失，点按重试")
            affected.mapNotNull(dao::task).forEach { task ->
                dao.putTask(task.copy(state = "PARTIAL", count = dao.items(task.id).count { it.digest.isNotBlank() },
                    error = "文件缺失，点按重试"))
            }
            dao.removeParagraphs(saved.path)
            return null
        }
        val attachment = storedFormat == PageFormat.PDF || storedFormat == PageFormat.EPUB
        val file = files.document(storedFormat, saved.digest)
        val stored = decode(saved.metadata)
        val details = if (attachment) stored else ArchiveMarkup.upgradeDetails(stored, file::readText)
        val format = if (storedFormat == PageFormat.ARTICLE &&
            ArchiveMarkup.isListedDirectory(ref.path, details.chapters, seeds.isDirectory(ref.path))) PageFormat.DIRECTORY else storedFormat
        if (details !== stored || format != storedFormat) {
            if (format == PageFormat.DIRECTORY) recordDirectoryLinks(ref.path, saved.title, details.chapters)
            dao.putPage(saved.copy(format = format.name, metadata = json.encodeToString(details)))
        }
        return OpenPage(ref, saved.title, format, details, saved.origin, saved.digest, file,
            dao.isPinned(saved.path, saved.digest))
    }

    private fun seedPage(ref: ArchiveRef): OpenPage? {
        val children = seeds.children(ref.path)
        if (children.isEmpty()) return null
        return OpenPage(ref, seeds.title(ref.path) ?: "中文马克思主义文库", PageFormat.DIRECTORY,
            PageDetails(chapters = children))
    }

    private suspend fun fetchHtml(
        ref: ArchiveRef, source: Source, old: SavedPage?, network: Network?, onlinePreview: Boolean,
        progress: (ArchiveProgress) -> Unit
    ): OpenPage {
        val previous = old?.takeIf { it.origin == source.id && files.exists(PageFormat.valueOf(it.format), it.digest) }
        val reply = http.get(source, ref.path, 7 * 1024 * 1024, previous?.tag, previous?.modified, network)
        if (reply.unchanged) return previous?.let { fromLocal(ref, it) }
            ?: throw ArchiveProblem(ConnectionIssue.WRONG_CONTENT)
        progress(ArchiveProgress(ArchiveStage.PARSE))
        val parsed = ArchiveMarkup.parse(ref, source, reply, seeds.isDirectory(ref.path))
        val entry = dao.entry(ref.path)
        val expected = entry?.takeIf { it.kind == "document" }?.title?.let(chinese::fold)
        val actual = chinese.fold(parsed.title)
        if (source != MainSource && expected != null && expected.length >= 5 && actual.length >= 5 &&
            !actual.contains(expected) && !expected.contains(actual) && !actual.contains(expected.take(5))) {
            throw ArchiveProblem(ConnectionIssue.WRONG_CONTENT)
        }
        progress(ArchiveProgress(ArchiveStage.SAVE))
        val metadata = json.encodeToString(parsed.details)
        if (metadata.toByteArray(Charsets.UTF_8).size > 1024 * 1024) throw ArchiveProblem(ConnectionIssue.TOO_LARGE)
        val digest = files.putBody(parsed.html)
        val file = files.body(digest)
        val page = OpenPage(ref, parsed.title, parsed.format, parsed.details, source.id, digest, file, onlinePreview = onlinePreview)
        if (onlinePreview) return keepPreview(page)
        val now = System.currentTimeMillis()
        val row = SavedPage(ref.path, parsed.title, parsed.format.name, digest, metadata,
            source.id, reply.tag, reply.modified, now, now, file.length())
        database.withTransaction {
            dao.putPage(row)
            val ancestry = parsed.parents.zipWithNext { parent, child ->
                DirectoryLink(child.ref.path, parent.ref.path, parent.title)
            } + listOfNotNull(parsed.parents.lastOrNull()?.let { parent ->
                DirectoryLink(ref.path, parent.ref.path, parent.title)
            })
            if (ancestry.isNotEmpty()) dao.putDirectoryLinks(ancestry)
            if (parsed.format == PageFormat.DIRECTORY) {
                recordDirectoryLinks(ref.path, entry?.title ?: parsed.title, parsed.details.chapters)
            }
            if (parsed.details.chapters.isNotEmpty()) saveLinks(ref, parsed, entry)
        }
        requestCacheTrim()
        return page
    }

    private fun recordDirectoryLinks(path: String, title: String, chapters: List<Chapter>) {
        val links = chapters.map { it.ref.path }.distinct()
            .filter { it != path && it != LibraryDirectory.ref.path }
            .map { DirectoryLink(it, path, title) }
        if (links.isNotEmpty()) dao.putDirectoryLinks(links)
    }

    private fun saveLinks(ref: ArchiveRef, page: ParsedPage, parent: CatalogEntry?) {
        val author = parent?.takeIf { it.category == "作者" && !it.title.isSiteInformation() }?.title ?: parent?.author.orEmpty()
        val links = page.details.chapters.mapIndexed { order, chapter ->
            val current = dao.entry(chapter.ref.path)
            if (current?.key == chapter.ref.key && !current.title.isNavigationLabel()) {
                if (author.isEmpty() || current.author.isNotEmpty()) return@mapIndexed current
                return@mapIndexed current.copy(author = author, searchable = chinese.fold("${current.title} $author ${current.category}"))
            }
            val category = if (ref.path == "/chinese/") classify(chapter) else "作品"
            val path = chapter.ref.path.substringBefore('?')
            val kind = if (ArchiveMarkup.externalFormat(path) == null &&
                (ref.path == "/chinese/" || path.endsWith('/') || path.substringAfterLast('/').startsWith("index"))) {
                "directory"
            } else "document"
            CatalogEntry(chapter.ref.key, chapter.ref.path, chapter.ref.anchor, chapter.title, author, category, kind,
                order, chinese.fold("${chapter.title} $author $category"), chinese.fold(chapter.title))
        }
        dao.putCatalog(links)
    }

    private fun classify(chapter: Chapter): String {
        seeds.category(chapter.ref.path)?.let { return it }
        return when {
            chapter.title.isSiteInformation() -> "专题"
            chapter.title.contains("词典") -> "词典"
            chapter.title.contains("全集") || chapter.title.contains("文集") -> "全集"
            chapter.title.contains("国际") || chapter.ref.path.contains("/update/") ||
                chapter.title.length > 9 -> "专题"
            else -> "作者"
        }
    }

    private suspend fun fetchAttachment(
        ref: ArchiveRef, source: Source, format: PageFormat, network: Network?, onlinePreview: Boolean,
        progress: (ArchiveProgress) -> Unit
    ): OpenPage {
        val title = dao.entry(ref.path)?.title ?: ref.path.substringBefore('?').substringAfterLast('/')
        val attachment = files.fetchAttachment(http, source, ref.path, format, network, progress)
        progress(ArchiveProgress(ArchiveStage.SAVE))
        val now = System.currentTimeMillis()
        val details = PageDetails()
        val page = OpenPage(ref, title, format, details, source.id, attachment.digest, attachment.file, onlinePreview = onlinePreview)
        if (onlinePreview) return keepPreview(page)
        val row = SavedPage(ref.path, title, format.name, attachment.digest, json.encodeToString(details), source.id,
            attachment.tag, attachment.modified, now, now, attachment.file.length())
        dao.putPage(row)
        requestCacheTrim()
        return page
    }

    // A mirror comparison keeps the downloaded revision and its index available offline.
    private fun keepPreview(page: OpenPage): OpenPage {
        openPages.computeIfPresent(page.ref.path) { path, count ->
            onlineFiles[path] = files.resources(page.format, page.digest, page.details)
            count
        }
        requestCacheTrim()
        return page
    }

    internal fun missingIllustrations(page: OpenPage) = page.details.illustrations.filter {
        it.key != page.details.cover?.key && !files.image(it.key, it.extension).isFile
    }

    internal suspend fun saveIllustrations(page: OpenPage, network: Network?) {
        val source = mirrors.all().find { it.id == page.source } ?: MainSource
        coroutineScope {
            missingIllustrations(page).map { illustration ->
                async {
                    try {
                        fetchImage(source, illustration, network)
                    } catch (problem: ArchiveProblem) {
                        if (problem.issue == ConnectionIssue.NO_SPACE) throw problem
                    }
                }
            }.awaitAll()
        }
        coverFile(page, network)
    }

    private suspend fun fetchImage(source: Source, illustration: Illustration, network: Network?) = imageSlots.withPermit {
        if (files.image(illustration.key, illustration.extension).isFile) return@withPermit
        val reply = http.get(source, illustration.path, 15 * 1024 * 1024, network = network)
        files.putImage(illustration, reply.bytes)
        requestCacheTrim()
    }

    private suspend fun <T : Any> fromSources(
        path: String, shortRequest: Boolean = false, selectedSource: String? = null, load: suspend (Source) -> T
    ): T {
        val candidates = mirrors.candidates(path, selectedSource).let { if (shortRequest) it.take(4) else it }
        val deadline = System.nanoTime() + 15_000_000_000L
        var firstFailure: ArchiveProblem? = null
        for ((index, source) in candidates.withIndex()) {
            try {
                if (!shortRequest) return load(source)
                val remaining = (deadline - System.nanoTime()) / 1_000_000L
                if (remaining <= 0) break
                val timeout = mirrorReadTimeout(remaining, candidates.lastIndex - index)
                return withTimeoutOrNull(timeout) { load(source) }
                    ?: throw ArchiveProblem(ConnectionIssue.TIMEOUT)
            } catch (problem: ArchiveProblem) {
                if (firstFailure == null) firstFailure = problem
                mirrors.record(source, path, problem)
                if (problem.issue in setOf(ConnectionIssue.LIMITED, ConnectionIssue.TOO_LARGE, ConnectionIssue.STORAGE,
                        ConnectionIssue.NO_SPACE)) throw problem
            }
        }
        throw firstFailure ?: ArchiveProblem(ConnectionIssue.TIMEOUT)
    }

    private fun decode(metadata: String): PageDetails = json.decodeFromString(metadata)

    private fun parseRss(bytes: ByteArray, source: Source): List<UpdateEntry> {
        val parser = Xml.newPullParser()
        parser.setFeature(XmlPullParser.FEATURE_PROCESS_DOCDECL, false)
        parser.setInput(ByteArrayInputStream(bytes), null)
        val entries = ArrayList<UpdateEntry>()
        var fields: MutableMap<String, String>? = null
        var rss = false
        try {
            while (parser.eventType != XmlPullParser.END_DOCUMENT) {
                when {
                    parser.eventType == XmlPullParser.START_TAG && parser.name.lowercase() in setOf("rss", "feed", "rdf") -> rss = true
                    parser.eventType == XmlPullParser.START_TAG && parser.name == "item" -> fields = mutableMapOf()
                    parser.eventType == XmlPullParser.START_TAG && fields != null &&
                        parser.name in setOf("link", "title", "guid", "pubDate") -> {
                        val name = parser.name
                        fields[name] = parser.nextText()
                    }
                    parser.eventType == XmlPullParser.END_TAG && parser.name == "item" && fields != null -> {
                        val link = fields["link"]?.let { ArchiveRef.fromUrl(it, listOf(source, MainSource)) }
                        val title = Jsoup.parse(fields["title"].orEmpty()).text().take(180)
                        if (link != null && title.isNotBlank()) {
                            val timestamp = fields["pubDate"]?.let {
                                runCatching { ZonedDateTime.parse(it, DateTimeFormatter.RFC_1123_DATE_TIME).toInstant().toEpochMilli() }.getOrNull()
                            } ?: 0L
                            entries += UpdateEntry(link.key, link.path, link.anchor, title, timestamp)
                        }
                        fields = null
                    }
                }
                if (entries.size >= 300) break
                parser.next()
            }
        } catch (_: org.xmlpull.v1.XmlPullParserException) {
            throw ArchiveProblem(ConnectionIssue.WRONG_CONTENT)
        }
        if (!rss) throw ArchiveProblem(ConnectionIssue.WRONG_CONTENT)
        return entries.distinctBy { it.key }
    }
}

// Spend unused time on the current source while leaving time to connect to the mirrors still in line.
internal fun mirrorReadTimeout(remaining: Long, later: Int): Long =
    minOf(10_000L, maxOf(remaining / (later + 1), remaining - 2_300L * later))

// Older catalogs inferred 'author' for every short link on the archive homepage.
internal fun String.isSiteInformation() = this == "我们是谁" || this == "文库志愿者须知" ||
    this == "待整理文献一览表" || this == "联系我们" || this == "关于我们"
