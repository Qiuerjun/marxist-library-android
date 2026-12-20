package app.marxistlibrary.reader.ui

import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.background
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import java.time.LocalDate
import java.time.ZoneId
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.Spacer
import androidx.compose.material3.Surface
import androidx.compose.ui.text.style.TextOverflow
import app.marxistlibrary.reader.settings.CoverStyle
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.tween
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.marxistlibrary.reader.DocumentRoute
import app.marxistlibrary.reader.DownloadItem
import app.marxistlibrary.reader.DownloadTask
import app.marxistlibrary.reader.Favorite
import app.marxistlibrary.reader.ReadingPosition
import app.marxistlibrary.reader.LibraryModel
import app.marxistlibrary.reader.excerpt.makeExcerpt
import app.marxistlibrary.reader.catalog.PageFormat
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.text.Collator
import java.util.Locale
import java.time.Instant

private enum class ShelfOrder(val label: String) {
    NEWEST("时间从新到旧"), OLDEST("时间从旧到新"), TITLE("按标题排序"), PROGRESS("进度从高到低")
}

internal fun ReadingPosition.shelfRoute(directory: String?, info: ResumeInfo): DocumentRoute {
    if (directory == null || anchor.startsWith("pdf:") || anchor.startsWith("epub:") ||
        PageFormat.fromPath(path) in setOf(PageFormat.PDF, PageFormat.EPUB)) return DocumentRoute.from(this)
    // An independently opened chapter can have its own progress key, distinct from the book.
    return DocumentRoute(directory, title = info.title.takeIf { directory == info.coverPath }.orEmpty(),
        resumeEdition = edition.takeIf { it != directory })
}

internal fun shelfProgress(position: ReadingPosition, chapter: Boolean): String? {
    val percent = position.progress ?: return null
    val scope = when {
        position.anchor.startsWith("pdf:") -> "全书"
        chapter || position.anchor.startsWith("epub:") || position.path != position.edition -> "本章"
        else -> "本篇"
    }
    return if (percent == 100) "${scope}已读完" else "$scope $percent%"
}

@Composable
internal fun BookProgress(position: ReadingPosition, chapter: Boolean) {
    val percent = position.progress ?: return
    val label = shelfProgress(position, chapter) ?: return
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        if (percent < 100) LinearProgressIndicator(progress = { percent / 100f },
            modifier = Modifier.weight(1f).height(3.dp).clearAndSetSemantics { },
            trackColor = MaterialTheme.colorScheme.outlineVariant, drawStopIndicator = {}, gapSize = 0.dp)
        Text(label, style = MaterialTheme.typography.labelMedium,
            color = if (percent == 100) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun ShelfOrdering(order: ShelfOrder, favorites: Boolean, change: (ShelfOrder) -> Unit) {
    var expanded by remember { mutableStateOf(false) }
    Box {
        IconAction(Glyph.SORT, "排序，当前${order.label}") { expanded = true }
        DropdownMenu(expanded, { expanded = false }) {
            val third = if (favorites) ShelfOrder.TITLE else ShelfOrder.PROGRESS
            listOf(ShelfOrder.NEWEST, ShelfOrder.OLDEST, third).forEach { option ->
                DropdownMenuItem(text = { Text(option.label) },
                    modifier = Modifier.semantics { selected = order == option },
                    trailingIcon = { if (order == option) GlyphIcon(Glyph.CHECK) },
                    onClick = { expanded = false; change(option) })
            }
        }
    }
}

@Composable
private fun ShelfFilter(current: String?, change: (String?) -> Unit) {
    var expanded by remember { mutableStateOf(false) }
    Box {
        TextButton(onClick = { expanded = true }) {
            Text(current ?: "全部类型", maxLines = 1, overflow = TextOverflow.Ellipsis)
            Spacer(Modifier.width(4.dp))
            GlyphIcon(Glyph.SETTINGS, "筛选类型", 16.dp, MaterialTheme.colorScheme.primary)
        }
        DropdownMenu(expanded, { expanded = false }) {
            (listOf(null) + PageFormat.entries.map { it.label }).forEach { label ->
                DropdownMenuItem(text = { Text(label ?: "全部类型") },
                    modifier = Modifier.semantics { selected = label == current },
                    onClick = { change(label); expanded = false },
                    trailingIcon = { if (label == current) GlyphIcon(Glyph.CHECK) })
            }
        }
    }
}

@Composable
internal fun ShelfScreen(
    model: LibraryModel, history: RecentBooks, open: (DocumentRoute) -> Unit, task: (Int) -> Unit,
    settings: (String) -> Unit, active: Boolean, browse: () -> Unit
) {
    val tabs = listOf("收藏", "书签与笔记", "最近阅读", "下载")
    var selected by rememberSaveable { mutableStateOf(tabs.first()) }
    var direction by remember { mutableIntStateOf(0) }
    val books = selected == "收藏" || selected == "最近阅读"
    var favoriteOrder by rememberSaveable { mutableStateOf(ShelfOrder.NEWEST) }
    var recentOrder by rememberSaveable { mutableStateOf(ShelfOrder.NEWEST) }
    val favorites = if (selected == "收藏") model.favorites.collectAsStateWithLifecycle().value else null
    val recent = if (books) history.positions else null
    val marks = if (selected == "书签与笔记") model.library.bookmarks.collectAsStateWithLifecycle(initialValue = null).value else null
    val downloads = if (selected == "下载") model.downloads.tasks.collectAsStateWithLifecycle(initialValue = null).value else null
    val transfers = if (selected == "下载") model.downloads.transfers.collectAsStateWithLifecycle().value else emptyMap()
    var typeFilter by rememberSaveable { mutableStateOf<String?>(null) }
    // A grid anchored to a favourite must not push the newest reading off screen.
    val favoriteGrid = rememberLazyGridState()
    val recentGrid = rememberLazyGridState()
    val notesList = rememberLazyListState()
    val downloadList = rememberLazyListState()
    val bookGrid = if (selected == "收藏") favoriteGrid else recentGrid
    val otherList = if (selected == "下载") downloadList else notesList
    var pendingTitleSort by remember { mutableStateOf(false) }
    fun filterBy(value: String?) {
        if (value == typeFilter) return
        typeFilter = value
        if (books) bookGrid.requestScrollToItem(0) else otherList.requestScrollToItem(0)
    }
    var editingId by rememberSaveable { mutableStateOf<String?>(null) }
    var deletingId by rememberSaveable { mutableStateOf<String?>(null) }
    val paths = remember(selected, favorites, marks, recent, downloads) {
        when (selected) {
            "收藏" -> favorites.orEmpty().map { it.path }
            "书签与笔记" -> marks.orEmpty().map { it.path }
            "最近阅读" -> recent.orEmpty().map { it.path }
            else -> downloads.orEmpty().map { it.root }
        }.toSet()
    }
    val formats = shelfFormats(model, paths)
    fun type(path: String) = (formats[path] ?: PageFormat.fromPath(path)).label
    fun matches(path: String) = typeFilter == null || type(path) == typeFilter
    val compact = with(LocalDensity.current) {
        val size = LocalWindowInfo.current.containerSize
        size.height.toDp() < 480.dp && size.width.toDp() >= 480.dp
    }
    val count = remember(selected, favorites, recent, marks, downloads, typeFilter, formats) {
        when (selected) {
            "收藏" -> favorites.orEmpty().count { matches(it.path) }
            "最近阅读" -> recent.orEmpty().count { matches(it.path) }
            "书签与笔记" -> marks.orEmpty().count { matches(it.path) }
            else -> downloads.orEmpty().count { matches(it.root) }
        }
    }
    val grid by model.gridView.collectAsStateWithLifecycle()
    val motion = LocalMotion.current
    var picked by remember(selected, typeFilter) { mutableStateOf(emptySet<String>()) }
    var pendingRemoval by remember(selected, typeFilter) { mutableStateOf<Set<String>?>(null) }
    val operation = if (selected == "收藏") "取消收藏" else "移除最近阅读"
    fun toggle(key: String) { picked = if (key in picked) picked - key else picked + key }
    LaunchedEffect(active) { if (!active) picked = emptySet() }
    BackHandler(active && picked.isNotEmpty()) { picked = emptySet() }
    pendingRemoval?.let { keys ->
        ConfirmRemoval("$operation（${keys.size} 项）",
            if (selected == "收藏") "保留阅读进度、笔记和下载。" else "同时清除所选文献的阅读进度，保留收藏、笔记和下载。",
            dismiss = { pendingRemoval = null }) {
            val isFavorite = selected == "收藏"
            model.action { model.library.removeShelfItems(keys, isFavorite) }
            pendingRemoval = null
            picked = emptySet()
        }
    }
    Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
        if (picked.isNotEmpty()) Toolbar("已选 ${picked.size} 项", { picked = emptySet() }) {
            TextButton(onClick = { pendingRemoval = picked }) { Text(operation) }
        } else Toolbar(if (compact && paths.isNotEmpty()) "书架（$count）" else "书架", actions = {
            if (compact && paths.isNotEmpty()) ShelfFilter(typeFilter, ::filterBy)
            if (books && paths.isNotEmpty()) {
                val isFavorite = selected == "收藏"
                // The two menus have different actions and accessibility descriptions.
                key(isFavorite) {
                    ShelfOrdering(if (isFavorite) favoriteOrder else recentOrder, isFavorite) {
                        if (isFavorite) {
                            favoriteOrder = it
                            pendingTitleSort = it == ShelfOrder.TITLE
                        } else recentOrder = it
                        bookGrid.requestScrollToItem(0)
                    }
                }
            }
            if (books) IconAction(if (grid) Glyph.TOC else Glyph.GRID, if (grid) "切换列表" else "切换封面") {
                model.action { model.settings.gridView(!grid) }
            }
            IconAction(Glyph.SETTINGS, "设置与备份") { settings("") }
        })
        Box(Modifier.padding(horizontal = 12.dp)) {
            LibraryTabs(tabs, selected) { name ->
                direction = tabs.indexOf(name).compareTo(tabs.indexOf(selected))
                filterBy(null)
                selected = name
            }
        }
        if (!compact && paths.isNotEmpty() && picked.isEmpty()) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("共 $count 项", Modifier.weight(1f), style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                ShelfFilter(typeFilter, ::filterBy)
            }
        }
        val showImage = model.preferences.collectAsStateWithLifecycle().value.coverStyle == CoverStyle.SOURCE_IMAGE
        val content = Modifier.weight(1f).reveal(Triple(selected, typeFilter, grid), direction)
        if (books && count > 0) {
            val positions = remember(recent) { recent.orEmpty().associateBy { it.edition } }
            // A selection can pin chapters without the directory, even while the task is paused.
            val downloaded by model.downloads.offlinePaths.collectAsStateWithLifecycle(initialValue = emptySet())
            val today = LocalDate.now()
            val visibleFavorites = remember(favorites, typeFilter, formats) {
                favorites.orEmpty().filter { matches(it.path) }
            }
            val ordered = when (favoriteOrder) {
                ShelfOrder.TITLE -> produceState(visibleFavorites, visibleFavorites) {
                    value = withContext(Dispatchers.Default) {
                        val collator = Collator.getInstance(Locale.CHINA)
                        visibleFavorites.sortedWith(compareBy(collator, Favorite::title))
                    }
                    // Title sorting finishes after the initial remeasure. Only reset for a user
                    // sort, never when a background update refreshes an already sorted shelf.
                    if (pendingTitleSort) {
                        favoriteGrid.requestScrollToItem(0)
                        pendingTitleSort = false
                    }
                }.value
                ShelfOrder.OLDEST -> visibleFavorites.asReversed()
                else -> visibleFavorites
            }
            val groups = remember(selected, recent, recentOrder, typeFilter, formats, today) {
                val rows = if (selected == "最近阅读") recent.orEmpty().filter { matches(it.path) } else emptyList()
                when (recentOrder) {
                    ShelfOrder.PROGRESS -> mapOf("" to rows.sortedByDescending { it.progress })
                    else -> {
                        val zone = ZoneId.systemDefault()
                        (if (recentOrder == ShelfOrder.OLDEST) rows.asReversed() else rows)
                            .groupBy { readingGroup(it.updatedAt, today, zone) }
                    }
                }
            }
            val minWidth = with(LocalDensity.current) {
                maxOf(140.dp, MaterialTheme.typography.labelMedium.fontSize.toDp() * 7 + 60.dp)
            }
            LazyVerticalGrid(columns = if (grid) GridCells.Adaptive(minWidth) else GridCells.Fixed(1),
                modifier = content, state = bookGrid,
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                if (selected == "收藏") {
                    items(ordered, key = { "favorite-" + it.key }) { item ->
                        Box(if (motion.moves) Modifier.animateItem() else Modifier) {
                            ShelfBook(model, grid, showImage, item.path, item.title, item.author.ifBlank { type(item.path) },
                                positions[item.path], item.path in downloaded, picked.isNotEmpty(), item.key in picked,
                                { toggle(item.key) }, { open(DocumentRoute(item.path, item.anchor, title = item.title)) }, operation, author = item.author) {
                                pendingRemoval = setOf(item.key)
                            }
                        }
                    }
                } else {
                    groups.forEach { (group, records) ->
                        if (group.isNotEmpty()) item(key = "day-$group", span = { GridItemSpan(maxLineSpan) }) {
                            Text(group, style = MaterialTheme.typography.titleMedium)
                        }
                        items(records, key = { "recent-" + it.edition }) { item ->
                            val info = history.info(model, item)
                            val location = if (info.chapter) item.title else item.quote.takeIf { it.startsWith("第 ") && it.endsWith(" 页") }
                                ?: friendlyDate(Instant.ofEpochMilli(item.updatedAt).toString()).let { if (grid) it.takeLast(5) else it }
                            val detail = listOf(info.author, location).filter(String::isNotBlank)
                                .distinct().joinToString(if (grid && !info.chapter) "  " else "\n")
                            Box(if (motion.moves) Modifier.animateItem() else Modifier) {
                                ShelfBook(model, grid, showImage, info.coverPath, info.title, detail, item,
                                    item.path in downloaded, picked.isNotEmpty(), item.edition in picked,
                                    { toggle(item.edition) }, {
                                        model.action {
                                            val directory = model.archive.shelfDirectory(item.path, item.edition)
                                            open(item.shelfRoute(directory, info))
                                        }
                                    }, operation, info.chapter, info.author,
                                    resume = { open(DocumentRoute.from(item)) }, export = {
                                        model.action { model.exports.open(model.archive.shelfDirectory(item.path, item.edition) ?: item.path) }
                                    }) {
                                    pendingRemoval = setOf(item.edition)
                                }
                            }
                        }
                    }
                }
            }
        } else LazyColumn(content, state = otherList, contentPadding = PaddingValues(horizontal = 20.dp, vertical = 6.dp)) {
            if (paths.isNotEmpty() && count == 0) {
                item { MessagePanel("没有这个类型的文献", "可以切换筛选条件") }
            }
            when (selected) {
                "收藏" -> {
                    val known = favorites
                    if (known == null) item { LoadingPanel("正在读取收藏") }
                    else if (known.isEmpty()) item { MessagePanel("书架还没有收藏", "打开文献后点按收藏，即可在这里找到它", "去文库找书", browse) }
                }
                "书签与笔记" -> {
                    val known = marks
                    if (known == null) item { LoadingPanel("正在读取书签和笔记") }
                    else if (known.isEmpty()) item { MessagePanel("还没有书签", "阅读时可保存书签，也可选中文字添加高亮和笔记") }
                    else item {
                        AssistChip(onClick = { settings("备份与导出") }, label = { Text("导出笔记与备份") }, leadingIcon = { GlyphIcon(Glyph.LINK, size = 16.dp) })
                    }
                    items(known.orEmpty().filter { matches(it.path) }, key = { it.id }) { item ->
                        val markType = when {
                            item.note.isNotBlank() -> "笔记"
                            item.selection.isNotBlank() -> "高亮"
                            else -> "书签"
                        }
                        ShelfRow(item.title, item.note.ifBlank { item.selection }.ifBlank { item.quote }, Glyph.MARK,
                            "$markType（${type(item.path)}）",
                            open = { open(DocumentRoute.from(item)) },
                            menu = listOfNotNull<Pair<String, () -> Unit>>(
                                if (item.selection.isNotBlank()) "制作书摘" to { model.makeExcerpt(item) } else null,
                                "编辑笔记" to { editingId = item.id },
                                "删除" to { deletingId = item.id }
                            ))
                    }
                }
                "最近阅读" -> {
                    val known = recent
                    if (known == null) item { LoadingPanel("正在读取最近阅读") }
                    else if (known.isEmpty()) item { MessagePanel("还没有阅读记录", "打开文献后会自动保存阅读位置", "去文库找书", browse) }
                }
                else -> {
                    val known = downloads
                    if (known == null) item { LoadingPanel("正在读取离线下载") }
                    else if (known.isEmpty()) item { MessagePanel("还没有下载", "下载文献后可以离线阅读", "去文库找书", browse) }
                    items(known.orEmpty().filter { matches(it.root) }, key = { it.id }) { item ->
                        val current = transfers[item.id]?.takeIf { item.state == "RUNNING" && it.generation == item.generation }
                        val percent = current?.archive?.fraction?.let { " ${(it * 100).toInt()}%" }.orEmpty()
                        val detail = current?.let { "${downloadLabel(item)}，${it.archive.stage.label}$percent" } ?: downloadLabel(item)
                        val icon = when (item.state) {
                            "COMPLETED" -> Glyph.CHECK
                            "PARTIAL", "FAILED" -> Glyph.WARNING
                            "PAUSED", "WAITING", "QUEUED" -> Glyph.CLOCK
                            else -> Glyph.DOWNLOAD
                        }
                        EntryRow(item.title, detail, icon, type = type(item.root)) { task(item.id) }
                    }
                }
            }
        }
    }
    deletingId?.let { id -> marks?.find { it.id == id } }?.let { bookmark ->
        ConfirmRemoval("删除这条记录？", "《${bookmark.title}》中的这条书签及关联的高亮和笔记将被删除。",
            dismiss = { deletingId = null }) {
            deletingId = null
            model.action { model.library.removeMark(bookmark.id) }
        }
    }
    editingId?.let { id -> marks?.find { it.id == id } }?.let { bookmark ->
        NoteDialog("编辑笔记", initial = bookmark.note, dismiss = { editingId = null }) { draft ->
            model.action { model.library.editMark(bookmark, draft) }
            editingId = null
        }
    }
}

@Composable
private fun ConfirmRemoval(title: String, message: String, dismiss: () -> Unit, confirm: () -> Unit) {
    AlertDialog(onDismissRequest = dismiss,
        title = { Text(title) },
        text = { Text(message, Modifier.verticalScroll(rememberScrollState())) },
        confirmButton = { TextButton(onClick = confirm) { Text("确定", color = MaterialTheme.colorScheme.error) } },
        dismissButton = { TextButton(onClick = dismiss) { Text("取消") } })
}

internal fun readingGroup(time: Long, today: LocalDate, zone: ZoneId): String =
    when (Instant.ofEpochMilli(time).atZone(zone).toLocalDate()) {
        today -> "今天"
        today.minusDays(1) -> "昨天"
        else -> "更早"
    }

@Composable
private fun ShelfBook(
    model: LibraryModel, grid: Boolean, showImage: Boolean, path: String, title: String, detail: String,
    position: ReadingPosition?, downloaded: Boolean, selecting: Boolean, checked: Boolean, toggle: () -> Unit,
    open: () -> Unit, action: String, chapter: Boolean = false, author: String = "",
    resume: (() -> Unit)? = null, export: () -> Unit = { model.exports.open(path) }, remove: () -> Unit
) {
    var expanded by remember { mutableStateOf(false) }
    val artwork = if (showImage) sourceCover(model, path, cachedOnly = true) else null
    fun openBook() {
        // A large grid may have evicted a still-visible cover. Hand it back before navigation.
        if (artwork != null) model.covers.put(path, artwork)
        open()
    }
    val cover: @Composable () -> Unit = {
        BookCover(title, if (grid) 100.dp else 60.dp, if (grid) 138.dp else 83.dp,
            Modifier.sharedCover(path), author = author, cover = artwork?.image)
    }
    val info: @Composable RowScope.() -> Unit = {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(title, style = MaterialTheme.typography.titleMedium.copy(fontFamily = FontFamily.Serif), maxLines = 2, overflow = TextOverflow.Ellipsis)
            Text(detail, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 2, overflow = TextOverflow.Ellipsis)
            if (downloaded) Text("已下载", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
            if (position != null) BookProgress(position, chapter)
        }
        if (selecting) Checkbox(checked, null, Modifier.padding(horizontal = 12.dp)) else Box {
            IconAction(Glyph.MORE, "《$title》更多操作") { expanded = true }
            DropdownMenu(expanded, { expanded = false }) {
                if (resume != null) DropdownMenuItem(text = { Text("继续阅读") }, onClick = { expanded = false; resume() })
                DropdownMenuItem(text = { Text("导出与分享") }, onClick = { expanded = false; export() })
                DropdownMenuItem(text = { Text("多选") }, onClick = { expanded = false; toggle() })
                DropdownMenuItem(text = { Text(action) }, onClick = { expanded = false; remove() })
            }
        }
    }
    Surface(Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(14.dp),
        color = if (checked) MaterialTheme.colorScheme.primaryContainer else Color.Transparent) {
        val tile = Modifier.fillMaxWidth().semantics { if (selecting) selected = checked }
            .combinedClickable(role = Role.Button, onClickLabel = if (selecting) "切换选择" else "打开文献",
                onLongClickLabel = "多选", onLongClick = toggle, onClick = if (selecting) toggle else ::openBook)
        if (grid) Column(tile.padding(start = 10.dp, top = 14.dp, bottom = 12.dp),
            horizontalAlignment = Alignment.CenterHorizontally) {
            Box(Modifier.padding(end = 10.dp)) { cover() }
            Row(Modifier.padding(top = 12.dp), content = info)
        } else Row(tile.padding(start = 4.dp, top = 8.dp, bottom = 8.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            cover()
            info()
        }
    }
}

@Composable
private fun ShelfRow(
    title: String, detail: String, icon: Glyph, type: String, open: () -> Unit, menu: List<Pair<String, () -> Unit>>
) {
    var expanded by remember { mutableStateOf(false) }
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) { EntryRow(title, detail, icon, type = type, onClick = open) }
        Column {
            IconAction(Glyph.MORE, "《$title》更多操作") { expanded = true }
            DropdownMenu(expanded, { expanded = false }) {
                menu.forEach { (label, action) -> DropdownMenuItem(text = { Text(label) }, onClick = { expanded = false; action() }) }
            }
        }
    }
}

@Composable
private fun shelfFormats(model: LibraryModel, paths: Set<String>): Map<String, PageFormat> =
    produceState<Map<String, PageFormat>>(emptyMap(), model, paths) {
        value = if (paths.isEmpty()) emptyMap() else model.archive.documentFormats(paths)
    }.value

@Composable
fun DownloadScreen(model: LibraryModel, id: Int, back: () -> Unit, open: (DocumentRoute) -> Unit) {
    val context = LocalContext.current
    var removing by rememberSaveable(id) { mutableStateOf(false) }
    val lookup by remember(model, id) { model.downloads.task(id).map { it to true } }
        .collectAsStateWithLifecycle(initialValue = null to false)
    val items by remember(model, id) { model.downloads.items(id) }.collectAsStateWithLifecycle(initialValue = emptyList())
    val transfers by model.downloads.transfers.collectAsStateWithLifecycle()
    Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background).swipeBack()) {
        Toolbar("离线下载", back)
        val (entry, checked) = lookup
        if (entry == null) {
            if (checked) MessagePanel("暂无此下载任务")
            else LoadingPanel("正在读取下载任务")
            return
        }
        if (removing) ConfirmRemoval("移除下载？", "将移除《${entry.title}》的下载任务和未被其他下载使用的离线副本。保留阅读进度、收藏和笔记。",
            dismiss = { removing = false }) {
            removing = false
            model.action { model.downloads.remove(id); model.notice("已移除下载") }
            back()
        }
        val paths = remember(items, entry.root) { items.mapTo(mutableSetOf(entry.root)) { it.path } }
        val formats = shelfFormats(model, paths)
        fun type(path: String) = (formats[path] ?: PageFormat.fromPath(path)).label
        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(20.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            item {
                Text(entry.title, style = MaterialTheme.typography.headlineMedium)
                Text(type(entry.root), Modifier.padding(top = 6.dp, bottom = 14.dp),
                    style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
                val failed = entry.state == "FAILED" || entry.state == "PARTIAL"
                if (entry.state != "COMPLETED" || entry.total == 0) {
                    Text(downloadLabel(entry.copy(error = "")), style = MaterialTheme.typography.titleMedium,
                        color = if (failed) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface)
                }
                if (entry.error.isNotBlank()) Text(entry.error, Modifier.padding(top = 4.dp),
                    style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                if (entry.total > 0) Crossfade(entry.state == "COMPLETED", animationSpec = tween(LocalMotion.current.duration(220))) { done ->
                    if (done) Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        GlyphIcon(Glyph.CHECK, color = MaterialTheme.colorScheme.primary)
                        Text("已保存到本机，共 ${entry.count} 项", style = MaterialTheme.typography.titleMedium)
                    } else LinearProgressIndicator(
                        progress = { (entry.count.toFloat() / entry.total).coerceIn(0f, 1f) },
                        modifier = Modifier.fillMaxWidth().padding(top = 10.dp), drawStopIndicator = {}
                    )
                }
                val active = transfers[id]?.takeIf { entry.state == "RUNNING" && it.generation == entry.generation }
                if (active != null) {
                    ArchiveLoadingPanel(active.archive, item = active.title)
                    if (active.savedBytes > 0) {
                        val saved = android.text.format.Formatter.formatShortFileSize(context, active.savedBytes)
                        Text("本任务已保存 $saved", style = MaterialTheme.typography.bodySmall)
                    }
                }
                else if (entry.state == "RUNNING") LoadingPanel("正在准备文献")
                FlowRow(Modifier.fillMaxWidth().padding(top = 12.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    when (entry.state) {
                        "RUNNING", "QUEUED", "WAITING" -> {
                            Button(onClick = { model.action { model.downloads.pause(id) } }) { Text("暂停") }
                            TextButton(onClick = { model.action { model.downloads.pause(id, cancel = true) } }) { Text("取消任务") }
                        }
                        "COMPLETED" -> {
                            val target = entry.offlineRoute(items)
                            Button(enabled = target != null, onClick = { target?.let(open) }) { Text("离线阅读") }
                            TextButton(onClick = {
                                model.exports.open(entry.root, selection = items.filter { it.path != entry.root }
                                    .map { app.marxistlibrary.reader.catalog.Chapter(app.marxistlibrary.reader.sources.ArchiveRef(it.path), it.title) }
                                    .ifEmpty { null })
                            }) { Text("导出与分享") }
                        }
                        else -> Button(onClick = { model.action { model.downloads.resume(id) } }) { Text(if (failed) "重试下载" else "继续下载") }
                    }
                    TextButton(onClick = { removing = true }) { Text("移除下载") }
                }
            }
            if (items.isNotEmpty()) item { SettingsHeading("下载内容") }
            items(items, key = { it.path }) { item ->
                val ready = item.digest.isNotBlank()
                if (ready) {
                    EntryRow(item.title, item.error.ifBlank { "已离线保存" }, Glyph.CHECK, type = type(item.path)) {
                        open(DocumentRoute(item.path, edition = entry.root, title = item.title))
                    }
                } else {
                    Text(item.title, Modifier.padding(top = 12.dp), style = MaterialTheme.typography.titleMedium)
                    Text(item.error.ifBlank { "等待下载" }, style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
    }
}

// A chapter selection does not pin the parent directory. It can be evicted while the book is offline.
internal fun DownloadTask.offlineRoute(items: List<DownloadItem>): DocumentRoute? {
    val saved = items.filter { it.taskId == id && it.digest.isNotBlank() }
    val first = saved.firstOrNull { it.path == root } ?: saved.firstOrNull() ?: return null
    return DocumentRoute(first.path, edition = root, title = if (first.path == root) title else first.title)
}

private fun downloadLabel(task: DownloadTask): String {
    val state = when (task.state) {
        "QUEUED" -> "排队中"
        "WAITING" -> "等待继续"
        "RUNNING" -> "下载中"
        "PAUSED" -> "已暂停"
        "CANCELLED" -> "已取消"
        "PARTIAL" -> "部分完成"
        "COMPLETED" -> "已完成"
        else -> "下载失败"
    }
    val count = if (task.total > 0) "已保存 ${task.count} / ${task.total} 项" else ""
    return listOf(state, count, task.error).filter(String::isNotBlank).joinToString("，")
}
