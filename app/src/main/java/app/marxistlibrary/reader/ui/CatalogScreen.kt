package app.marxistlibrary.reader.ui

import androidx.activity.compose.ReportDrawnWhen
import androidx.compose.foundation.background
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.ui.graphics.Color
import androidx.compose.foundation.layout.Box
import app.marxistlibrary.reader.catalog.isSiteInformation
import app.marxistlibrary.reader.catalog.isNavigationLabel
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.ui.text.style.LineBreak
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.offset
import androidx.compose.material3.TextButton
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.unit.Dp
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.layout.ContentScale
import app.marxistlibrary.reader.R
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.produceState
import androidx.compose.runtime.key
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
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
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.marxistlibrary.reader.CatalogEntry
import app.marxistlibrary.reader.catalog.ArchiveProgress
import app.marxistlibrary.reader.catalog.ArchiveStage
import app.marxistlibrary.reader.DocumentRoute
import app.marxistlibrary.reader.LibraryModel
import app.marxistlibrary.reader.ReadingPosition
import app.marxistlibrary.reader.settings.CoverStyle
import kotlinx.coroutines.flow.MutableStateFlow
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

internal fun browseEntries(catalog: List<CatalogEntry>, group: String, seeds: List<CatalogEntry>): List<CatalogEntry> {
    val category = if (group == "经典") "推荐" else group
    val entries = catalog.filter {
        val actual = if (it.category == "作者" && it.title.isSiteInformation()) "专题" else it.category
        actual == category
    }
    if (group != "作者") return entries
    val order = seeds.filter { it.category == "作者" }.associate { it.path to it.rank }
    return entries.sortedBy { order[it.path] ?: Int.MAX_VALUE }
}

internal data class RecentBooks(val positions: List<ReadingPosition>?, val featured: ResumeInfo?) {
    @Composable
    fun info(model: LibraryModel, position: ReadingPosition): ResumeInfo =
        if (featured != null && position == positions?.firstOrNull()) featured else rememberResumeInfo(model, position)
}

@Composable
internal fun CatalogScreen(
    model: LibraryModel, books: RecentBooks, open: (DocumentRoute) -> Unit, search: () -> Unit, settings: () -> Unit
) {
    val entries by model.catalog.collectAsStateWithLifecycle()
    val updates by model.updates.collectAsStateWithLifecycle()
    val history = books.positions.orEmpty()
    val preferences by model.preferences.collectAsStateWithLifecycle()
    val startup = remember(model) { model.archive.seedEntries() }
    val catalog = entries.ifEmpty { startup }
    val groups = listOf("作者", "经典", "最近", "全集", "专题", "词典")
    var group by rememberSaveable { mutableStateOf(groups.first()) }
    val synchronization = remember { MutableStateFlow<ArchiveProgress?>(null) }
    val progress by synchronization.collectAsStateWithLifecycle()
    val recent = history.firstOrNull()
    val recommendations = remember(catalog) { catalog.filter { it.category == "推荐" } }
    var pick by rememberSaveable { mutableIntStateOf(0) }
    val recommendation = recommendations.getOrNull(pick) ?: recommendations.firstOrNull()
    val shown = remember(catalog, group, startup) { browseEntries(catalog, group, startup) }
    ReportDrawnWhen { catalog.isNotEmpty() }

    fun refresh() {
        if (synchronization.value != null) return
        synchronization.value = ArchiveProgress(ArchiveStage.CACHE)
        model.action {
            try {
                val expanded = model.archive.expandCatalog { synchronization.value = it }
                model.notice("目录已同步，本次补录 $expanded 个下级目录")
                synchronization.value = ArchiveProgress(ArchiveStage.UPDATES)
                runCatching { model.archive.refreshUpdates() }
            } finally {
                synchronization.value = null
            }
        }
    }

    fun refreshUpdates() {
        if (synchronization.value != null) return
        synchronization.value = ArchiveProgress(ArchiveStage.UPDATES)
        model.action {
            try { model.notice("更新列表已同步，共 ${model.archive.refreshUpdates()} 条") }
            finally { synchronization.value = null }
        }
    }
    var direction by remember { androidx.compose.runtime.mutableIntStateOf(1) }
    val state = rememberLazyListState()
    val categoryMotion = Modifier.reveal(group, direction)
    val compact by remember { derivedStateOf { state.firstVisibleItemIndex > 0 || state.firstVisibleItemScrollOffset > 80 } }
    val narrowTitle = with(LocalDensity.current) {
        LocalWindowInfo.current.containerSize.width.toDp() < MaterialTheme.typography.headlineMedium.fontSize.toDp() * 9 + 76.dp
    }
    Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
        Toolbar(if (compact || narrowTitle) "文库" else "中文马克思主义文库", actions = { IconAction(Glyph.SETTINGS, "设置", action = settings) })
        BoxWithConstraints(Modifier.weight(1f)) {
            val split = maxWidth >= 840.dp || (maxWidth >= 660.dp && maxHeight < 420.dp)
            val rail = (maxWidth * .44f).coerceIn(296.dp, 392.dp)
            val inset = 16.dp
            val browseWidth = if (split) maxWidth - rail else maxWidth
            val labelWidth = with(LocalDensity.current) { MaterialTheme.typography.titleMedium.fontSize.toDp() }
            val hint = if ((if (split) rail else maxWidth) - inset * 2 < labelWidth * 11 + 60.dp) "搜索文库与离线正文" else "搜索作者、作品与离线正文"
            val cellWidth = if (group == "作者") 68.dp + labelWidth * 5 else 62.dp + labelWidth * 7
            val columns = ((browseWidth - inset * 2 + 10.dp) / cellWidth).toInt().coerceIn(1, 4)
            val rows = remember(shown, columns) { shown.chunked(columns) }
            val padding = PaddingValues(start = inset, end = inset, top = 6.dp, bottom = 28.dp)
            val spacing = Arrangement.spacedBy(8.dp)
            val start: LazyListScope.() -> Unit = {
                item("browse") {
                    Surface(
                        onClick = search, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                        shape = CircleShape, color = MaterialTheme.colorScheme.surfaceVariant
                    ) {
                        Row(Modifier.padding(horizontal = 14.dp, vertical = 11.dp), verticalAlignment = Alignment.CenterVertically) {
                            GlyphIcon(Glyph.FIND, size = 20.dp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            Spacer(Modifier.width(12.dp))
                            Text(hint, style = MaterialTheme.typography.bodyMedium, maxLines = 1,
                                overflow = TextOverflow.Ellipsis, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
                if (recent != null || recommendation != null) {
                    item("featured") {
                        Featured(model, recent, books.featured, recommendation, preferences.coverStyle,
                            changeBook = if (recent == null && recommendations.size > 1) {
                                { pick = (pick + 1) % recommendations.size }
                            } else null) {
                            if (recent != null) open(DocumentRoute.from(recent)) else recommendation?.let { open(it.route()) }
                        }
                    }
                }
            }
            val browse: LazyListScope.() -> Unit = {
                item("categories") {
                    SectionTitle("浏览文库", if (progress == null) "同步目录" else "同步中", ::refresh)
                    LibraryTabs(groups, group) {
                        direction = if (groups.indexOf(it) > groups.indexOf(group)) 1 else -1
                        group = it
                    }
                    progress?.takeUnless { it.stage == ArchiveStage.UPDATES }?.let { ArchiveLoadingPanel(it) }
                }
                if (group == "最近") {
                    if (history.isEmpty()) item { MessagePanel("还没有阅读记录", "打开文献后可以在这里继续阅读") }
                    items(history.take(8), key = { "recent-" + it.edition }) { position ->
                        val info = books.info(model, position)
                        Column(categoryMotion) { EntryRow(info.title, info.detail, Glyph.CLOCK) { open(DocumentRoute.from(position)) } }
                    }
                }
                if (group == "经典") {
                    items(shown, key = { "classic-" + it.key }) { entry ->
                        Column(categoryMotion) { EntryRow(entry.title, entry.author) { open(entry.route()) } }
                    }
                } else items(rows) { row ->
                    Row(Modifier.fillMaxWidth().then(categoryMotion), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        row.forEach { entry ->
                            val source = remember { MutableInteractionSource() }
                            Surface(
                                onClick = { open(entry.route()) }, interactionSource = source,
                                modifier = Modifier.weight(1f).pressScale(source).heightIn(min = 56.dp),
                                color = Color.Transparent,
                                shape = RoundedCornerShape(8.dp)
                            ) {
                                Row(Modifier.padding(horizontal = 4.dp, vertical = 7.dp), verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    AuthorMedallion(entry.path, entry.title, shared = group == "作者")
                                    Text(entry.title, style = if (entry.title.length > 4)
                                        MaterialTheme.typography.titleSmall.copy(fontWeight = MaterialTheme.typography.titleMedium.fontWeight)
                                    else MaterialTheme.typography.titleMedium,
                                        maxLines = 2, overflow = TextOverflow.Ellipsis)
                                }
                            }
                        }
                        repeat(columns - row.size) { Spacer(Modifier.weight(1f)) }
                    }
                }
            }
            val news: LazyListScope.() -> Unit = {
                item("updates") {
                    SectionTitle("最近更新", if (progress?.stage == ArchiveStage.UPDATES) "同步中" else "刷新", ::refreshUpdates)
                    if (progress?.stage == ArchiveStage.UPDATES) LoadingPanel("正在同步文库更新")
                    if (preferences.lastUpdate.isNotBlank()) Text(
                        "上次同步 ${friendlyDate(preferences.lastUpdate)}",
                        color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium
                    )
                    if (updates.isEmpty()) Text("刷新后查看站方最新收录的文献", style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                items(updates, key = { "update-" + it.key }) { item ->
                    EntryRow(item.title, if (item.publishedAt > 0) friendlyDate(Instant.ofEpochMilli(item.publishedAt).toString()) else "") {
                        open(DocumentRoute(item.path, item.anchor, title = item.title))
                    }
                }
            }
            if (split) {
                Row(Modifier.fillMaxSize()) {
                    LazyColumn(Modifier.width(rail), contentPadding = padding, verticalArrangement = spacing) {
                        start()
                        news()
                    }
                    LazyColumn(Modifier.weight(1f), state, contentPadding = padding, verticalArrangement = spacing, content = browse)
                }
            } else LazyColumn(Modifier.fillMaxSize(), state, contentPadding = padding, verticalArrangement = spacing) {
                start()
                browse()
                news()
            }
        }
    }
}

@Composable
internal fun AuthorMedallion(path: String, title: String, size: Dp = 38.dp, shared: Boolean = false) {
    val portrait = when (path) {
        "/chinese/marx/index.htm" -> R.drawable.portrait_marx
        "/chinese/engels/index.htm" -> R.drawable.portrait_engels
        "/chinese/lenin/index.htm" -> R.drawable.portrait_lenin
        "/chinese/maozedong/index.htm" -> R.drawable.portrait_mao
        "/chinese/rosa-luxemburg/index.htm" -> R.drawable.portrait_luxemburg
        else -> null
    }
    // Only the illustrated portraits need a shared layer. Initials scroll with their row.
    val modifier = Modifier.size(size).then(if (shared && portrait != null) Modifier.sharedPortrait(path) else Modifier)
    if (portrait != null) {
        Image(painterResource(portrait), null, modifier.clip(CircleShape),
            contentScale = ContentScale.Crop)
    } else Surface(modifier, shape = CircleShape, color = MaterialTheme.colorScheme.secondaryContainer) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Text(title.take(1), color = MaterialTheme.colorScheme.onSecondaryContainer,
                fontSize = with(LocalDensity.current) { (size * .47f).toSp() })
        }
    }
}

@Composable
private fun Featured(
    model: LibraryModel, position: ReadingPosition?, info: ResumeInfo?, recommendation: CatalogEntry?,
    coverStyle: CoverStyle, changeBook: (() -> Unit)?, onOpen: () -> Unit
) {
    val compact = with(LocalDensity.current) {
        val window = LocalWindowInfo.current.containerSize
        window.height.toDp() < 480.dp || (window.width.toDp() < 380.dp && fontScale > 1.15f)
    }
    val title = info?.title ?: recommendation?.title.orEmpty()
    val cover = if (coverStyle == CoverStyle.SOURCE_IMAGE) {
        sourceCover(model, info?.coverPath ?: recommendation?.path.orEmpty())?.image
    } else null
    val source = remember { MutableInteractionSource() }
    val colors = MaterialTheme.colorScheme
    val wash = lerp(colors.background, colors.primary, if (LocalAppDark.current) .13f else .08f)
    val paper = remember(wash, colors.background) { Brush.horizontalGradient(listOf(wash, colors.background)) }
    Surface(onClick = onOpen, interactionSource = source, modifier = Modifier.fillMaxWidth().pressScale(source),
        shape = RoundedCornerShape(10.dp), color = Color.Transparent) {
        Row(Modifier.background(paper).padding(start = 14.dp, end = 4.dp, top = if (compact) 8.dp else 15.dp,
            bottom = if (compact) 8.dp else 15.dp).reveal(title),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(18.dp)) {
            BookCover(title, if (compact) 66.dp else 94.dp, if (compact) 91.dp else 130.dp,
                Modifier.sharedCover(info?.coverPath ?: recommendation?.path.orEmpty()),
                author = info?.author ?: recommendation?.author.orEmpty(), cover = cover)
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                    Text(if (position != null) "继续阅读" else "经典文献", style = MaterialTheme.typography.labelLarge,
                        color = colors.primary)
                    GlyphIcon(Glyph.NEXT, size = 13.dp, color = colors.primary)
                }
                val heading = if (compact) MaterialTheme.typography.titleLarge else MaterialTheme.typography.headlineMedium
                Text(title, style = heading.copy(lineBreak = LineBreak.Heading),
                    color = colors.onSurface, maxLines = 3, overflow = TextOverflow.Ellipsis)
                val author = info?.author ?: recommendation?.author.orEmpty()
                if (author.isNotBlank()) Text(author, style = MaterialTheme.typography.bodyMedium,
                    maxLines = 2, overflow = TextOverflow.Ellipsis, color = colors.onSurfaceVariant)
                if (changeBook != null) {
                    TextButton(changeBook, Modifier.offset(x = (-8).dp), contentPadding = PaddingValues(horizontal = 8.dp)) {
                        GlyphIcon(Glyph.REFRESH, size = 16.dp, color = colors.onSurfaceVariant)
                        Text("换一本", Modifier.padding(start = 6.dp), style = MaterialTheme.typography.bodySmall,
                            color = colors.onSurfaceVariant)
                    }
                }
                if (info != null && info.context.isNotBlank()) {
                    Text(info.context, style = MaterialTheme.typography.bodyMedium.copy(lineBreak = LineBreak.Heading),
                        maxLines = if (info.chapter) 2 else 1, overflow = TextOverflow.Ellipsis,
                        color = if (info.chapter) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant)
                }
                if (position != null) BookProgress(position, info?.chapter == true)
            }
        }
    }
}

@Composable
internal fun rememberResumeInfo(model: LibraryModel, position: ReadingPosition): ResumeInfo =
    key(position.edition, position.path) {
        // The first frame after returning from a chapter needs its book path, too.
        val lookup = position.edition to position.path
        val fallback = remember(position) {
            val cached = model.resumeEntries.get(lookup)
            resumeInfo(position, cached?.first, cached?.second)
        }
        val resolved by produceState(fallback, position) {
            val entry = model.archive.entry(position.path)
            val parent = model.archive.bookParent(position.path, position.edition)
            model.resumeEntries.put(lookup, entry to parent)
            value = resumeInfo(position, entry, parent)
        }
        resolved
    }

internal data class ResumeInfo(
    val title: String, val author: String, val context: String, val coverPath: String, val chapter: Boolean
) {
    val detail get() = listOf(author, context).filter(String::isNotBlank).joinToString("\n")
}

private val titleNote = Regex("""(?:\s*\[\d+])+$""")

internal fun resumeInfo(position: ReadingPosition, entry: CatalogEntry?, parent: CatalogEntry?): ResumeInfo {
    // Direct links may only carry a chapter path. Never substitute an author or a topic for the book.
    // A chapter's footer may have supplied only the link label “目录” for its parent.
    val book = parent?.takeIf { it.title.isNotBlank() && it.title.trim() != "目录" && !it.title.isNavigationLabel() &&
        it.category !in listOf("作者", "专题", "词典", "全集") &&
        (it.path == position.edition || it.category == "推荐" || it.category == "作品") }
    val title = book?.title ?: position.title
    val author = entry?.author.orEmpty().ifBlank { book?.author.orEmpty() }
    val chapter = book != null && position.title != title
    val byline = author.takeUnless { it == title }.orEmpty()
    val context = (if (chapter) position.title else position.quote.take(50))
        .takeUnless { it == title || it == byline || (!chapter && (it.trim().replace(titleNote, "") == title ||
            it.startsWith("中文马克思主义文库 ->"))) }.orEmpty()
    return ResumeInfo(title, byline, context, book?.path ?: position.path, chapter)
}

internal fun CatalogEntry.route() = DocumentRoute(path, anchor, title = title)

internal fun friendlyDate(value: String): String = runCatching {
    DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm").withZone(ZoneId.systemDefault()).format(Instant.parse(value))
}.getOrDefault(value)
