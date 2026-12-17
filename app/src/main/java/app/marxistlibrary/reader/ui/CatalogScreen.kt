package app.marxistlibrary.reader.ui

import androidx.activity.compose.ReportDrawnWhen
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.ui.graphics.Color
import androidx.compose.foundation.layout.Box
import app.marxistlibrary.reader.catalog.isSiteInformation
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
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.Image
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.layout.ContentScale
import app.marxistlibrary.reader.R
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.runtime.produceState
import androidx.compose.runtime.key
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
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

@Composable
fun CatalogScreen(model: LibraryModel, open: (DocumentRoute) -> Unit, search: () -> Unit, settings: () -> Unit) {
    val entries by model.catalog.collectAsStateWithLifecycle()
    val updates by model.updates.collectAsStateWithLifecycle()
    val history = model.recent.collectAsStateWithLifecycle().value.orEmpty()
    val preferences by model.preferences.collectAsStateWithLifecycle()
    val startup = remember(model) { model.archive.seedEntries() }
    val catalog = entries.ifEmpty { startup }
    val groups = listOf("作者", "经典", "最近", "全集", "专题", "词典")
    var group by rememberSaveable { mutableStateOf(groups.first()) }
    val synchronization = remember { MutableStateFlow<ArchiveProgress?>(null) }
    val progress by synchronization.collectAsStateWithLifecycle()
    val recent = history.firstOrNull()
    val recommendation = catalog.firstOrNull { it.category == "推荐" }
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
    Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
        Toolbar(if (compact) "文库" else "中文马克思主义文库", actions = { IconAction(Glyph.SETTINGS, "设置", action = settings) })
        BoxWithConstraints(Modifier.weight(1f)) {
            val inset = if (maxWidth >= 840.dp) 36.dp else 16.dp
            val labelWidth = with(LocalDensity.current) { MaterialTheme.typography.titleMedium.fontSize.toDp() }
            val columns = ((maxWidth - inset * 2 + 10.dp) / (68.dp + labelWidth * 5)).toInt().coerceIn(1, 4)
            LazyColumn(
                modifier = Modifier.fillMaxSize(), state = state,
                contentPadding = PaddingValues(start = inset, end = inset, top = 6.dp, bottom = 28.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                item("browse") {
                    Surface(
                        onClick = search, modifier = Modifier.fillMaxWidth().heightIn(min = 55.dp),
                        shape = RoundedCornerShape(28.dp), color = MaterialTheme.colorScheme.surface,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
                    ) {
                        Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                            GlyphIcon(Glyph.FIND, color = MaterialTheme.colorScheme.primary)
                            Spacer(Modifier.width(12.dp))
                            Text("搜索作者、作品与离线正文", color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
                if (recent != null || recommendation != null) {
                    item("featured") {
                        Featured(model, recent, recommendation, preferences.coverStyle) {
                            if (recent != null) open(DocumentRoute.from(recent)) else recommendation?.let { open(it.route()) }
                        }
                    }
                }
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
                        val info = rememberResumeInfo(model, position)
                        Column(categoryMotion) { EntryRow(info.title, info.detail, Glyph.CLOCK) { open(DocumentRoute.from(position)) } }
                    }
                }
                if (group == "经典") {
                    items(shown, key = { "classic-" + it.key }) { entry ->
                        Column(categoryMotion) { EntryRow(entry.title, entry.author) { open(entry.route()) } }
                    }
                } else items(shown.chunked(columns)) { row ->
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
                                    val portrait = when (entry.path) {
                                        "/chinese/marx/index.htm" -> R.drawable.portrait_marx
                                        "/chinese/engels/index.htm" -> R.drawable.portrait_engels
                                        "/chinese/lenin/index.htm" -> R.drawable.portrait_lenin
                                        "/chinese/maozedong/index.htm" -> R.drawable.portrait_mao
                                        "/chinese/rosa-luxemburg/index.htm" -> R.drawable.portrait_luxemburg
                                        else -> null
                                    }
                                    if (portrait != null) {
                                        Image(painterResource(portrait), null, Modifier.size(38.dp).clip(CircleShape),
                                            contentScale = ContentScale.Crop)
                                    } else Surface(shape = CircleShape, color = MaterialTheme.colorScheme.secondaryContainer) {
                                        Box(Modifier.size(38.dp), contentAlignment = Alignment.Center) {
                                            Text(entry.title.take(1), color = MaterialTheme.colorScheme.onSecondaryContainer)
                                        }
                                    }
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
        }
    }
}

@Composable
private fun Featured(
    model: LibraryModel, position: ReadingPosition?, recommendation: CatalogEntry?, coverStyle: CoverStyle, onOpen: () -> Unit
) {
    val info = position?.let { rememberResumeInfo(model, it) }
    val title = info?.title ?: recommendation?.title.orEmpty()
    val cover = if (coverStyle == CoverStyle.SOURCE_IMAGE) {
        sourceCover(model.archive, info?.coverPath ?: recommendation?.path.orEmpty())
    } else null
    val source = remember { MutableInteractionSource() }
    Surface(onClick = onOpen, interactionSource = source, modifier = Modifier.fillMaxWidth().pressScale(source),
        shape = RoundedCornerShape(18.dp), color = MaterialTheme.colorScheme.surface) {
        Row(Modifier.padding(15.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            BookCover(title, Modifier.size(82.dp, 112.dp).sharedCover(info?.coverPath ?: recommendation?.path.orEmpty()), cover = cover)
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(if (position != null) "继续阅读" else "经典文献", style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.primary)
                Text(title, style = MaterialTheme.typography.headlineMedium, color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 3, overflow = TextOverflow.Ellipsis)
                val descriptor = info?.detail ?: recommendation?.author.orEmpty()
                if (descriptor.isNotBlank()) Text(if (info?.chapter == true) descriptor.replaceFirst(" · ", "\n") else descriptor, style = MaterialTheme.typography.bodyMedium, maxLines = 3,
                    overflow = TextOverflow.Ellipsis, color = MaterialTheme.colorScheme.onSurfaceVariant)
                position?.progress?.let { percent ->
                    val scope = when {
                        position.anchor.startsWith("pdf:") -> "全书"
                        info?.chapter == true || position.anchor.startsWith("epub:") -> "本章"
                        else -> "本篇"
                    }
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        LinearProgressIndicator(progress = { percent / 100f }, modifier = Modifier.weight(1f), drawStopIndicator = {})
                        Text("$scope $percent%", style = MaterialTheme.typography.labelMedium)
                    }
                }
            }
            GlyphIcon(Glyph.NEXT, size = 20.dp, color = MaterialTheme.colorScheme.primary)
        }
    }
}

@Composable
internal fun rememberResumeInfo(model: LibraryModel, position: ReadingPosition): ResumeInfo =
    key(position.edition, position.path) {
        val resolved by produceState(resumeInfo(position, null, null), position) {
            val entry = model.archive.entry(position.path)
            val parent = model.archive.bookParent(position.path, position.edition)
            value = resumeInfo(position, entry, parent)
        }
        resolved
    }

internal data class ResumeInfo(val title: String, val detail: String, val coverPath: String, val chapter: Boolean)

internal fun resumeInfo(position: ReadingPosition, entry: CatalogEntry?, parent: CatalogEntry?): ResumeInfo {
    // Direct links may only carry a chapter path. Never substitute an author or a topic for the book.
    val book = parent?.takeIf { it.title.isNotBlank() && it.category !in listOf("作者", "专题", "词典", "全集") &&
        (it.path == position.edition || it.category == "推荐" || it.category == "作品") }
    val title = book?.title ?: position.title
    val author = entry?.author.orEmpty().ifBlank { book?.author.orEmpty() }
    val chapter = book != null && position.title != title
    val detail = listOf(author, if (chapter) position.title else position.quote.take(50))
        .filter { it.isNotBlank() && it != title }.distinct().joinToString(" · ")
    return ResumeInfo(title, detail, book?.path ?: position.path, chapter)
}

internal fun CatalogEntry.route() = DocumentRoute(path, anchor, title = title)

internal fun friendlyDate(value: String): String = runCatching {
    DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm").withZone(ZoneId.systemDefault()).format(Instant.parse(value))
}.getOrDefault(value)
