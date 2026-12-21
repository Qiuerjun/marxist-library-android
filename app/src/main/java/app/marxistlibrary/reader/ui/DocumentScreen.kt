package app.marxistlibrary.reader.ui

import android.Manifest
import android.os.Build
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.ui.graphics.Color
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.foundation.selection.toggleable
import androidx.compose.ui.semantics.Role
import androidx.compose.material3.MaterialTheme
import androidx.compose.animation.animateColorAsState
import androidx.compose.material3.Surface
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.ui.draw.scale
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.marxistlibrary.reader.CatalogEntry
import app.marxistlibrary.reader.DocumentRoute
import app.marxistlibrary.reader.LibraryModel
import app.marxistlibrary.reader.ReadingPosition
import app.marxistlibrary.reader.catalog.ArchiveMarkup
import app.marxistlibrary.reader.catalog.ArchiveProgress
import app.marxistlibrary.reader.catalog.ArchiveStage
import app.marxistlibrary.reader.catalog.Chapter
import app.marxistlibrary.reader.catalog.LibraryDirectory
import app.marxistlibrary.reader.catalog.OpenPage
import app.marxistlibrary.reader.catalog.PageFormat
import app.marxistlibrary.reader.reader.ArticleScreen
import app.marxistlibrary.reader.reader.AttachmentScreen
import app.marxistlibrary.reader.openWebsite
import app.marxistlibrary.reader.settings.CoverStyle
import app.marxistlibrary.reader.shareText
import app.marxistlibrary.reader.sources.ArchiveRef
import app.marxistlibrary.reader.sources.Source
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

@Composable
fun DocumentScreen(
    model: LibraryModel,
    route: DocumentRoute,
    back: () -> Unit,
    open: (DocumentRoute) -> Unit,
    replace: (DocumentRoute) -> Unit,
    openDirectory: (DocumentRoute) -> Unit,
    settings: () -> Unit,
    download: (Int) -> Unit,
    openOriginal: (String) -> Unit,
    searchCollection: (String, String) -> Unit
) {
    val context = LocalContext.current
    val external = ArchiveMarkup.externalFormat(route.path)
    if (external != null) {
        Column(Modifier.fillMaxSize()) {
            Toolbar(route.title.ifBlank { "原始附件" }, back)
            Column(Modifier.verticalScroll(rememberScrollState())) {
                MessagePanel("$external 附件", "可在浏览器中打开或下载原文件", "打开原文件", {
                    if (!openWebsite(context, route.ref.original)) model.notice("找不到可打开链接的浏览器")
                })
            }
        }
        return
    }
    var reload by rememberSaveable(route) { mutableIntStateOf(0) }
    var selectedSource by rememberSaveable(route) { mutableStateOf(route.sourceOverride) }
    var sourcePicker by rememberSaveable(route) { mutableStateOf(false) }
    val sources by model.mirrors.sources.collectAsStateWithLifecycle(initialValue = emptyList())
    val prefs by model.preferences.collectAsStateWithLifecycle()
    var page by remember(route) {
        mutableStateOf(if (route.textOnly || route.anchor.isNotBlank()) null else model.archive.seedPreview(route.ref))
    }
    var entry by remember(route) { mutableStateOf<CatalogEntry?>(null) }
    var siblings by remember(route.parent, route.edition, route.path) { mutableStateOf(emptyList<Chapter>()) }
    var problem by remember(route) { mutableStateOf<String?>(null) }
    val opening = remember(route, reload, selectedSource) { MutableStateFlow<ArchiveProgress?>(ArchiveProgress(ArchiveStage.CACHE)) }
    val progress by opening.collectAsStateWithLifecycle()
    val title = page?.title ?: route.title.ifBlank { "文献" }
    val favoriteAnchor by remember(model, route.path) { model.library.favoriteAnchor(route.path) }
        .collectAsStateWithLifecycle(initialValue = null)
    val favorite = favoriteAnchor != null
    var notificationAsked by rememberSaveable { mutableStateOf(false) }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { }

    DisposableEffect(model, route.path) {
        val release = model.archive.keepOpen(route.path)
        onDispose(release)
    }
    LaunchedEffect(route, reload, selectedSource) {
        problem = null
        try {
            entry = model.archive.entry(route.path)
            page = model.archive.open(route.ref, force = reload > 0, selectedSource = selectedSource, progress = { opening.value = it })
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (error: Exception) {
            problem = error.message ?: "这个页面暂时无法打开"
            if (page != null && selectedSource != null) model.notice(problem.orEmpty())
        } finally {
            opening.value = null
        }
    }
    LaunchedEffect(route.parent, route.edition, route.path) {
        siblings = try {
            if (route.parent.isNotEmpty()) model.archive.open(ArchiveRef(route.parent)).chapters
            else model.archive.resumeChapters(route.path, route.edition)
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (_: Exception) {
            emptyList()
        }
    }

    fun addDownloads(current: OpenPage?, chapters: List<Chapter> = emptyList(), recursive: Boolean = false) {
        if (current?.details?.downloadsAllowed == false) {
            model.notice("站方对此文献设置了下载限制")
            return
        }
        if (!notificationAsked && Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != android.content.pm.PackageManager.PERMISSION_GRANTED) {
            notificationAsked = true
            permission.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
        model.action {
            val id = model.downloads.add(ArchiveRef(route.path), current?.title ?: entry?.title ?: route.title.ifBlank {
                route.path.substringBefore('?').substringAfterLast('/')
            }, chapters, recursive)
            download(id)
        }
    }

    fun toggleFavorite(current: OpenPage) {
        val anchor = favoriteAnchor.orEmpty()
        model.action {
            model.library.favorite(ArchiveRef(route.path, anchor), entry?.title ?: current.title,
                entry?.author.orEmpty(), !favorite)
            model.notice(if (favorite) "已取消收藏" else "已收藏")
        }
    }

    fun sibling(chapter: Chapter, edition: String = route.edition) {
        if (ArchiveMarkup.externalFormat(chapter.ref.path) != null) {
            model.action {
                val address = model.archive.originalAddress(chapter.ref, page?.source.orEmpty())
                if (!openWebsite(context, address)) model.notice("找不到可打开链接的浏览器")
            }
            return
        }
        replace(route.copy(path = chapter.ref.path, anchor = chapter.ref.anchor, title = chapter.title, edition = edition,
            parent = if (edition == route.edition) route.parent else edition,
            quote = "", offset = 0, digest = "", textOnly = false))
    }

    suspend fun openLink(ref: ArchiveRef) {
        if (ref.path == route.path) {
            open(DocumentRoute(ref.path, ref.anchor, route.edition))
            return
        }
        // Only a verified chapter list makes a link a chapter change. References to
        // other works must keep their own history and a way back to the citing text.
        val book = if (route.edition != route.path) route.edition
            else model.archive.shelfDirectory(route.path, route.edition)
        if (book != null && book != route.path) {
            val contents = if (siblings.isNotEmpty() && (route.edition != route.path || route.parent == book))
                siblings else model.archive.resumeChapters(route.path, book)
            val chapter = contents.linkedChapter(route.path, ref)
            if (chapter != null) {
                sibling(chapter, book)
                return
            }
        }
        open(DocumentRoute(ref.path, ref.anchor))
    }

    val current = page
    val pickSource = { sourcePicker = true }
    val origin = sources.find { it.id == current?.source }?.title ?: current?.source.orEmpty()
    fun returnToLocal() {
        selectedSource = null
        reload = 0
    }
    if (sourcePicker) DocumentSources(
        sources, origin, current?.downloaded == true || current?.onlinePreview == true, problem,
        dismiss = { sourcePicker = false }, local = {
            sourcePicker = false
            returnToLocal()
        }, choose = { id ->
            sourcePicker = false
            selectedSource = id
            reload++
        }, preferred = prefs.fixedSource
    )
    if (current != null && selectedSource != null && progress != null) {
        AlertDialog(onDismissRequest = ::returnToLocal, title = { Text("正在从所选来源获取") },
            text = { progress?.let { ArchiveLoadingPanel(it) } },
            confirmButton = { TextButton(onClick = ::returnToLocal) { Text("取消") } })
    }
    val openOriginalPage: () -> Unit = {
        model.action {
            openOriginal(model.archive.originalAddress(current?.ref ?: route.ref, current?.source.orEmpty()))
        }
    }
    if (current == null) {
        Column(Modifier.fillMaxSize()) {
            Toolbar(title, back)
            Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState())) {
                val stage = progress
                if (stage != null) {
                    ArchiveLoadingPanel(stage)
                    if (selectedSource == null && PageFormat.fromPath(route.path) in setOf(PageFormat.PDF, PageFormat.EPUB)) {
                        TextButton(onClick = { addDownloads(null) }, Modifier.align(Alignment.CenterHorizontally)) {
                            Text("转入后台下载")
                        }
                    }
                } else {
                    MessagePanel("暂时无法打开", problem.orEmpty(), "重试", { reload++ }, "打开原网页",
                        openOriginalPage)
                    TextButton(onClick = settings, modifier = Modifier.align(Alignment.CenterHorizontally)) { Text("检查或切换镜像") }
                    TextButton(onClick = pickSource, modifier = Modifier.align(Alignment.CenterHorizontally)) { Text("从其他来源获取") }
                }
            }
        }
        return
    }

    when {
        current.format == PageFormat.PDF || current.format == PageFormat.EPUB ->
            AttachmentScreen(model, current, route, back, { addDownloads(current) }, { toggleFavorite(current) }, favorite,
                openOriginalPage, pickSource)
        current.format == PageFormat.ARTICLE || (route.textOnly || route.anchor.isNotBlank()) && current.file != null ->
            ArticleScreen(model, current, route, siblings, back, { sibling(it) }, ::openLink, { addDownloads(current) },
                { toggleFavorite(current) }, favorite, openOriginalPage, pickSource,
                retry = { page = null; reload++ })
        else -> {
            val independent = entry?.category == "作者" || route.path == "/chinese/" || entry?.category == "专题"
            val positions = remember(route, current, independent) {
                model.library.directoryPosition(buildSet {
                    add(route.edition)
                    add(route.path)
                    route.resumeEdition?.let { add(it) }
                    if (!independent) current.chapters.forEach { add(it.ref.path) }
                }).map { saved ->
                    if (saved == null) return@map null
                    val chapter = model.archive.lastChapter(current, saved)
                    // A volume can share its edition key with the other volumes.
                    if (chapter == null && saved.path != route.path && route.path != route.edition &&
                        current.chapters.none { it.ref.path == saved.path }) return@map null
                    DirectoryResume(saved, chapter)
                }
            }
            val resume by key(positions) { positions.collectAsStateWithLifecycle(initialValue = null) }
            val trail by produceState(
                if (route.path == LibraryDirectory.ref.path) emptyList() else listOf(LibraryDirectory), route, current.digest
            ) {
                value = model.archive.directoryTrail(route.path, route.ancestors + route.parent)
            }
            val ancestorPaths = trail.map { it.ref.path }
            fun childRoute(chapter: Chapter) = DocumentRoute(
                chapter.ref.path, chapter.ref.anchor, if (independent) chapter.ref.path else route.edition,
                current.ref.path, chapter.title, ancestors = ancestorPaths
            )
            DirectoryPage(
                model = model, page = current, title = entry?.title ?: current.title, author = entry?.author.orEmpty(), origin = origin,
                authorPage = entry?.category == "作者", back = back, favorite = favorite, toggleFavorite = { toggleFavorite(current) },
                refresh = pickSource, progress = progress, problem = problem,
                trail = trail, resume = resume,
                openAncestor = { index ->
                    val step = trail[index]
                    openDirectory(DocumentRoute(step.ref.path, title = step.title, parent = ancestorPaths.getOrNull(index - 1).orEmpty(),
                        ancestors = ancestorPaths.take((index - 1).coerceAtLeast(0))))
                },
                openChapter = { chapter ->
                    if (ArchiveMarkup.externalFormat(chapter.ref.path) != null) {
                        model.action {
                            val address = model.archive.originalAddress(chapter.ref, current.source)
                            if (!openWebsite(context, address)) model.notice("找不到可打开链接的浏览器")
                        }
                    } else open(childRoute(chapter))
                },
                openLatest = {
                    model.action {
                        val target = resume ?: positions.first()
                        if (target != null) {
                            val saved = target.position
                            val reader = saved.readerRoute(current, ancestorPaths)
                            // Resume a formerly standalone chapter at its exact paragraph,
                            // but save further page turns under the book opened here.
                            if (!independent && target.chapter?.ref?.path == saved.path) {
                                open(reader.copy(title = target.chapter.title,
                                    edition = if (saved.edition == saved.path) route.edition else saved.edition))
                            } else open(reader)
                        } else {
                            current.chapters.firstOrNull { ArchiveMarkup.supportedPath(it.ref.path) }?.let {
                                open(childRoute(it))
                            }
                        }
                    }
                },
                readPage = { open(route.copy(textOnly = true, sourceOverride = current.source.takeIf { current.onlinePreview })) },
                download = { selection -> addDownloads(current, selection, recursive = true) },
                openOriginal = openOriginalPage,
                search = { searchCollection(current.ref.path, current.title) }
            )
        }
    }
}

private data class DirectoryResume(val position: ReadingPosition, val chapter: Chapter?)

internal fun List<Chapter>.linkedChapter(from: String, target: ArchiveRef): Chapter? {
    if (none { it.ref.path == from } || from == target.path) return null
    val entries = filter { it.ref.path == target.path }
    if (entries.isEmpty()) return null
    val chapter = entries.firstOrNull { it.ref == target } ?: entries.singleOrNull()
    // Keep the exact link even if the paragraph itself isn't listed.
    return Chapter(target, chapter?.title.orEmpty())
}

internal fun ReadingPosition.readerRoute(directory: OpenPage, ancestors: List<String>): DocumentRoute {
    // Multi-volume works may resume inside a different directory. Let the reader recover
    // the actual sibling list in that case, rather than treating volumes as chapters.
    val samePage = path == directory.ref.path
    val direct = directory.chapters.any { it.ref.path == path }
    return DocumentRoute.from(this).copy(textOnly = samePage,
        parent = if (direct && !samePage) directory.ref.path else "", ancestors = ancestors)
}

@Composable
private fun DocumentSources(
    sources: List<Source>, origin: String, hasLocal: Boolean, problem: String?,
    dismiss: () -> Unit, local: () -> Unit, choose: (String) -> Unit, preferred: String
) {
    AlertDialog(onDismissRequest = dismiss, title = { Text("内容来源") }, text = {
        LazyColumn(Modifier.fillMaxWidth().heightIn(max = 390.dp)) {
            item {
                Text(if (origin.isBlank()) "当前页面来自本机目录" else "当前副本来自$origin")
                problem?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            }
            if (hasLocal) item { EntryRow("使用离线副本", icon = Glyph.BOOK, onClick = local) }
            item { EntryRow("自动选源并重新获取", icon = Glyph.REFRESH) { choose("") } }
            items(sources, key = { it.id }) { source ->
                EntryRow(source.title, if (source.id == preferred) "设置中选用的镜像" else "", Glyph.LINK) { choose(source.id) }
            }
        }
    }, confirmButton = { TextButton(onClick = dismiss) { Text("关闭") } })
}

// Downloads.add treats an empty chapter list as the whole book. A refreshed directory may
// have dropped every selected chapter, so that case must never reach the download action.
internal fun selectedChapters(downloadable: List<Chapter>, selected: Set<String>): List<Chapter>? =
    downloadable.filter { it.ref.key in selected }.ifEmpty { null }

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun DirectoryPage(
    model: LibraryModel, page: OpenPage, title: String, author: String, origin: String, authorPage: Boolean, back: () -> Unit, favorite: Boolean, toggleFavorite: () -> Unit,
    refresh: () -> Unit, progress: ArchiveProgress?, problem: String?, trail: List<Chapter>, resume: DirectoryResume?,
    openAncestor: (Int) -> Unit,
    openChapter: (Chapter) -> Unit,
    openLatest: () -> Unit, readPage: () -> Unit, download: (List<Chapter>) -> Unit, openOriginal: () -> Unit, search: () -> Unit
) {
    val context = LocalContext.current
    val preferences by model.preferences.collectAsStateWithLifecycle()
    val cover = if (preferences.coverStyle == CoverStyle.SOURCE_IMAGE) sourceCover(model, page.ref.path, page)?.image else null
    var selectionMode by rememberSaveable { mutableStateOf(false) }
    var selected by rememberSaveable { mutableStateOf(emptySet<String>()) }
    var filter by rememberSaveable { mutableStateOf("") }
    val shown = remember(page.chapters, filter) {
        val term = filter.trim()
        if (term.isEmpty()) page.chapters else page.chapters.filter { it.title.contains(term, ignoreCase = true) }
    }
    val downloadable = remember(page.chapters) { page.chapters.filter { ArchiveMarkup.supportedPath(it.ref.path) } }
    val latest = resume?.position
    val lastChapter = resume?.chapter
    var more by remember { mutableStateOf(false) }
    fun endSelection() {
        selected = emptySet()
        selectionMode = false
    }
    BackHandler(selectionMode) { endSelection() }
    val chosen = if (selectionMode && page.details.downloadsAllowed) selectedChapters(downloadable, selected) else null
    val haptic = LocalHapticFeedback.current
    val motion = LocalMotion.current
    val details: @Composable () -> Unit = {
        Column(verticalArrangement = Arrangement.spacedBy(9.dp)) {
            if (trail.isNotEmpty()) DirectoryBreadcrumbs(trail, title, openAncestor)
            Surface(Modifier.fillMaxWidth(), color = Color.Transparent) {
                Row(Modifier.padding(horizontal = 4.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                    if (authorPage && cover == null) AuthorMedallion(page.ref.path, title, 72.dp, shared = true)
                    else BookCover(title, 86.dp, 118.dp, Modifier.sharedCover(page.ref.path), author = author, cover = cover)
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                        Text(title, style = MaterialTheme.typography.headlineMedium)
                        if (author.isNotBlank() && author != title) Text(author, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Text(if (page.digest.isBlank()) "本机目录，共 ${page.chapters.size} 个条目" else "${page.chapters.size} 个条目",
                            style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        if (origin.isNotBlank()) Text(origin, style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
            if (!selectionMode) FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                if (downloadable.isNotEmpty() || latest != null) Button(onClick = openLatest) {
                    Text(if (latest != null) "续读" else "阅读")
                }
                val size by animateFloatAsState(if (favorite && motion.moves) 1.16f else 1f, tween(motion.duration(170)))
                val tint by animateColorAsState(if (favorite) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant, tween(motion.duration(160)))
                TextButton(onClick = { haptic.performHapticFeedback(HapticFeedbackType.LongPress); toggleFavorite() }) {
                    Box(Modifier.scale(size)) { GlyphIcon(if (favorite) Glyph.SAVED else Glyph.MARK, size = 18.dp, color = tint) }
                    Text(if (favorite) "取消收藏" else "收藏", Modifier.padding(start = 5.dp))
                }
                Box {
                    TextButton(onClick = { more = true }) {
                        GlyphIcon(Glyph.MORE, size = 18.dp, color = MaterialTheme.colorScheme.primary)
                        Text("下载与更多", Modifier.padding(start = 5.dp))
                    }
                    DropdownMenu(more, { more = false }) {
                        DropdownMenuItem(text = { Text("下载全部") }, enabled = page.details.downloadsAllowed,
                            onClick = { more = false; download(emptyList()) })
                        DropdownMenuItem(text = { Text("导出与分享") }, enabled = page.details.downloadsAllowed,
                            onClick = { more = false; model.exports.open(page.ref.path, page) })
                        DropdownMenuItem(text = { Text("选择章节") },
                            enabled = page.details.downloadsAllowed && downloadable.isNotEmpty(),
                            onClick = { more = false; selectionMode = true })
                        if (page.file != null) DropdownMenuItem(text = { Text("阅读本页") },
                            onClick = { more = false; readPage() })
                        DropdownMenuItem(text = { Text("原网页") }, onClick = { more = false; openOriginal() })
                    }
                }
            }
            if (progress != null) ArchiveLoadingPanel(progress)
            if (problem != null) Text(problem, color = MaterialTheme.colorScheme.error)
        }
    }
    val directoryFilter: @Composable () -> Unit = {
        if (selectionMode) SectionTitle("选择章节", "结束选择", ::endSelection)
        else SectionTitle("目录", "在此目录搜索", search)
        if (page.chapters.size >= 8) OutlinedTextField(
            filter, { filter = it }, modifier = Modifier.fillMaxWidth().horizontalControl(), singleLine = true,
            placeholder = { Text("筛选此目录") },
            leadingIcon = { GlyphIcon(Glyph.FIND, color = MaterialTheme.colorScheme.onSurfaceVariant) },
            trailingIcon = { if (filter.isNotEmpty()) IconAction(Glyph.CLOSE, "清空筛选") { filter = "" } },
            shape = RoundedCornerShape(28.dp), colors = OutlinedTextFieldDefaults.colors(
                unfocusedContainerColor = MaterialTheme.colorScheme.surfaceVariant,
                focusedContainerColor = MaterialTheme.colorScheme.surface, unfocusedBorderColor = Color.Transparent)
        )
    }

    Column(Modifier.fillMaxSize().swipeBack(!selectionMode)) {
        Toolbar(if (selectionMode) "已选 ${chosen?.size ?: 0} 项" else title, if (selectionMode) ::endSelection else back) {
            if (selectionMode) {
                val compact = with(LocalDensity.current) {
                    LocalWindowInfo.current.containerSize.width.toDp() < 360.dp || fontScale > 1.15f
                }
                TextButton(onClick = { chosen?.let { model.exports.open(page.ref.path, page, it) } }, enabled = chosen != null) {
                    Text(if (compact) "导出" else "导出所选")
                }
                TextButton(onClick = { chosen?.let(download) }, enabled = chosen != null) {
                    Text(if (compact) "下载" else "下载所选")
                }
            } else {
                IconAction(Glyph.REFRESH, "内容来源与刷新", enabled = progress == null, action = refresh)
                IconAction(Glyph.LINK, "分享原文") { shareText(context, page.ref.original, "分享文献") }
            }
        }
        BoxWithConstraints(Modifier.weight(1f)) {
            val wide = maxWidth >= 840.dp
            Row(Modifier.fillMaxSize(), horizontalArrangement = Arrangement.spacedBy(20.dp)) {
                if (wide) {
                    LazyColumn(Modifier.width(335.dp), contentPadding = PaddingValues(20.dp)) { item { details() } }
                }
                LazyColumn(Modifier.weight(1f), contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(1.dp)) {
                    if (!wide) item("details") { details() }
                    item("filter") { directoryFilter() }
                    if (!selectionMode && filter.isBlank() && latest != null && lastChapter == null) {
                        item("resume") {
                            val detail = listOf("上次读到这里", latest.quote).filter(String::isNotBlank).joinToString("\n")
                            EntryRow(latest.title.ifBlank { title }, detail, Glyph.CLOCK, current = true, onClick = openLatest)
                        }
                    }
                    items(shown, key = { it.ref.key }) { chapter ->
                        Column(if (motion.moves) Modifier.animateItem() else Modifier) {
                            val format = ArchiveMarkup.externalFormat(chapter.ref.path)
                            if (format != null) {
                                EntryRow(chapter.title, "$format，在浏览器打开", Glyph.LINK) { openChapter(chapter) }
                            } else if (selectionMode) {
                                val checked = chapter.ref.key in selected
                                Surface(color = if (checked) MaterialTheme.colorScheme.secondaryContainer else Color.Transparent,
                                    shape = MaterialTheme.shapes.small) {
                                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                        Row(Modifier.weight(1f).toggleable(checked, role = Role.Checkbox) { value ->
                                            selected = if (value) selected + chapter.ref.key else selected - chapter.ref.key
                                        }.heightIn(min = 58.dp).padding(12.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                            Checkbox(checked, onCheckedChange = null)
                                            Text(chapter.title, style = MaterialTheme.typography.titleMedium)
                                        }
                                        IconAction(Glyph.NEXT, "打开${chapter.title}") { openChapter(chapter) }
                                    }
                                }
                            } else if (chapter == lastChapter && latest != null) {
                                if (chapter.ref.path == latest.path) {
                                    EntryRow(chapter.title, "上次读到这里", Glyph.CLOCK, current = true, onClick = openLatest)
                                } else {
                                    EntryRow(chapter.title, "上次读到这里\n${latest.title}", Glyph.CLOCK, current = true) {
                                        openChapter(chapter)
                                    }
                                }
                            } else EntryRow(chapter.title) { openChapter(chapter) }
                        }
                    }
                    if (shown.isEmpty()) item {
                        Text(if (filter.isBlank()) "站方未提供可识别的子目录" else "目录中没有匹配项")
                    }
                }
            }
        }
    }
}

@Composable
private fun DirectoryBreadcrumbs(trail: List<Chapter>, title: String, openAncestor: (Int) -> Unit) {
    Row(Modifier.fillMaxWidth().horizontalControl().horizontalScroll(rememberScrollState()), verticalAlignment = Alignment.CenterVertically) {
        trail.forEachIndexed { index, step ->
            TextButton(onClick = { openAncestor(index) }, contentPadding = PaddingValues(horizontal = 8.dp)) {
                Text(step.title, Modifier.widthIn(max = 180.dp), maxLines = 1, overflow = TextOverflow.Ellipsis,
                    style = MaterialTheme.typography.labelLarge)
            }
            GlyphIcon(Glyph.NEXT, size = 12.dp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Text(title, Modifier.padding(start = 8.dp).widthIn(max = 220.dp), maxLines = 1, overflow = TextOverflow.Ellipsis,
            style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}
